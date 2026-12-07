// ============================================================
// M1B-PerfScope 遥测仪表盘 — 数据模块
// ============================================================

const API_BASE = '/dashboard/api';

function fmtNum(num, decimals = 2) {
  if (num === null || num === undefined || Number.isNaN(num)) return '—';
  return num.toFixed(decimals);
}

function fmtTime(ts) {
  if (!ts) return '—';
  const d = new Date(parseInt(ts, 10));
  if (isNaN(d.getTime())) return '—';
  const pad = n => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

async function fetchOverview() {
  const res = await fetch(`${API_BASE}/v1/overview`);
  if (!res.ok) throw new Error('获取概览失败: ' + res.status);
  return res.json();
}

async function fetchVersionComparison() {
  const res = await fetch(`${API_BASE}/v1/stats?group=mc_version&metric=fps`);
  if (!res.ok) throw new Error('获取版本对比失败: ' + res.status);
  return res.json();
}

async function fetchHardwareStats() {
  const res = await fetch(`${API_BASE}/v1/stats?group=gpu_vendor&metric=fps`);
  if (!res.ok) throw new Error('获取硬件数据失败: ' + res.status);
  return res.json();
}

async function fetchTrends() {
  const res = await fetch(`${API_BASE}/v1/series?metric=fps&bucket=hour&since=24h`);
  if (!res.ok) throw new Error('获取趋势数据失败: ' + res.status);
  return res.json();
}

async function fetchRecentBatches() {
  const res = await fetch(`${API_BASE}/v1/recent`);
  if (!res.ok) throw new Error('获取批次数据失败: ' + res.status);
  return res.json();
}

function extractVersionFPS(data) {
  if (!data || !Array.isArray(data.groups)) return { labels: [], fabric: [], neoforge: [] };
  const labels = data.groups.map(g => g.key);
  const fabric = data.groups.map(g => g.avg);
  const neoforge = data.groups.map(g => g.p95);
  return { labels, fabric, neoforge };
}

function extractTrends(data) {
  if (!data || !Array.isArray(data.series)) return { labels: [], series: [] };
  const labels = data.series.map(s => s.time);
  const series = [{ name: 'FPS', values: data.series.map(s => s.value) }];
  return { labels, series };
}

function extractGPUDistribution(data) {
  if (!data || !Array.isArray(data.groups)) return { labels: [], counts: [] };
  const labels = data.groups.map(g => g.key);
  const counts = data.groups.map(g => g.batches);
  return { labels, counts };
}

function generateMetricCards(data) {
  if (!data) return '';
  const cards = [
    { label: '总批次', value: data.total_batches },
    { label: '总样本', value: data.distinct_metrics },
    { label: '平均 FPS', value: data.avg_fps },
    { label: '平均 Tick', value: data.avg_tick_ms },
  ];
  return cards.map(card => `
    <div class="card">
      <h3>${card.label}</h3>
      <p>${fmtNum(card.value, 1)}</p>
    </div>`).join('');
}

function generateBatchRows(batches) {
  if (!Array.isArray(batches)) return [];
  return batches.map(b => `
    <tr>
      <td>${b.batch_id}</td>
      <td>${fmtTime(b.timestamp)}</td>
      <td>${b.mc_version}</td>
      <td>${b.loader}</td>
      <td>${fmtNum(b.fps_avg, 1)}</td>
      <td>${fmtNum(b.tick_ms_avg, 1)}</td>
      <td>${b.gpu_vendor}</td>
      <td>${b.cpu_model}</td>
    </tr>`).join('');
}

// ============================================================
// UI 更新函数（由 ui.js 调用）
// ============================================================

window.M1B = {
  fmtNum, fmtTime,
  fetchOverview, fetchVersionComparison, fetchHardwareStats,
  fetchTrends, fetchRecentBatches,
  extractVersionFPS, extractTrends, extractGPUDistribution,
  generateMetricCards, generateBatchRows,
};