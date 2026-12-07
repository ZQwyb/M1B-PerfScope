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
      if (url.pathname === '/v1/claim' && request.method === 'POST') {
        return await handleClaim(request, env);
      }
      if (url.pathname === '/v1/devices' && request.method === 'GET') {
        return await handleDevices(url, env);
      }
      if (url.pathname.startsWith('/v1/device/') && request.method === 'GET') {
        return await handleDevice(url, env);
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
    'INSERT INTO batches (batch_id, received_at, window_from, window_to, mc_version, loader, os, gpu_vendor, cpu_model, profile_json, device_id, claim_code) ' +
    'VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)'
  ).bind(batchId, now, from, to,
    str(profile.mc_version), str(profile.loader), str(profile.os),
    str(profile.gpu_vendor), str(profile.cpu_model), JSON.stringify(profile),
    str(profile.device_id), str(profile.claim_code)).run();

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


/**
 * 玩家认领设备（B 方案：玩家自报名）。
 *
 * 玩家在客户端面板里看到自己的 claim_code（本地随机串，只在认领时提交一次），
 * 到网站输入 claim_code + 昵称，服务端把 claim_code 绑定到该设备的 device_id。
 *
 * 认领只存玩家自己填的昵称，不涉及任何 MC 账号信息。
 * 没认领的设备照样上报、照样统计，只是没有名字。
 */
async function handleClaim(request, env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);

  let payload;
  try {
    payload = await readJson(request);
  } catch (e) {
    return json({ error: 'bad_json' }, 400);
  }
  if (!payload || typeof payload !== 'object') {
    return json({ error: 'bad_json' }, 400);
  }

  const code = String(payload.claim_code || '').trim();
  const alias = String(payload.alias || '').trim().slice(0, 48);
  if (!code) return json({ error: 'missing_claim_code' }, 400);
  if (!alias) return json({ error: 'missing_alias' }, 400);

  // 认领码优先（客户端生成的短码），兼容直接拿 device_id 认领的老数据
  const hit = await db.prepare(
    'SELECT device_id FROM batches WHERE claim_code = ? OR device_id = ? LIMIT 1'
  ).bind(code, code).first();
  if (!hit || !hit.device_id) {
    return json({ error: 'unknown_claim_code' }, 404);
  }

  const now = Date.now();
  await db.prepare(
    'INSERT INTO device_claims (device_id, alias, claimed_at, updated_at) VALUES (?, ?, ?, ?) ' +
    'ON CONFLICT(device_id) DO UPDATE SET alias = excluded.alias, updated_at = excluded.updated_at'
  ).bind(hit.device_id, alias, now, now).run();

  return json({ ok: true, alias, device_short: shortId(hit.device_id) });
}

/**
 * 设备（玩家）档案列表。
 * 没认领的设备也列出来，alias 为 null —— 想匿名也行。
 */
async function handleDevices(url, env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);

  const only = url.searchParams.get('claimed');
  const since = parseSince(url.searchParams.get('since'));

  const rows = await db.prepare(
    'SELECT b.device_id, c.alias, c.claimed_at, c.updated_at, ' +
    'COUNT(*) AS batches, MAX(b.received_at) AS last_seen, ' +
    'MAX(b.window_to) AS last_window, ' +
    'MAX(b.mc_version) AS mc_version, MAX(b.loader) AS loader, ' +
    'MAX(b.gpu_vendor) AS gpu_vendor, MAX(b.cpu_model) AS cpu_model, ' +
    'MAX(b.os) AS os ' +
    'FROM batches b LEFT JOIN device_claims c ON c.device_id = b.device_id ' +
    (since ? 'WHERE b.received_at >= ? ' : '') +
    'GROUP BY b.device_id ORDER BY last_seen DESC LIMIT 200'
  ).bind(...(since ? [since] : [])).all();

  let list = (rows.results || []).map(r => ({
    device_short: shortId(r.device_id),
    alias: r.alias || null,
    claimed_at: r.claimed_at || null,
    batches: Number(r.batches || 0),
    last_seen: r.last_seen || null,
    mc_version: r.mc_version || '-',
    loader: r.loader || '-',
    gpu_vendor: r.gpu_vendor || '-',
    cpu_model: r.cpu_model || '-',
    os: r.os || '-',
  }));

  if (only === 'claimed') {
    list = list.filter(x => x.alias);
  } else if (only === 'anonymous') {
    list = list.filter(x => !x.alias);
  }

  return json({
    total: list.length,
    claimed: list.filter(x => x.alias).length,
    devices: list,
  });
}

