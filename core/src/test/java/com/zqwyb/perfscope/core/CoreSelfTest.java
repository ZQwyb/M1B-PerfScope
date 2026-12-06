package com.zqwyb.perfscope.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * core 自测：不依赖 JUnit，javac + java 直接跑。
 *
 * <p>覆盖：JSON 序列化、分位数、聚合载荷结构、配置原子写与损坏自愈、
 * 以及隐私红线（画像里不得出现身份类字段）。</p>
 *
 * <p>跑法：
 * <pre>
 *   javac -d out core/src/main/java/com/zqwyb/perfscope/core/*.java \
 *       core/src/test/java/com/zqwyb/perfscope/core/CoreSelfTest.java
 *   java -cp out com.zqwyb.perfscope.core.CoreSelfTest
 * </pre>
 */
public final class CoreSelfTest {

    private static int failures;

    public static void main(String[] args) throws Exception {
        testJson();
        testMetricSeries();
        testAggregator();
        testConfig();
        testProfilePrivacy();
        testPreview();
        testSysfs();
        System.out.println();
        if (failures == 0) {
            System.out.println("core 自测：全部通过");
        } else {
            System.out.println("core 自测：" + failures + " 项失败");
            System.exit(1);
        }
    }

    private static void ok(boolean cond, String msg) {
        if (cond) {
            System.out.println("  PASS  " + msg);
        } else {
            failures++;
            System.out.println("  FAIL  " + msg);
        }
    }

    private static void eq(Object actual, Object expect, String msg) {
        boolean same = (actual == null) ? expect == null : actual.equals(expect);
        ok(same, msg + (same ? "" : "（期望 " + expect + "，实际 " + actual + "）"));
    }
    private static void testJson() {
        System.out.println("== JSON 序列化 ==");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "a\"b\\c");
        m.put("i", 42);
        m.put("d", 1.5);
        m.put("b", true);
        m.put("n", null);
        m.put("arr", java.util.List.of(1, 2, 3));
        String js = Json.stringify(m);
        ok(js.startsWith("{"), "对象以 { 开头");
        ok(js.contains("\\\"a\\\"b\\\\c\\\"") || js.contains("a\\\"b"), "字符串里的引号与反斜杠被转义");
        ok(js.contains("\"i\":42"), "整数原样输出");
        ok(js.contains("\"b\":true"), "布尔原样输出");
        ok(js.contains("\"n\":null"), "null 输出为 null");
        ok(js.contains("\"arr\":[1,2,3]"), "数组输出");
        ok(js.indexOf("\"s\"") < js.indexOf("\"i\""), "保持插入顺序");

