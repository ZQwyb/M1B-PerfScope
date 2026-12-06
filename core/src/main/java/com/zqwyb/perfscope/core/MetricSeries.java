package com.zqwyb.perfscope.core;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 单条时间序列的滚动统计。
 *
 * <p>用固定容量环形缓冲保存最近的原始样本，flush 时排序求分位数——
 * 比固定桶直方图更准（分位数误差为零），代价是内存固定（默认 2048 个 double = 16KB）。</p>
 *
 * <p>core 层不依赖任何 MC 类，可以在纯 JVM 里做单元测试。</p>
 */
public final class MetricSeries {

    private final String name;
    private final double[] buf;
    private int size;
    private int head;
    private long count;
    private double sum;
    private double min = Double.MAX_VALUE;
    private double max = -Double.MAX_VALUE;

    public MetricSeries(String name, int capacity) {
        this.name = name;
        this.buf = new double[Math.max(16, capacity)];
    }

    public String name() {
        return name;
    }

    public void add(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return;
        }
        buf[head] = v;
        head = (head + 1) % buf.length;
        if (size < buf.length) {
            size++;
        }
        count++;
        sum += v;
        if (v < min) {
            min = v;
        }
        if (v > max) {
            max = v;
        }
    }

    public long totalCount() {
        return count;
    }

    /** 清空窗口数据（上报成功后调用）。保留对象，避免并发查找抖动。 */
    public void reset() {
        size = 0;
        head = 0;
        count = 0;
        sum = 0;
        min = Double.MAX_VALUE;
        max = -Double.MAX_VALUE;
    }

    /**
     * 生成可 JSON 化的快照：p50 / p95 / p99 / min / max / avg / n。
     *
     * <p>分位数口径是**最近秩法**（下标 = ceil(p × n) − 1），不做插值：
     * p95 就是真实观测到的那个值，而不是在两个观测值之间插出来的。
     * 这样「p95 帧时间 = 18.9 ms」永远对应一次真实的慢帧，便于回溯。
     */
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("n", count);
        if (size == 0) {
            m.put("p50", 0.0);
            m.put("p95", 0.0);
            m.put("p99", 0.0);
            m.put("min", 0.0);
            m.put("max", 0.0);
            m.put("avg", 0.0);
            return m;
        }
        double[] sorted = Arrays.copyOf(buf, size);
        Arrays.sort(sorted);
        m.put("p50", pct(sorted, 0.50));
        m.put("p95", pct(sorted, 0.95));
        m.put("p99", pct(sorted, 0.99));
        m.put("min", min == Double.MAX_VALUE ? 0.0 : min);
        m.put("max", max == -Double.MAX_VALUE ? 0.0 : max);
        m.put("avg", sum / count);
        return m;
    }

    private static double pct(double[] sorted, double p) {
        if (sorted.length == 0) {
            return 0.0;
        }
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        if (idx < 0) {
            idx = 0;
        }
        if (idx >= sorted.length) {
            idx = sorted.length - 1;
        }
        return sorted[idx];
    }
}
