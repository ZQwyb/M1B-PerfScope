package com.zqwyb.perfscope.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 批量聚合器：把窗口期内的采样汇总成一份上报 payload。
 *
 * <p>单批目标大小 &lt;= 4KB（gzip 后 &lt;= 1.2KB）。
 * 超过 4KB 时按事件数量裁剪，优先保留分位数与计数，砍掉最老的事件。</p>
 */
public final class Aggregator {

    /** 单批软上限（未压缩字节）。 */
    public static final int MAX_BATCH_BYTES = 4096;

    private final Map<String, MetricSeries> series = new LinkedHashMap<>();
    private final List<Map<String, Object>> events = new ArrayList<>();
    private final int maxEvents;
    private long windowFrom;
    private long windowTo;

    public Aggregator(int maxEvents) {
        this.maxEvents = Math.max(1, maxEvents);
    }

    public MetricSeries series(String name) {
        return series.computeIfAbsent(name, n -> new MetricSeries(n, 2048));
    }

    public void addEvent(long ts, String type, double value, Map<String, Object> ctx) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("t", ts);
        e.put("type", type);
        if (value != 0) {
            e.put("v", value);
        }
        if (ctx != null && !ctx.isEmpty()) {
            e.put("ctx", ctx);
        }
        events.add(e);
        // 队列有界：溢出丢最旧
        while (events.size() > maxEvents) {
            events.remove(0);
        }
    }

    public void markWindow(long from, long to) {
        this.windowFrom = from;
        this.windowTo = to;
    }

    public int eventCount() {
        return events.size();
    }

    /** 生成 payload（Map 形态，交给 Json 序列化）。 */
    public Map<String, Object> build(String batchId, DeviceProfile profile) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        for (Map.Entry<String, MetricSeries> e : series.entrySet()) {
            metrics.put(e.getKey(), e.getValue().snapshot());
        }
        Map<String, Object> win = new LinkedHashMap<>();
        win.put("from", windowFrom);
        win.put("to", windowTo);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 1);
        root.put("batch_id", batchId);
        root.put("profile", profile == null ? new LinkedHashMap<String, Object>() : profile.toMap());
        root.put("window", win);
        root.put("metrics", metrics);
        root.put("events", events);
        return root;
    }

    /** 序列化并按上限裁剪事件数，直到 JSON 长度达标。 */
    public String toJson(String batchId, DeviceProfile profile) {
        String json = Json.stringify(build(batchId, profile));
        while (json.length() > MAX_BATCH_BYTES && !events.isEmpty()) {
            int cut = Math.max(1, events.size() / 4);
            for (int i = 0; i < cut; i++) {
                events.remove(0);
            }
            json = Json.stringify(build(batchId, profile));
        }
        return json;
    }

    /** 清空窗口数据（上报成功后调用）。 */
    public void reset() {
        for (MetricSeries s : series.values()) {
            s.reset();
        }
        events.clear();
    }
}
