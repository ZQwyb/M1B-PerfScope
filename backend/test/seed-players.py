#!/usr/bin/env python3
"""灌带 device_id 的示例数据，用来验证「玩家自报名」链路。
每个模拟玩家一个 device_id，玩家认领后就能在网站上按名字看到自己的设备。
"""
import json, random, time, urllib.request, uuid

API = "https://perfscope.xqwyb.eu.cc/v1/ingest"

PLAYERS = [
    # (device_id, 昵称, MC 版本, 加载器, GPU, CPU, 基准 FPS)
    ("11111111-aaaa-4bbb-8ccc-000000000001", "老王的手机", "26.3", "fabric", "Adreno", "Snapdragon 8 Gen 2", 52),
    ("22222222-aaaa-4bbb-8ccc-000000000002", "平板", "1.21.11", "neoforge", "Mali-G78", "Dimensity 9200", 41),
    ("33333333-aaaa-4bbb-8ccc-000000000003", None, "1.21.1", "fabric", "Intel Iris Xe", "Intel Core i5-12400P", 47),
    ("44444444-aaaa-4bbb-8ccc-000000000004", "网吧机器", "1.21.1", "neoforge", "Intel Iris Xe", "Ryzen 5 5600", 61),
]

VERSIONS = ["1.21.1", "1.21.11", "26.3"]
LOADERS = ["fabric", "neoforge"]
GPUS = ["Adreno", "Mali-G78", "Intel Iris Xe"]
CPUS = ["Snapdragon 8 Gen 2", "Dimensity 9200", "Intel Core i5-12400P", "Ryzen 5 5600"]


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


def post(payload):
    req = urllib.request.Request(
        API, data=json.dumps(payload).encode(),
        headers={"Content-Type": "application/json",
                 "User-Agent": "M1B-PerfScope-Mod/0.1.0 (self-test)"})
    with urllib.request.urlopen(req, timeout=25) as r:
        r.read()


random.seed(7)
now = int(time.time() * 1000)
count = 0
for pi, (dev, alias, ver, loader, gpu, cpu, base_fps) in enumerate(PLAYERS):
    for i in range(6):
        to = now - (6 - i) * (24 * 3600 * 1000 // 6)
        frm = to - 900 * 1000
        n = random.randint(40, 120)
        fps = base_fps + random.uniform(-5, 7)
        metrics = {
            "fps": series(n, fps, 6),
            "frame_ms": series(n, 1000.0 / max(fps, 1), 3),
            "tick_ms": series(n, 50.0, 3),
            "chunk_pending": series(n, random.uniform(0, 35), 10),
            "chunks_loaded": series(n, random.uniform(1200, 3200), 280),
            "entities_loaded": series(n, random.uniform(40, 400), 55),
            "cpu_load": series(n, random.uniform(0.35, 0.85), 0.12),
            "cpu_freq_mhz": series(n, random.uniform(1800, 2800), 200),
            "cpu_temp_c": series(n, random.uniform(38, 68), 6),
            "gpu_util": series(n, random.uniform(0.4, 0.95), 0.15),
            "gpu_temp_c": series(n, random.uniform(40, 66), 4),
            "gpu_freq_mhz": series(n, random.uniform(500, 850), 80),
            "mem_used_pct": series(n, random.uniform(35, 78), 8),
            "jvm_heap_used_mb": series(n, random.uniform(400, 1800), 200),
            "proc_rss_mb": series(n, random.uniform(900, 3400), 300),
            "load_avg_1m": series(n, random.uniform(0.4, 3.5), 0.6),
            "battery_pct": series(n, random.uniform(35, 100), 12),
            "battery_temp_c": series(n, random.uniform(28, 42), 4),
        }
        profile = {
            "mc_version": ver, "loader": loader, "os": "Linux",
            "gpu_vendor": gpu, "gpu_renderer": gpu + " (示例)",
            "cpu_model": cpu, "cpu_cores": 8,
            "java_version": "21.0.5", "mem_total": 12288 * 1024 * 1024,
            "screen": "1080x2400", "render_distance": 12, "shaders": False,
            "mobile": True, "launcher": "PojavLauncher",
            "device_id": dev,
        }
        post({
            "schema": 1,
            "batch_id": "demo-p%d-%02d" % (pi, i),
            "profile": profile,
            "window": {"from": frm, "to": to},
            "metrics": metrics,
            "events": [],
        })
        count += 1

print("seeded", count, "batches across", len(PLAYERS), "devices")
print("claim codes (= device_id, 用于测试认领):")
for dev, alias, *_ in PLAYERS:
    print("  ", dev, "->", alias or "(匿名)")
