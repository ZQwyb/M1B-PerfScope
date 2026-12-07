#!/usr/bin/env python3
"""往遥测库灌一批示例数据，让仪表盘图表有内容。
真实数据到达后同表并存；示例批次 batch_id 一律以 demo- 开头，便于区分与清理。
"""
import json, random, time, urllib.request

API = "https://www.xqwyb.eu.cc/dashboard/api/v1/ingest"

VERSIONS = [
    ("1.21.1", "fabric"), ("1.21.1", "neoforge"),
    ("1.21.11", "fabric"), ("1.21.11", "neoforge"),
    ("26.3", "fabric"), ("26.3", "neoforge"),
]
# (厂商, 频率基准 MHz, 温度基准 °C, FPS 基准)
GPUS = [("Adreno", 740, 62, 44), ("Mali-G78", 610, 58, 45), ("Intel Iris Xe", 550, 56, 42)]
CPUS = ["Snapdragon 8 Gen 2", "Dimensity 9200", "Intel Core i5-12400P"]

def series(n, base, spread):
    vals = [max(0.0, random.gauss(base, spread)) for _ in range(n)]
    s = sorted(vals)
    def q(p):
        return round(s[min(len(s) - 1, int(len(s) * p))], 2)
    return {
        "n": n,
        "p50": q(0.5), "p95": q(0.95), "p99": q(0.99),
        "min": round(min(vals), 2), "max": round(max(vals), 2),
        "avg": round(sum(vals) / len(vals), 2),
    }

random.seed(20261207)
now = int(time.time() * 1000)
count = 0
for i in range(28):
    ver, loader = VERSIONS[i % len(VERSIONS)]
    gvendor, gfreq, gtemp, fps_base = GPUS[i % len(GPUS)]
    cpu = CPUS[i % len(CPUS)]
    # 越早的批次时间越靠前，铺满 24 小时
    ago = (27 - i) * (24 * 3600 * 1000 // 28)
    to = now - ago
    from_ = to - 900 * 1000
    n = random.randint(40, 120)
    fps = fps_base + random.uniform(-6, 8)
    metrics = {
        "fps": series(n, fps, 7),
        "frame_ms": series(n, 1000.0 / max(fps, 1), 3),
        "tick_ms": series(n, 50.0, 3),
        "chunk_pending": series(n, random.uniform(0, 40), 12),
        "chunks_loaded": series(n, random.uniform(1200, 3400), 300),
        "entities_loaded": series(n, random.uniform(40, 420), 60),
        "cpu_load": series(n, random.uniform(0.35, 0.85), 0.12),
        "cpu_freq_mhz": series(n, random.uniform(1800, 2800), 200),
        "cpu_temp_c": series(n, random.uniform(38, 68), 6),
        "gpu_util": series(n, random.uniform(0.4, 0.95), 0.15),
        "gpu_temp_c": series(n, gtemp, 4),
        "gpu_freq_mhz": series(n, gfreq, 90),
        "mem_used_pct": series(n, random.uniform(35, 78), 8),
        "jvm_heap_used_mb": series(n, random.uniform(400, 1800), 200),
        "proc_rss_mb": series(n, random.uniform(900, 3400), 300),
        "load_avg_1m": series(n, random.uniform(0.4, 3.5), 0.6),
        "battery_pct": series(n, random.uniform(35, 100), 12),
        "battery_temp_c": series(n, random.uniform(28, 42), 4),
    }
    payload = {
        "schema": 1,
        "batch_id": "demo-%03d-%s-%s" % (i, ver, loader),
        "profile": {
            "mc_version": ver, "loader": loader, "os": "Linux",
            "gpu_vendor": gvendor, "gpu_renderer": gvendor + " (示例)",
            "cpu_model": cpu, "cpu_cores": 8,
            "java_version": "21.0.5", "memory_total_mb": 12288,
            "screen_w": 1080, "screen_h": 2400,
            "render_distance": 12, "shaders": False,
        },
        "window": {"from": from_, "to": to},
        "metrics": metrics,
        "events": [],
    }
    req = urllib.request.Request(
        API, data=json.dumps(payload).encode(),
        headers={"Content-Type": "application/json", "User-Agent": "M1B-PerfScope-Mod/0.1.0 (self-test)"})
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            r.read()
        count += 1
    except Exception as e:
        print("fail", i, str(e)[:80])
        break
print("seeded", count, "demo batches")
