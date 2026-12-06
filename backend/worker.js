/**
 * M1B-PerfScope 遥测收集端（Cloudflare Worker + D1）。
 *
 * 端点：
 *   POST /v1/ingest   接收 mod 上报的批次（gzip 压缩的 JSON）
 *   GET  /v1/stats    聚合查询（按 MC 版本 / 加载器 / 指标等维度过滤）
 *   GET  /v1/health   健康检查
 *
 * 载荷格式（与 core/src/main/java/.../Aggregator.java#build 完全对应）：
 *   {
 *     "schema": 1,
 *     "batch_id": "...",
 *     "profile": { ... 硬件与系统特征，不含任何个人身份信息 ... },
 *     "window": { "from": 1700000000000, "to": 1700000900000 },
 *     "metrics": { "<name>": { n, p50, p95, p99, min, max, avg } },
 *     "events": [ { t, type, v, ctx } ]
 *   }
 *
 * 隐私：本端点只接收硬件画像与性能指标。
 * 不接收也不应接收：MC 用户名 / UUID / IP / 聊天内容 / 模组列表 / 原始坐标。
 */

const MAX_BODY = 2 * 1024 * 1024;   // 2 MB 上限，超了直接拒
const SCHEMA_VERSION = 1;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (request.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }

    try {
      if (url.pathname === '/v1/ingest' && request.method === 'POST') {
        return await handleIngest(request, env, ctx);
      }
      if (url.pathname === '/v1/stats' && request.method === 'GET') {
        return await handleStats(url, env);
      }
      if (url.pathname === '/v1/health') {
        return json({ ok: true, service: 'm1b-perfscope', schema: SCHEMA_VERSION });
      }
      return json({ error: 'not_found' }, 404);
    } catch (e) {
      return json({ error: 'internal', message: String(e && e.message || e) }, 500);
    }
  },
};

function corsHeaders() {
  return {
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
    'Access-Control-Allow-Headers': 'Content-Type, Content-Encoding, X-Batch-Id',
    'Access-Control-Max-Age': '86400',
  };
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', ...corsHeaders() },
  });
}

/** gzip 解压：Worker 原生支持 DecompressionStream。 */
async function readJson(request) {
  const len = Number(request.headers.get('Content-Length') || '0');
  if (len > MAX_BODY) {
    throw Object.assign(new Error('body_too_large'), { status: 413 });
  }

  let body = await request.arrayBuffer();
  if (body.byteLength > MAX_BODY) {
    throw Object.assign(new Error('body_too_large'), { status: 413 });
  }

  const enc = (request.headers.get('Content-Encoding') || '').toLowerCase();
  if (enc === 'gzip') {
    const ds = new DecompressionStream('gzip');
    // 注意：body 是 ArrayBuffer，没有 .stream()；
    // 且 ArrayBuffer 不是合法的 BodyInit（只有 ArrayBufferView 才是），所以用 Blob 包一层。
    const stream = new Blob([body]).stream().pipeThrough(ds);
    body = await new Response(stream).arrayBuffer();
  } else if (enc && enc !== 'identity') {
    throw Object.assign(new Error('unsupported_encoding'), { status: 415 });
  }

  if (body.byteLength > MAX_BODY) {
    throw Object.assign(new Error('body_too_large'), { status: 413 });
  }
  return JSON.parse(new TextDecoder().decode(body));
}

async function handleIngest(request, env, ctx) {
  const payload = await readJson(request);

  if (!payload || typeof payload !== 'object') {
    return json({ error: 'bad_json' }, 400);
  }
  if (payload.schema !== SCHEMA_VERSION) {
    return json({ error: 'unsupported_schema', got: payload.schema }, 400);
  }
  const batchId = String(payload.batch_id || '').slice(0, 64);
  if (!batchId) {
    return json({ error: 'missing_batch_id' }, 400);
  }

  const profile = payload.profile && typeof payload.profile === 'object' ? payload.profile : {};
  const win = payload.window && typeof payload.window === 'object' ? payload.window : {};
  const metrics = payload.metrics && typeof payload.metrics === 'object' ? payload.metrics : {};
  const events = Array.isArray(payload.events) ? payload.events : [];

  // 可选共享密钥：设置 INGEST_TOKEN 后必须带 X-Token，防止被灌垃圾
  if (env.INGEST_TOKEN) {
    if (request.headers.get('X-Token') !== env.INGEST_TOKEN) {
      return json({ error: 'unauthorized' }, 401);
    }
  }

  ctx.waitUntil(persist(env, batchId, profile, win, metrics, events, request));
  return json({ ok: true, batch_id: batchId });
}

