package com.zqwyb.perfscope.mc;

import com.zqwyb.perfscope.core.Aggregator;
import com.zqwyb.perfscope.core.DeviceProfile;
import com.zqwyb.perfscope.core.MetricSeries;
import com.zqwyb.perfscope.core.Sysfs;
import com.zqwyb.perfscope.core.TelemetryConfig;
import com.zqwyb.perfscope.core.Uploader;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 遥测主控：装载器无关的通用部分。
 *
 * <p>调用方（各加载器入口）只需要做三件事：</p>
 * <ol>
 *   <li>{@link #start(java.nio.file.Path)} 启动一次；</li>
 *   <li>每 tick 调 {@link #onTick()}（可选，只影响采集频率）；</li>
 *   <li>卸载时调 {@link #stop()}。</li>
 * </ol>
 *
 * <p>采样全部在独立 daemon 线程，绝不在渲染线程阻塞。</p>
 */
public final class PerfScope {

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private TelemetryConfig config;
    private Aggregator aggregator;
    private Uploader uploader;
    private DeviceProfile profile;
    private Thread samplerThread;
    private volatile boolean stopRequested;
    private long lastCpuTotal;
    private long lastCpuIdle;
    private long windowStart;
    private long lastBatchSent;
    /** 上次记录的维度名（只在变化时记事件）。 */
    private String lastDimension = "";
    /** 上次的光影开关状态（只在变化时记事件）。 */
    private boolean lastShadersOn = false;

    private PerfScope() {
    }

    public static PerfScope get() {
        return Holder.INSTANCE;
    }

    private static final class Holder {
        static final PerfScope INSTANCE = new PerfScope();
    }

    /** 启动遥测。gameDir 用于定位 config 目录。 */
    public void start(java.nio.file.Path gameDir) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        try {
            config = TelemetryConfig.load(gameDir.resolve("config"));
            if (!config.enabled) {
                RUNNING.set(false);
                return;
            }
            aggregator = new Aggregator(config.maxEvents);
            profile = buildProfile(gameDir);
            uploader = new Uploader(config.endpoint);
            uploader.setBackoffMinutes(config.backoffMinutes);
            // 上报前预览：每一批的原始 JSON 都落到本地，玩家随时能检查
            uploader.setPreviewFile(gameDir.resolve("config")
                    .resolve("m1b-perfscope")
                    .resolve("last-batch.json"));
            windowStart = System.currentTimeMillis();
            lastBatchSent = windowStart;

            samplerThread = new Thread(this::sampleLoop, "perfscope-sampler");
            samplerThread.setDaemon(true);
            samplerThread.start();
        } catch (Throwable t) {
            RUNNING.set(false);
        }
    }

    public void stop() {
        stopRequested = true;
    }

    public boolean isRunning() {
        return RUNNING.get();
    }

    public TelemetryConfig config() {
        return config;
    }

    public Aggregator aggregator() {
        return aggregator;
    }

    /** 每 tick 可调用；只做轻量判断，重活在采样线程。 */
    public void onTick() {
        // 预留：将来做「chunk gen 计时」的事件打点
    }

    private void sampleLoop() {
        while (!stopRequested) {
            try {
                sampleOnce();
                maybeFlush();
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable t) {
                // 采集线程绝不能把模组带崩
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void sampleOnce() {
        // CPU 负载（两次差值）
        long[] times = Sysfs.cpuTimes();
        if (times != null) {
            if (lastCpuTotal > 0) {
                double dTotal = times[0] - lastCpuTotal;
                double dIdle = times[1] - lastCpuIdle;
                if (dTotal > 0) {
                    double load = 1.0 - (dIdle / dTotal);
                    aggregator.series("cpu_load").add(load < 0 ? 0 : (load > 1 ? 1 : load));
                }
            }
            lastCpuTotal = times[0];
            lastCpuIdle = times[1];
        }

        // GPU 占用与温度（读不到就跳过，不编造数据）
        if (config.collectGpuMetrics) {
            double util = Sysfs.gpuUtil();
            if (util >= 0) {
                aggregator.series("gpu_util").add(util);
            }
            double temp = Sysfs.gpuTempC();
            if (temp > 0) {
                aggregator.series("gpu_temp_c").add(temp);
            }
        }

        // 内存
        long avail = Sysfs.memAvailableKb();
        long total = Sysfs.memTotalKb();
        if (avail >= 0 && total > 0) {
            aggregator.series("mem_used_pct").add((total - avail) * 100.0 / total);
        }

        // ---- 扩展系统指标（2026-12-06 加：最全采集）----
        long freq = Sysfs.cpuFreqMaxKhz();
        if (freq > 0) {
            aggregator.series("cpu_freq_mhz").add(freq / 1000.0);
        }
        double cpuTemp = Sysfs.cpuTempC();
        if (cpuTemp > 0) {
            aggregator.series("cpu_temp_c").add(cpuTemp);
        }
        long batt = Sysfs.batteryPct();
        if (batt >= 0) {
            aggregator.series("battery_pct").add(batt);
        }
        double battTemp = Sysfs.batteryTempC();
        if (battTemp > 0) {
            aggregator.series("battery_temp_c").add(battTemp);
        }
        long gpuFreq = Sysfs.gpuFreqKhz();
        if (gpuFreq > 0) {
            aggregator.series("gpu_freq_mhz").add(gpuFreq / 1000.0);
        }
        double load = Sysfs.loadAvg1();
        if (load >= 0) {
            aggregator.series("load_avg_1m").add(load);
        }
        long rss = Sysfs.selfRssMb();
        if (rss > 0) {
            aggregator.series("proc_rss_mb").add(rss);
        }

        // JVM 堆与 GC
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        aggregator.series("jvm_heap_used_mb").add(used / 1048576.0);

        // ---- MC 专属指标（受 collectMcMetrics 开关控制）----
        if (config.collectMcMetrics) {
            int fps = McBridge.fps();
            if (fps > 0) {
                aggregator.series("fps").add(fps);
            }

            double frameMs = McBridge.frameMs();
            if (frameMs > 0) {
                aggregator.series("frame_ms").add(frameMs);
            }

            int chunks = McBridge.chunksLoaded();
            if (chunks >= 0) {
                aggregator.series("chunks_loaded").add(chunks);
            }

            int entities = McBridge.entitiesLoaded();
            if (entities >= 0) {
                aggregator.series("entities_loaded").add(entities);
            }

            // ---- 扩展 MC 指标 ----
            double tickMs = McBridge.avgTickMs();
            if (tickMs > 0) {
                aggregator.series("tick_ms").add(tickMs);
            }
            int pending = McBridge.pendingChunkLoads();
            if (pending >= 0) {
                aggregator.series("chunk_pending").add(pending);
            }
            boolean shaders = McBridge.shadersOn();
            if (shaders != lastShadersOn) {
                lastShadersOn = shaders;
                aggregator.addEvent(System.currentTimeMillis(), "shaders_toggle", shaders ? 1.0 : 0.0, Map.of());
            }

            // 维度是低频信息，只在变化时记一个事件（不是每秒一条）
            String dim = McBridge.dimension();
            if (!dim.isEmpty() && !dim.equals(lastDimension)) {
                lastDimension = dim;
                aggregator.addEvent(System.currentTimeMillis(), "dimension", 0.0,
                        Map.of("dim", dim));
            }
        }
    }

    private void maybeFlush() {
        long now = System.currentTimeMillis();
        if (now - lastBatchSent < config.batchSeconds * 1000L) {
            return;
        }
        lastBatchSent = now;
        try {
            String batchId = UUID.randomUUID().toString();
            aggregator.markWindow(windowStart, now);
            String json = aggregator.toJson(batchId, profile);
            // 总是 submit：它先写预览文件，再按开关与配置决定要不要真的发出去。
            uploader.submit(batchId, json);
            aggregator.reset();
            windowStart = now;
        } catch (Throwable t) {
            // 忽略
        }
    }

    private DeviceProfile buildProfile(java.nio.file.Path gameDir) {
        DeviceProfile.Builder b = new DeviceProfile.Builder();
        b.deviceId = loadOrCreateDeviceId(gameDir);
        b.cpuModel = orUnknown(Sysfs.cpuModel());
        b.cpuCores = Sysfs.cpuCores();
        long totalKb = Sysfs.memTotalKb();
        b.memTotalBytes = totalKb > 0 ? totalKb * 1024 : 0;
        b.mobile = Sysfs.isMobile();
        b.osName = System.getProperty("os.name", "unknown");
        b.osVersion = System.getProperty("os.version", "");
        b.javaVersion = System.getProperty("java.version", "unknown");
        b.mcVersion = orUnknown(minecraftVersion());
        b.loader = "unknown";
        b.launcher = detectLauncher();
        int[] screen = McBridge.screenSize();
        if (screen != null) {
            b.screenWidth = screen[0];
            b.screenHeight = screen[1];
        }
        b.renderDistance = Math.max(0, McBridge.renderDistance());
        b.shadersOn = McBridge.shadersOn();
        return b.build();
    }

    /** MC 版本号（反射）。 */
    static String minecraftVersion() {
        Object mc = McBridge.minecraft();
        if (mc == null) {
            return "unknown";
        }
        try {
            Object v = mc.getClass().getMethod("getVersion").invoke(mc);
            if (v == null) {
                return "unknown";
            }
            Object name = v.getClass().getField("name").get(v);
            Object id = v.getClass().getField("id").get(v);
            return name + " (" + id + ")";
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static String detectLauncher() {
        String env = System.getenv("POJAV_LAUNCHER_HOME");
        if (env != null) {
            return "PojavLauncher";
        }
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("android")) {
            return "Android";
        }
        return "desktop";
    }

    private static String orUnknown(String s) {
        return s == null || s.isEmpty() ? "unknown" : s;
    }

    /** install-id：本地随机 UUID，与 MC 账号零关联。 */
    private static String loadOrCreateDeviceId(java.nio.file.Path gameDir) {
        java.nio.file.Path dir = gameDir.resolve("config");
        java.nio.file.Path file = dir.resolve("m1b-perfscope-device-id");
        try {
            if (java.nio.file.Files.exists(file)) {
                String s = new String(java.nio.file.Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (Exception e) {
            // 读不到就重新生成
        }
        String id = UUID.randomUUID().toString();
        try {
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.write(file, id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            // 写不进去也不影响功能
        }
        return id;
    }

    /** 供 UI 显示的当前指标快照。 */
    public Map<String, Object> snapshot() {
        return aggregator == null ? Map.of() : aggregator.build("preview", profile);
    }

    /** 指标序列（供 HUD 面板读取）。 */
    public MetricSeries series(String name) {
        return aggregator == null ? null : aggregator.series(name);
    }
}
