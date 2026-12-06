package com.zqwyb.perfscope.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 遥测配置：<游戏目录>/config/m1b-perfscope.json
 *
 * <p>写入策略沿用 M1B-GPUWorldGen 已经踩过坑验证过的做法：
 * 先写 .tmp，再 ATOMIC_MOVE 替换。手机端进程经常被系统/启动器直接杀掉，
 * 原地截断写入会留下半截 JSON，导致下次启动解析失败。</p>
 *
 * <p>合规红线：uploadEnabled 默认 false。上传必须由玩家主动开启。</p>
 */
public final class TelemetryConfig {

    public boolean enabled = true;
    public boolean uploadEnabled = false;
    public String endpoint = "";
    public int batchSeconds = 900;
    public boolean collectMcMetrics = true;
    public boolean collectGpuMetrics = true;
    public boolean showOverlay = true;
    /** 上报失败后静默停报的分钟数，避免离线玩家反复重试。 */
    public int backoffMinutes = 30;
    /** 事件队列上限，溢出丢最旧。 */
    public int maxEvents = 200;
    /** 本地留档（仅本地，不上传），便于玩家自己排查。 */
    public boolean keepLocalLog = true;
    public int localLogDays = 7;

    private Path file;

    public static TelemetryConfig load(Path configDir) {
        TelemetryConfig cfg = new TelemetryConfig();
        cfg.file = configDir.resolve("m1b-perfscope.json");
        String raw = cfg.readRaw();
        if (raw == null) {
            cfg.save();
            return cfg;
        }
        try {
            cfg.applyJson(raw);
        } catch (RuntimeException e) {
            // 损坏配置：备份后重建默认值，绝不让模组因为配置坏掉而启动失败
            try {
                Files.copy(cfg.file, cfg.file.resolveSibling(cfg.file.getFileName() + ".bak"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // 备份失败也继续
            }
            cfg.resetToDefaults();
            cfg.save();
        }
        return cfg;
    }

    private String readRaw() {
        try {
            if (file == null || !Files.exists(file)) {
                return null;
            }
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** 极简 JSON 解析：只认扁平 key，不引外部依赖。 */
    private void applyJson(String raw) {
        Map<String, String> kv = MiniJson.parseFlat(raw);
        String s;
        if ((s = kv.get("enabled")) != null) {
            enabled = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("uploadEnabled")) != null) {
            uploadEnabled = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("endpoint")) != null) {
            endpoint = s;
        }
        if ((s = kv.get("batchSeconds")) != null) {
            batchSeconds = clampInt(s, 60, 86400, batchSeconds);
        }
        if ((s = kv.get("collectMcMetrics")) != null) {
            collectMcMetrics = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("collectGpuMetrics")) != null) {
            collectGpuMetrics = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("showOverlay")) != null) {
            showOverlay = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("backoffMinutes")) != null) {
            backoffMinutes = clampInt(s, 1, 1440, backoffMinutes);
        }
        if ((s = kv.get("maxEvents")) != null) {
            maxEvents = clampInt(s, 10, 5000, maxEvents);
        }
        if ((s = kv.get("keepLocalLog")) != null) {
            keepLocalLog = Boolean.parseBoolean(s);
        }
        if ((s = kv.get("localLogDays")) != null) {
            localLogDays = clampInt(s, 1, 90, localLogDays);
        }
    }

    private static int clampInt(String s, int min, int max, int def) {
        try {
            int v = Integer.parseInt(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void resetToDefaults() {
        enabled = true;
        uploadEnabled = false;
        endpoint = "";
        batchSeconds = 900;
        collectMcMetrics = true;
        collectGpuMetrics = true;
        showOverlay = true;
        backoffMinutes = 30;
        maxEvents = 200;
        keepLocalLog = true;
        localLogDays = 7;
    }

    public void save() {
        if (file == null) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled);
        m.put("uploadEnabled", uploadEnabled);
        m.put("endpoint", endpoint);
        m.put("batchSeconds", batchSeconds);
        m.put("collectMcMetrics", collectMcMetrics);
        m.put("collectGpuMetrics", collectGpuMetrics);
        m.put("showOverlay", showOverlay);
        m.put("backoffMinutes", backoffMinutes);
        m.put("maxEvents", maxEvents);
        m.put("keepLocalLog", keepLocalLog);
        m.put("localLogDays", localLogDays);
        String body = Json.stringify(m);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, body.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // 写不进去也不能影响游戏
        }
    }

    /** 供 UI 显示当前状态（不含任何敏感信息）。 */
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled);
        m.put("uploadEnabled", uploadEnabled);
        m.put("batchSeconds", batchSeconds);
        m.put("endpoint", endpoint);
        return m;
    }
}
