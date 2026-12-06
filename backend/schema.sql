# M1B-PerfScope 遥测收集端 —— D1 数据库结构

-- 一批 = 一次上报（窗口期通常是 15 分钟）
CREATE TABLE IF NOT EXISTS batches (
    batch_id      TEXT PRIMARY KEY,
    received_at   INTEGER NOT NULL,      -- 服务端收到的 unix 毫秒
    window_from   INTEGER,
    window_to     INTEGER,
    mc_version    TEXT,
    loader        TEXT,                   -- fabric / neoforge
    os            TEXT,
    gpu_vendor    TEXT,
    cpu_model     TEXT,
    profile_json  TEXT                    -- 完整画像（JSON），排查时用
);

-- 指标分位快照：一个批次 × 一个指标一行
CREATE TABLE IF NOT EXISTS metric_samples (
    batch_id  TEXT NOT NULL,
    metric    TEXT NOT NULL,
    n         INTEGER,
    p50       REAL,
    p95       REAL,
    p99       REAL,
    min       REAL,
    max       REAL,
    avg       REAL,
    PRIMARY KEY (batch_id, metric)
);

-- 事件打点（chunk 生成计时等），将来做细分分析用
CREATE TABLE IF NOT EXISTS events (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    batch_id TEXT NOT NULL,
    ts       INTEGER,
    type     TEXT,
    value    REAL,
    ctx_json TEXT
);

CREATE INDEX IF NOT EXISTS idx_batches_received ON batches(received_at);
CREATE INDEX IF NOT EXISTS idx_batches_mc ON batches(mc_version, loader);
CREATE INDEX IF NOT EXISTS idx_batches_gpu ON batches(gpu_vendor);
CREATE INDEX IF NOT EXISTS idx_metrics_name ON metric_samples(metric);
CREATE INDEX IF NOT EXISTS idx_events_batch ON events(batch_id);
CREATE INDEX IF NOT EXISTS idx_events_ts ON events(ts);
