-- M1B-PerfScope 遥测库增量迁移：玩家自报名（B 方案）
-- 1) batches 加 device_id（客户端本地随机 UUID，与 MC 账号零关联）
ALTER TABLE batches ADD COLUMN device_id TEXT;

-- 2) 建索引：按设备聚合
CREATE INDEX IF NOT EXISTS idx_batches_device ON batches(device_id);

-- 3) 认领表：玩家主动填昵称绑定设备
--    claim_code 是客户端本地生成的随机串，只在认领时提交一次，服务端不主动索取
CREATE TABLE IF NOT EXISTS device_claims (
    device_id  TEXT PRIMARY KEY,
    alias      TEXT NOT NULL,
    claimed_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_claims_alias ON device_claims(alias);
