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
      // 真实 D1 的 bind() 返回一个**新的**语句对象（绑定不可变），
      // 这里必须照做，否则所有行会共享最后一份参数。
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
  if (/FROM batches/.test(sql)) return 'batches';
  if (/INSERT INTO batches/.test(sql)) return 'batches';
  if (/INSERT OR REPLACE INTO metric_samples/.test(sql)) return 'metric_samples';
  if (/INSERT INTO events/.test(sql)) return 'events';
  if (/FROM metric_samples/.test(sql)) return 'metric_samples';
  return 'unknown';
}
/* ---------- 断言小工具 ---------- */
let failures = 0;
function ok(cond, msg) {
  if (cond) {
    console.log('  PASS  ' + msg);
  } else {
    failures++;
    console.log('  FAIL  ' + msg);
  }
}

/* ---------- 1. 造一个与 mod 完全一致的载荷 ---------- */
const payload = {
  schema: 1,
  batch_id: 'b-2026-12-06-0001',
  profile: {
    device_id: '11111111-2222-3333-4444-555555555555',
    gpu_renderer: 'NVIDIA GeForce RTX 4070',
    gpu_vendor: 'NVIDIA',
    gl_version: '4.6.0',
    gl_api: 'GLES',
    cpu_model: 'AMD Ryzen 7 5800X',
    cpu_cores: 16,
    mem_total: 34359738368,
    os: 'Windows 11',
    os_version: '11',
    mobile: false,
    launcher: 'vanilla',
    mc_version: '1.21.1',
    loader: 'fabric',
    java_version: '21',
    modpack_hash: 'abc123',
    screen_width: 2560,
    screen_height: 1440,
    render_distance: 12,
    shaders_on: false,
    gl_ext_hash: 'deadbeef',
  },
  window: { from: 1700000000000, to: 1700000900000 },
  metrics: {
    frame_ms: { n: 900, p50: 12.3, p95: 18.9, p99: 25.1, min: 9.8, max: 40.2, avg: 13.1 },
    cpu_load: { n: 900, p50: 0.22, p95: 0.48, p99: 0.71, min: 0.05, max: 0.99, avg: 0.25 },
  },
  events: [
    { t: 1700000012345, type: 'chunk_gen', v: 12.5, ctx: { biomes: 4 } },
  ],
};

const body = gzipSync(Buffer.from(JSON.stringify(payload), 'utf8'));

const pending = [];
const ctx = { waitUntil: (p) => { pending.push(Promise.resolve(p)); } };
const db = new FakeDB();
const env = { DB: db };

console.log('== 1. ingest ==');
const req = new Request('https://example.workers.dev/v1/ingest', {
  method: 'POST',
  headers: {
    'Content-Type': 'application/json',
    'Content-Encoding': 'gzip',
    'X-Batch-Id': payload.batch_id,
  },
  body,
});

const res = await worker.fetch(req, env, ctx);
const bodyText = await res.text();
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
ok(res.status === 200, 'ingest 返回 200（实际 ' + res.status + '，' + bodyText + '）');
ok(JSON.parse(bodyText).ok === true, 'ingest 返回 ok=true');

ok(db.tables.batches.length === 1, 'batches 表写入 1 行（实际 ' + db.tables.batches.length + '）');
ok(db.tables.metric_samples.length === 2, 'metric_samples 写入 2 行（实际 ' + db.tables.metric_samples.length + '）');
ok(db.tables.events.length === 1, 'events 写入 1 行（实际 ' + db.tables.events.length + '）');

const b = db.tables.batches[0];
ok(b && b.mc_version === '1.21.1', 'batch 记录了 mc_version');
ok(b && b.loader === 'fabric', 'batch 记录了 loader');
ok(b && b.gpu_vendor === 'NVIDIA', 'batch 记录了 gpu_vendor');

const fm = db.tables.metric_samples.find((r) => r.metric === 'frame_ms');
ok(fm && fm.p95 === 18.9, 'frame_ms 的 p95 正确入库');
ok(fm && fm.n === 900, 'frame_ms 的样本数正确入库');
console.log('');
console.log('== 2. 幂等：同一 batch_id 重复上报不重复入库 ==');
const res2 = await worker.fetch(new Request('https://example.workers.dev/v1/ingest', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json', 'Content-Encoding': 'gzip', 'X-Batch-Id': payload.batch_id },
  body: gzipSync(Buffer.from(JSON.stringify(payload), 'utf8')),
}), env, ctx);
await res2.text();
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
ok(db.tables.batches.length === 1, '重复上报后 batches 仍只有 1 行（实际 ' + db.tables.batches.length + '）');
ok(db.tables.metric_samples.length === 2, '重复上报后 metric_samples 仍只有 2 行');

console.log('');
console.log('== 3. 非 gzip 明文也能收 ==');
const plain = { ...payload, batch_id: 'b-plain-0002' };
const res3 = await worker.fetch(new Request('https://example.workers.dev/v1/ingest', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(plain),
}), env, ctx);
await res3.text();
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
await Promise.all(pending.splice(0));
ok(res3.status === 200, '明文上报返回 200');
ok(db.tables.batches.length === 2, '明文上报也入库');

console.log('');
console.log('== 4. 坏载荷被拒 ==');
const res4 = await worker.fetch(new Request('https://example.workers.dev/v1/ingest', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ schema: 99, batch_id: 'x' }),
}), env, ctx);
ok(res4.status === 400, 'schema 不匹配返回 400（实际 ' + res4.status + '）');

const res5 = await worker.fetch(new Request('https://example.workers.dev/v1/ingest', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ schema: 1 }),
}), env, ctx);
ok(res5.status === 400, '缺 batch_id 返回 400（实际 ' + res5.status + '）');

console.log('');
console.log('== 5. 隐私红线：载荷里没有身份信息字段 ==');
const forbidden = ['username', 'uuid', 'player_name', 'email', 'ip', 'chat', 'x', 'y', 'z', 'mods'];
const keys = Object.keys(payload.profile).map((k) => k.toLowerCase());
const hit = forbidden.filter((k) => keys.includes(k));
ok(hit.length === 0, 'profile 无身份类字段（命中: ' + (hit.join(',') || '无') + '）');

console.log('');
console.log('== 6. health ==');
const res6 = await worker.fetch(new Request('https://example.workers.dev/v1/health'), env, ctx);
const hb = await res6.json();
ok(res6.status === 200 && hb.ok === true, 'health 返回 ok');

console.log('');
if (failures === 0) {
  console.log('全部通过');
} else {
  console.log(failures + ' 项失败');
  process.exit(1);
}