async function persist(env, batchId, profile, win, metrics, events, request) {
  const db = env.DB;
  if (!db) {
    return;
  }

  const now = Date.now();
  const from = Number(win.from) || now;
  const to = Number(win.to) || now;

  // 幂等：同一个 batch_id 重复上报直接忽略（mod 失败重发是常态）
  const dup = await db.prepare('SELECT 1 AS x FROM batches WHERE batch_id = ?').bind(batchId).first();
  if (dup) {
    return;
  }

  await db.prepare(
    'INSERT INTO batches (batch_id, received_at, window_from, window_to, mc_version, loader, os, gpu_vendor, cpu_model, profile_json) ' + 'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
  ).bind(
    batchId, now, from, to,
    str(profile.mc_version), str(profile.loader), str(profile.os),
    str(profile.gpu_vendor), str(profile.cpu_model),
    JSON.stringify(profile)
  ).run();

  const metricNames = Object.keys(metrics);
  if (metricNames.length) {
    const stmt = db.prepare(
      'INSERT OR REPLACE INTO metric_samples (batch_id, metric, n, p50, p95, p99, min, max, avg) ' + 'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)'
    );
    const rows = metricNames.map((name) => {
      const m = metrics[name] || {};
      return stmt.bind(
        batchId, String(name).slice(0, 64),
        num(m.n), num(m.p50), num(m.p95), num(m.p99),
        num(m.min), num(m.max), num(m.avg)
      );
    });
    await db.batch(rows);
  }

  if (events.length) {
    const stmt = db.prepare(
      'INSERT INTO events (batch_id, ts, type, value, ctx_json) VALUES (?, ?, ?, ?, ?)'
    );
    const rows = events.slice(0, 200).map((e) => stmt.bind(
      batchId, Number(e && e.t) || now,
      String((e && e.type) || '').slice(0, 64),
      num(e && e.v),
      JSON.stringify((e && e.ctx) || {})
    ));
    await db.batch(rows);
  }
}

function str(v) {
  if (v === undefined || v === null) {
    return null;
  }
  return String(v).slice(0, 160);
}

function num(v) {
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

/**
 * 聚合查询。
 *
 * 示例：
 *   GET /v1/stats?metric=frame_ms_p95&mc_version=1.21.1&loader=fabric&since=7d
 *   GET /v1/stats?group=mc_version&metric=fps_avg
 *
 * 返回：{ metric, groups: [{ key, batches, p50, p95, p99, avg, min, max }] }
 */
async function handleStats(url, env) {
  const db = env.DB;
  if (!db) {
    return json({ error: 'no_db' }, 500);
  }

  const metric = url.searchParams.get('metric') || '';
  const group = (url.searchParams.get('group') || '').trim();
  const since = parseSince(url.searchParams.get('since'));

  const filters = [];
  const params = [];
  for (const col of ['mc_version', 'loader', 'os', 'gpu_vendor', 'cpu_model']) {
    const v = url.searchParams.get(col);
    if (v) {
      filters.push('b.' + col + ' = ?');
      params.push(v);
    }
  }
  if (since) {
    filters.push('b.received_at >= ?');
    params.push(since);
  }
  const whereB = filters.length ? 'WHERE ' + filters.join(' AND ') : '';

  const mfilters = [];
  const mparams = [];
  if (metric) {
    mfilters.push('s.metric = ?');
    mparams.push(metric);
  }
  const whereM = mfilters.length ? ('WHERE ' + mfilters.join(' AND ')) : '';

  const groupExpr = group && /^[a-z_]+$/.test(group) ? ('b.' + group) : 'b.mc_version';

  const cond = [];
  if (whereB) {
    cond.push(whereB.replace('WHERE ', ''));
  }
  if (whereM) {
    cond.push(whereM.replace('WHERE ', ''));
  }
  const where = cond.length ? ('WHERE ' + cond.join(' AND ')) : '';

  const sql = [
    'SELECT ' + groupExpr + ' AS g, COUNT(*) AS cnt,',
    '       AVG(s.avg) AS avg_all, MIN(s.min) AS min_all, MAX(s.max) AS max_all,',
    '       AVG(s.p50) AS p50_all, AVG(s.p95) AS p95_all, AVG(s.p99) AS p99_all',
    'FROM metric_samples s JOIN batches b ON b.batch_id = s.batch_id',
    where,
    'GROUP BY g ORDER BY cnt DESC LIMIT 200'
  ].join(' ');

  const all = params.concat(mparams);
  const rows = await db.prepare(sql).bind(...all).all();

  const out = [];
  for (const r of rows.results || []) {
    out.push({
      key: r.g === null ? 'unknown' : r.g,
      batches: r.cnt,
      p50: round(r.p50_all),
      p95: round(r.p95_all),
      p99: round(r.p99_all),
      avg: round(r.avg_all),
      min: round(r.min_all),
      max: round(r.max_all),
    });
  }

  return json({
    metric: metric || null,
    group: group || 'mc_version',
    since: since || null,
    groups: out,
  });
}

function round(v) {
  if (v === null || v === undefined) {
    return null;
  }
  return Math.round(Number(v) * 1000) / 1000;
}

function parseSince(s) {
  if (!s) {
    return null;
  }
  const m = /^(\d+)([smhdw])$/.exec(String(s).trim());
  if (!m) {
    const n = Number(s);
    return Number.isFinite(n) ? n : null;
  }
  const unit = { s: 1000, m: 60000, h: 3600000, d: 86400000, w: 604800000 }[m[2]];
  return Date.now() - Number(m[1]) * unit;
}