        Map<String, String> flat = MiniJson.parseFlat("{\"a\":\"1\",\"b\":\"2\",\"c\":true}");
        eq(flat.get("a"), "1", "MiniJson 解析字符串值");
        eq(flat.get("b"), "2", "MiniJson 解析第二个字段");
        ok(flat.containsKey("c"), "MiniJson 解析布尔字段");
    }

    private static void testMetricSeries() {
        System.out.println();
        System.out.println("== 分位数 ==");
        MetricSeries s = new MetricSeries("frame_ms", 100);
        for (int i = 1; i <= 100; i++) {
            s.add(i);
        }
        Map<String, Object> snap = s.snapshot();
        eq(snap.get("n"), 100L, "样本数 = 100");
        eq(snap.get("min"), 1.0, "最小值 = 1");
        eq(snap.get("max"), 100.0, "最大值 = 100");
        eq(snap.get("avg"), 50.5, "平均值 = 50.5");
        // 分位数口径：最近秩法（ceil(p*N)-1），不做插值 —— p95 就是真实观测到的那个值
        eq(snap.get("p50"), 50.0, "p50 = 50（最近秩）");
        eq(snap.get("p95"), 95.0, "p95 = 95（最近秩）");
        eq(snap.get("p99"), 99.0, "p99 = 99（最近秩）");

        MetricSeries odd = new MetricSeries("odd", 10);
        for (int i = 1; i <= 3; i++) {
            odd.add(i);
        }
        Map<String, Object> os = odd.snapshot();
        eq(os.get("p50"), 2.0, "3 个样本时 p50 = 2（最近秩）");
        eq(os.get("p95"), 3.0, "3 个样本时 p95 = 3（最近秩）");

        s.reset();
        eq(s.snapshot().get("n"), 0L, "reset 后样本数归零");
        eq(s.snapshot().get("p50"), 0.0, "空序列 p50 = 0");
    }
    private static void testAggregator() {
        System.out.println();
        System.out.println("== 聚合载荷 ==");
        Aggregator agg = new Aggregator(100);
        agg.series("frame_ms").add(10.0);
        agg.series("frame_ms").add(20.0);
        agg.series("cpu_load").add(0.5);
        agg.addEvent(1700000000000L, "chunk_gen", 12.5, Map.of("biomes", 4));
        agg.markWindow(1700000000000L, 1700000900000L);

        DeviceProfile.Builder b = new DeviceProfile.Builder();
        b.deviceId = "test-device";
        b.mcVersion = "1.21.1";
        b.loader = "fabric";
        DeviceProfile profile = b.build();

        Map<String, Object> payload = agg.build("batch-1", profile);
        eq(payload.get("schema"), 1, "schema = 1");
        eq(payload.get("batch_id"), "batch-1", "batch_id 正确");
        ok(payload.get("profile") instanceof Map, "profile 是对象");
        ok(payload.get("window") instanceof Map, "window 是对象");
        ok(payload.get("metrics") instanceof Map, "metrics 是对象");
        ok(payload.get("events") instanceof java.util.List, "events 是数组");

        @SuppressWarnings("unchecked")
        Map<String, Object> win = (Map<String, Object>) payload.get("window");
        eq(win.get("from"), 1700000000000L, "window.from 正确");
        eq(win.get("to"), 1700000900000L, "window.to 正确");

        @SuppressWarnings("unchecked")
        Map<String, Object> metrics = (Map<String, Object>) payload.get("metrics");
        ok(metrics.containsKey("frame_ms"), "metrics 含 frame_ms");
        ok(metrics.containsKey("cpu_load"), "metrics 含 cpu_load");

        @SuppressWarnings("unchecked")
        Map<String, Object> fm = (Map<String, Object>) metrics.get("frame_ms");
        eq(fm.get("n"), 2L, "frame_ms 样本数 = 2");
        eq(fm.get("max"), 20.0, "frame_ms 最大值 = 20");

        String js = agg.toJson("batch-1", profile);
        ok(js.contains("\"schema\":1"), "toJson 含 schema");
        ok(js.contains("\"batch_id\":\"batch-1\""), "toJson 含 batch_id");
        ok(js.contains("\"frame_ms\""), "toJson 含指标名");
        ok(js.contains("chunk_gen"), "toJson 含事件类型");

        agg.reset();
        eq(agg.eventCount(), 0, "reset 后事件数归零");
    }
    private static void testConfig() throws IOException {
        System.out.println();
        System.out.println("== 配置：原子写与损坏自愈 ==");
        Path dir = Files.createTempDirectory("perfscope-test");
        TelemetryConfig cfg = TelemetryConfig.load(dir);
        ok(!cfg.uploadEnabled, "上传默认关闭（合规红线）");
        ok(cfg.enabled, "采集默认开启");

        Path file = dir.resolve("m1b-perfscope.json");
        ok(Files.exists(file), "配置文件已落盘");
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        ok(raw.contains("uploadEnabled"), "配置文件含 uploadEnabled 字段");

        // 半截 JSON（模拟进程被杀）应当被自愈，而不是抛异常
        Files.writeString(file, "{\"enabled\": true, \"uploadEn", StandardCharsets.UTF_8);
        TelemetryConfig again = TelemetryConfig.load(dir);
        ok(again != null, "损坏的配置不会抛异常");
        ok(!again.uploadEnabled, "损坏恢复后上传仍为关闭（不会因为损坏就变成开启）");

        // 改过配置再读回来应当保留
        TelemetryConfig edited = TelemetryConfig.load(dir);
        edited.uploadEnabled = false;
        edited.batchSeconds = 600;
        edited.save();
        TelemetryConfig reloaded = TelemetryConfig.load(dir);
        eq(reloaded.batchSeconds, 600, "重写后 batchSeconds 保留");
        ok(!reloaded.uploadEnabled, "重写后 uploadEnabled 仍为 false");

        // 清理临时目录里的测试残留
        try (java.util.stream.Stream<Path> st = Files.list(dir)) {
            st.forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 忽略
                }
            });
        }
        Files.deleteIfExists(dir);
    }

    private static void testProfilePrivacy() {
        System.out.println();
        System.out.println("== 隐私红线 ==");
        DeviceProfile.Builder b = new DeviceProfile.Builder();
        b.deviceId = "11111111-2222-3333-4444-555555555555";
        b.gpuRenderer = "Adreno (TM) 740";
        b.gpuVendor = "Qualcomm";
        b.cpuModel = "Snapdragon 8 Gen 2";
        b.mcVersion = "26.3";
        b.loader = "neoforge";
        Map<String, Object> m = b.build().toMap();

        String[] forbidden = {"username", "user_name", "uuid", "player", "email", "ip", "ip_address",
                "chat", "message", "x", "y", "z", "pos", "coords", "mods", "mod_list", "server"};
        for (String f : forbidden) {
            ok(!m.containsKey(f), "画像不含字段 " + f);
        }
        ok(m.containsKey("device_id"), "画像含 device_id（本地随机 UUID）");
        ok(m.containsKey("gpu_renderer"), "画像含 gpu_renderer");
        ok(m.containsKey("mc_version"), "画像含 mc_version");
        ok(m.containsKey("loader"), "画像含 loader");
    }


    private static void testPreview() throws IOException {
        System.out.println();
        System.out.println("== 上报前预览 ==");
        Path dir = Files.createTempDirectory("perfscope-preview");
        Path preview = dir.resolve("m1b-perfscope").resolve("last-batch.json");

        Uploader up = new Uploader("");
        up.setPreviewFile(preview);
        // 没有配置收集端（上传关闭），但预览必须照样写出来
        up.submit("batch-preview-1", "{\"schema\":1,\"batch_id\":\"batch-preview-1\"}");

        ok(Files.exists(preview), "预览文件已写出（上传关着也写）");
        String txt = Files.readString(preview, StandardCharsets.UTF_8);
        ok(txt.contains("batch-preview-1"), "预览内容就是这一批的原始 JSON");
        ok(txt.startsWith("{"), "预览是明文 JSON（不是 gzip）");

        // 第二次上报应覆盖而不是追加
        up.submit("batch-preview-2", "{\"schema\":1,\"batch_id\":\"batch-preview-2\"}");
        String txt2 = Files.readString(preview, StandardCharsets.UTF_8);
        ok(txt2.contains("batch-preview-2") && !txt2.contains("batch-preview-1"), "预览是最新一批（覆盖而非追加）");

        try (java.util.stream.Stream<Path> st = Files.walk(dir)) {
            st.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 忽略
                }
            });
        }
    }

    private static void testSysfs() {
        System.out.println();
        System.out.println("== 系统读取（只要求不抛异常） ==");
        long[] times = Sysfs.cpuTimes();
        ok(times != null && times.length >= 2, "cpuTimes 返回数组");
        ok(Sysfs.memTotalKb() > 0, "memTotalKb > 0（实际 " + Sysfs.memTotalKb() + "）");
        ok(Sysfs.cpuCores() > 0, "cpuCores > 0（实际 " + Sysfs.cpuCores() + "）");
        ok(Sysfs.cpuModel() != null && !Sysfs.cpuModel().isEmpty(), "cpuModel 非空");
    }
}
