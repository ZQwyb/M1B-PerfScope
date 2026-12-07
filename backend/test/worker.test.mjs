// 本地自测：用假 D1 跑通「mod 发出的载荷 → Worker 入库 → 统计查询」的完整契约。
// 用法：node backend/test/worker.test.mjs

import { gzipSync } from 'node:zlib';

import worker from '../worker.js';

/* ---------- 假 D1 ---------- */
class FakeDB {
  constructor() {
    this.tables = { batches: [], metric_samples: [], events: [] };
  }

  prepare(sql) {
    const db = this;
    const stmt = {
      sql,
      params: [],
      bind(...p) { return { ...stmt, params: p }; },
      async first() {
        const t = tableOf(sql);
        if (t === 'batches') {
          const hit = db.tables.batches.find((r) => r.batch_id === this.params[0]);
          return hit || null;
        }
        return null;
      },
      async all() {
        const t = tableOf(sql);
        if (t === 'metric_samples') {
          return { results: db.tables.metric_samples.slice() };
        }
        if (t === 'batches') {
          return { results: db.tables.batches.slice() };
        }
        return { results: [] };
      },
      async run() {
        const t = tableOf(sql);
        const p = this.params;
        if (t === 'batches') {
          db.tables.batches.push({
            batch_id: p[0], received_at: p[1], window_from: p[2],
            window_to: p[3], mc_version: p[4], loader: p[5],
            os: p[6], gpu_vendor: p[7], cpu_model: p[8],
            profile_json: p[9],
          });
        }
        return { success: true };
      },
    };
    return stmt;
  }

  async batch(stmts) {
    for (const s of stmts) {
      const t = tableOf(s.sql);
      if (t === 'metric_samples') {
        this.tables.metric_samples.push({
          batch_id: s.params[0], metric: s.params[1], n: s.params[2],
          p50: s.params[3], p95: s.params[4], p99: s.params[5],
          min: s.params[6], max: s.params[7], avg: s.params[8],
        });
      } else if (t === 'events') {
        this.tables.events.push({
          batch_id: s.params[0], ts: s.params[1], type: s.params[2],
          value: s.params[3], ctx_json: s.params[4],
        });
      }
    }
    return [];
  }
}

function tableOf(sql) {
  if (/INSERT INTO batches/.test(sql)) return 'batches';
  if (/INSERT OR REPLACE INTO metric_samples/.test(sql)) return 'metric_samples';
  if (/INSERT INTO events/.test(sql)) return 'events';
  if (/FROM metric_samples/.test(sql)) return 'metric_samples';
  if (/FROM batches/.test(sql)) return 'batches';
  return 'unknown';
}