/**
 * 单设备详情：硬件画像 + 各指标概览 + 最近批次。
 */
async function handleDevice(url, env) {
  const db = env.DB;
  if (!db) return json({ error: 'no_db' }, 500);

  const code = url.pathname.slice('/v1/device/'.length);
  const since = parseSince(url.searchParams.get('since') || '30d');

  // 支持完整 device_id，也支持页面上展示的 8 位短前缀（前缀必须唯一才给查）
  const resolved = await db.prepare(
    'SELECT device_id FROM batches WHERE device_id = ? OR device_id LIKE ? OR claim_code = ? '
  ).bind(code, code + '%', code).all();
  const ids = [];
  for (const r of resolved.results || []) {
    if (r.device_id && ids.indexOf(r.device_id) < 0) ids.push(r.device_id);
  }
  if (ids.length !== 1) {
    return json({ error: ids.length ? 'ambiguous_device' : 'unknown_device' }, 404);
  }
  const fullId = ids[0];

  const claim = await db.prepare(
    'SELECT alias, claimed_at, updated_at FROM device_claims WHERE device_id = ?'
  ).bind(fullId).first();

  const agg = await db.prepare(
    'SELECT COUNT(DISTINCT b.batch_id) AS batches, MIN(b.window_to) AS first_window, ' +
    'MAX(b.window_to) AS last_window, ' +
    'MAX(b.mc_version) AS mc_version, MAX(b.loader) AS loader, ' +
    'MAX(b.gpu_vendor) AS gpu_vendor, MAX(b.cpu_model) AS cpu_model, ' +
    'MAX(b.os) AS os ' +
    'FROM batches b WHERE b.device_id = ? AND b.window_to >= ?'
  ).bind(fullId, since).first();

  if (!agg || !agg.batches) {
    return json({ error: 'unknown_device' }, 404);
  }

  const metrics = await db.prepare(
    'SELECT s.metric, COUNT(*) AS n, AVG(s.avg) AS avg_v, AVG(s.p50) AS p50_v, ' +
    'AVG(s.p95) AS p95_v, AVG(s.p99) AS p99_v, MIN(s.min) AS min_v, MAX(s.max) AS max_v ' +
    'FROM metric_samples s JOIN batches b ON b.batch_id = s.batch_id ' +
    'WHERE b.device_id = ? AND b.window_to >= ? GROUP BY s.metric ORDER BY s.metric'
  ).bind(fullId, since).all();

  const recent = await db.prepare(
    'SELECT batch_id, window_to, received_at, mc_version, loader FROM batches ' +
    'WHERE device_id = ? ORDER BY window_to DESC LIMIT 30'
  ).bind(fullId).all();

  return json({
    device_short: shortId(fullId),
    alias: (claim && claim.alias) || null,
    claimed_at: (claim && claim.claimed_at) || null,
    summary: {
      batches: Number(agg.batches || 0),
      first_window: agg.first_window || null,
      last_window: agg.last_window || null,
      mc_version: agg.mc_version || '-',
      loader: agg.loader || '-',
      gpu_vendor: agg.gpu_vendor || '-',
      cpu_model: agg.cpu_model || '-',
      os: agg.os || '-',
    },
    metrics: (metrics.results || []).map(m => ({
      metric: m.metric,
      n: Number(m.n || 0),
      avg: round(m.avg_v),
      p50: round(m.p50_v),
      p95: round(m.p95_v),
      p99: round(m.p99_v),
      min: round(m.min_v),
      max: round(m.max_v),
    })),
    recent: (recent.results || []).map(r => ({
      batch_id: r.batch_id,
      timestamp: r.window_to || r.received_at,
      mc_version: r.mc_version || '-',
      loader: r.loader || '-',
    })),
  });
}

/** 设备标识只展示前 8 位，避免截图分享泄露完整 ID。 */
function shortId(v) {
  return v ? String(v).slice(0, 8) : null;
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
