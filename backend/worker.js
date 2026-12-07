/**
 * M1B-PerfScope 遥测收集端（Cloudflare Worker + D1）。
 *
 * 端点：
 *   POST /v1/ingest   接收 mod 上报的批次（gzip 压缩的 JSON）
 *   GET  /v1/stats    聚合查询（按 MC 版本 / 加载器 / 指标等维度过滤）
 *   GET  /v1/overview 全局概览（批次数、维度数、最近上报时间）
 *   GET  /v1/recent   最近批次列表（带核心指标）
 *   GET  /v1/series   时间序列（按指标分桶，用于折线图）
 *   GET  /v1/health   健康检查
 *
 * 隐私：只接收硬件画像与性能指标。
 * 不接收也不应接收：MC 用户名 / UUID / IP / 聊天内容 / 模组列表 / 原始坐标。
 */

const MAX_BODY = 2 * 1024 * 1024;
const SCHEMA_VERSION = 1;
const MAX_RECENT = 50;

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
      if (url.pathname === '/v1/overview' && request.method === 'GET') {
        return await handleOverview(env);
      }
      if (url.pathname === '/v1/recent' && request.method === 'GET') {
        return await handleRecent(env);
      }
      if (url.pathname === '/v1/series' && request.method === 'GET') {
        return await handleSeries(url, env);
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
  if (!db) return;
  const now = Date.now();
  const from = Number(win.from) || now;
  const to = Number(win.to) || now;
  const dup = await db.prepare('SELECT 1 AS x FROM batches WHERE batch_id = ?').bind(batchId).first();
  if (dup) return;

  await db.prepare(
    'INSERT INTO batches (batch_id, received_at, window_from, window_to, mc_version, loader, os, gpu_vendor, cpu_model, profile_json) ' +
    'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
  ).bind(batchId, now, from, to,
    str(profile.mc_version), str(profile.loader), str(profile.os),
    str(profile.gpu_vendor), str(profile.cpu_model), JSON.stringify(profile)).run();

  const metricNames = Object.keys(metrics);
  if (metricNames.length) {
    const stmt = db.prepare(
      'INSERT OR REPLACE INTO metric_samples (batch_id, metric, n, p50, p95, p99, min, max, avg) ' +
      'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)'
    );
    const rows = metricNames.map((name) => {
      const m = metrics[name] || {};
      return stmt.bind(batchId, String(name).slice(0, 64),
        num(m.n), num(m.p50), num(m.p95), num(m.p99), num(m.min), num(m.max), num(m.avg));
    });
    await db.batch(rows);
  }

  if (events.length) {
    const stmt = db.prepare(
      'INSERT INTO events (batch_id, ts, type, value, ctx_json) VALUES (?, ?, ?, ?, ?)'
    );
    const rows = events.slice(0, 200).map((e) => stmt.bind(batchId,
      Number(e && e.t) || now, String((e && e.type) || '').slice(0, 64), num(e && e.v),
      JSON.stringify((e && e.ctx) || {})));
    await db.batch(rows);
  }
}

function str(v) {
  if (v === undefined || v === null) return null;
  return String(v).slice(0, 160);
}

function num(v) {
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

async function handleOverview(env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);
  const b = await db.prepare(
    'SELECT COUNT(*) AS total_batches, MAX(received_at) AS last_received, ' +
    'MIN(received_at) AS first_received, ' +
    "COUNT(DISTINCT mc_version || '|' || loader) AS distinct_versions FROM batches"
  ).first();
  const m = await db.prepare(
    'SELECT COUNT(DISTINCT metric) AS distinct_metrics FROM metric_samples'
  ).first();
  return json({
    total_batches: Number((b && b.total_batches) || 0),
    distinct_versions: Number((b && b.distinct_versions) || 0),
    distinct_metrics: Number((m && m.distinct_metrics) || 0),
    last_received: (b && b.last_received) || null,
    first_received: (b && b.first_received) || null,
  });
}

async function handleRecent(env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);
  const rows = await db.prepare(
    'SELECT b.batch_id, b.window_to, b.received_at, b.mc_version, b.loader, b.gpu_vendor, b.cpu_model, ' +
    'MAX(CASE WHEN s.metric = ? THEN s.avg END) AS fps_avg, ' +
    'MAX(CASE WHEN s.metric = ? THEN s.avg END) AS tick_ms_avg, ' +
    'MAX(CASE WHEN s.metric = ? THEN s.avg END) AS frame_ms_avg ' +
    'FROM batches b LEFT JOIN metric_samples s ON s.batch_id = b.batch_id ' +
    'GROUP BY b.batch_id ORDER BY b.window_to DESC LIMIT ?'
  ).bind('fps', 'tick_ms', 'frame_ms', MAX_RECENT).all();
  return json({
    batches: (rows.results || []).map(r => ({
      batch_id: r.batch_id,
      timestamp: r.window_to || r.received_at,
      mc_version: r.mc_version || '-',
      loader: r.loader || '-',
      fps_avg: r.fps_avg,
      tick_ms_avg: r.tick_ms_avg,
      frame_ms_avg: r.frame_ms_avg,
      gpu_vendor: r.gpu_vendor || '-',
      cpu_model: r.cpu_model || '-',
    })),
  });
}

