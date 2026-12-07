-- M1B-PerfScope 增量迁移 2：独立的认领码
-- claim_code 由客户端本地生成（短随机串），与 device_id 分离：
-- 玩家只需要抄写/输入短码，不必暴露完整设备 ID。
ALTER TABLE batches ADD COLUMN claim_code TEXT;

CREATE INDEX IF NOT EXISTS idx_batches_claim ON batches(claim_code);