async function handleSeries(url, env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);
  const metric = url.searchParams.get('metric') || 'fps_avg';
  const bucket = url.searchParams.get('bucket') || 'hour';
  const since = parseSince(url.searchParams.get('since') || '24h');
  if (!since) return json({ error: 'bad_since' }, 400);

  let bucketExpr;
  if (bucket === 'day') {
    bucketExpr = "strftime('%Y-%m-%d', b.window_to / 1000, 'unixepoch')";
  } else if (bucket === 'hour') {
    bucketExpr = "strftime('%Y-%m-%d %H:00', b.window_to / 1000, 'unixepoch')";
  } else {
    bucketExpr = "strftime('%Y-%m-%d %H:%M', b.window_to / 1000, 'unixepoch')";
  }

  const sql = [
    'SELECT ' + bucketExpr + ' AS bucket, AVG(s.avg) AS avg_val, COUNT(*) AS cnt',
    'FROM metric_samples s JOIN batches b ON b.batch_id = s.batch_id',
    'WHERE b.window_to >= ? AND s.metric = ?',
    'GROUP BY bucket ORDER BY bucket ASC',
  ].join(' ');

  const rows = await db.prepare(sql).bind(since, metric).all();
  return json({
    metric, bucket, since,
    series: (rows.results || []).map(r => ({
      time: r.bucket || 'unknown',
      value: r.avg_val != null ? Number(r.avg_val) : null,
      cnt: Number(r.cnt || 0),
    })),
  });
}

async function handleStats(url, env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);

  const metric = url.searchParams.get('metric') || '';
  const group = (url.searchParams.get('group') || '').trim();
  const since = parseSince(url.searchParams.get('since'));

  const filters = [], params = [];
  for (const col of ['mc_version', 'loader', 'os', 'gpu_vendor', 'cpu_model']) {
    const v = url.searchParams.get(col);
    if (v) { filters.push('b.' + col + ' = ?'); params.push(v); }
  }
  if (since) { filters.push('b.received_at >= ?'); params.push(since); }

  const mfilters = [], mparams = [];
  if (metric) { mfilters.push('s.metric = ?'); mparams.push(metric); }

  const groupExpr = group && /^[a-z_]+$/.test(group) ? ('b.' + group) : 'b.mc_version';
  const cond = [];
  if (filters.length) cond.push(filters.join(' AND '));
  if (mfilters.length) cond.push(mfilters.join(' AND '));
  const where = cond.length ? ('WHERE ' + cond.join(' AND ')) : '';

  const sql = [
    'SELECT ' + groupExpr + ' AS g, COUNT(*) AS cnt,',
    'AVG(s.avg) AS avg_all, MIN(s.min) AS min_all, MAX(s.max) AS max_all,',
    'AVG(s.p50) AS p50_all, AVG(s.p95) AS p95_all, AVG(s.p99) AS p99_all',
    'FROM metric_samples s JOIN batches b ON b.batch_id = s.batch_id',
    where, 'GROUP BY g ORDER BY cnt DESC LIMIT 200',
  ].join(' ');

  const all = params.concat(mparams);
  const rows = await db.prepare(sql).bind(...all).all();
  const out = [];
  for (const r of rows.results || []) {
    out.push({
      key: r.g === null ? 'unknown' : r.g,
      batches: r.cnt,
      p50: round(r.p50_all), p95: round(r.p95_all), p99: round(r.p99_all),
      avg: round(r.avg_all), min: round(r.min_all), max: round(r.max_all),
    });
  }
  return json({ metric: metric || null, group: group || 'mc_version', since: since || null, groups: out });
}

function round(v) {
  if (v === null || v === undefined) return null;
  return Math.round(Number(v) * 1000) / 1000;
}

function parseSince(s) {
  if (!s) return null;
  const m = /^(\d+)([smhdw])$/.exec(String(s).trim());
  if (!m) {
    const n = Number(s);
    return Number.isFinite(n) ? n : null;
  }
  const unit = { s: 1000, m: 60000, h: 3600000, d: 86400000, w: 604800000 }[m[2]];
  return Date.now() - Number(m[1]) * unit;
}
