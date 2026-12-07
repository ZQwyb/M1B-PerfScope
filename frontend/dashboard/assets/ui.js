// ============================================================
// M1B-PerfScope 遥测仪表盘 — UI 控制
// ============================================================

const PALETTE = ['#7dd3fc', '#4ade80', '#fbbf24', '#f87171', '#c084fc', '#f472b6', '#38bdf8'];
const API = '/dashboard/api';

function el(id) { return document.getElementById(id); }

function setStatus(ok, msg) {
  const s = el('online') && el('online').querySelector('span');
  if (!s) return;
  s.textContent = msg;
  s.className = ok ? 'online' : 'offline';
}

function baseOptions(beginAtZero) {
  return {
    responsive: true,
    maintainAspectRatio: false,
    plugins: {
      legend: { labels: { color: '#a0a0a8', boxWidth: 12, font: { size: 11 } } },
      tooltip: {
        backgroundColor: '#1c1c24', borderColor: '#2a2a33', borderWidth: 1,
        titleColor: '#e8e8ea', bodyColor: '#e8e8ea',
      },
    },
    scales: {
      x: { ticks: { color: '#8a8a98', font: { size: 10 }, maxRotation: 40 }, grid: { color: 'rgba(255,255,255,0.04)' } },
      y: { ticks: { color: '#8a8a98', font: { size: 10 } }, grid: { color: 'rgba(255,255,255,0.04)' }, beginAtZero: beginAtZero !== false },
    },
  };
}

function draw(canvasId, type, labels, datasets, beginAtZero) {
  const c = el(canvasId);
  if (!c) return null;
  if (!labels || !labels.length) {
    const ctx = c.getContext('2d');
    ctx.clearRect(0, 0, c.width, c.height);
    ctx.fillStyle = '#6b6b78';
    ctx.font = '13px sans-serif';
    ctx.textAlign = 'center';
    ctx.fillText('暂无数据', c.width / 2, c.height / 2);
    return null;
  }
  return new Chart(c.getContext('2d'), {
    type: type,
    data: { labels: labels, datasets: datasets },
    options: baseOptions(beginAtZero),
  });
}

function lineSet(name, color, data, fill) {
  return {
    label: name, data: data, borderColor: color,
    backgroundColor: fill ? color + '1f' : color,
    fill: !!fill, tension: 0.3, pointRadius: 2, borderWidth: 2,
  };
}

async function getJSON(path) {
  const res = await fetch(API + path);
  if (!res.ok) throw new Error(path + ' -> ' + res.status);
  return res.json();
}

document.addEventListener('DOMContentLoaded', async () => {
  async function loadAll() {
    const seriesMetrics = [
      'fps', 'tick_ms', 'frame_ms', 'chunk_pending', 'entities_loaded',
      'chunks_loaded', 'cpu_freq_mhz', 'cpu_temp_c', 'gpu_freq_mhz',
      'gpu_temp_c', 'gpu_util', 'cpu_load', 'mem_used_pct', 'battery_pct',
    ];
    const seriesP = seriesMetrics.map(m =>
      getJSON('/v1/series?metric=' + m + '&bucket=hour&since=24h').then(r => [m, r.series || []])
    );
    const [overview, recent, versions, tickVersions, gpuStats, seriesMap] = await Promise.all([
      getJSON('/v1/overview'),
      getJSON('/v1/recent'),
      getJSON('/v1/stats?group=mc_version&metric=fps'),
      getJSON('/v1/stats?group=mc_version&metric=tick_ms'),
      getJSON('/v1/stats?group=gpu_vendor&metric=fps'),
      Promise.all(seriesP),
    ]);
    const series = {};
    for (const [k, v] of seriesMap) series[k] = v;
    return { overview, recent, versions, tickVersions, gpuStats, series };
  }

  function renderOverview(d) {
    el('total-batches-count').textContent = d.overview.total_batches;
    el('total-metrics-count').textContent = d.overview.distinct_metrics;
    el('total-versions-count').textContent = d.overview.distinct_versions;

    const avgOf = arr => {
      const v = arr.map(x => x.value).filter(x => x != null);
      return v.length ? (v.reduce((a, b) => a + b, 0) / v.length) : null;
    };
    const fps = avgOf(d.series.fps);
    const tick = avgOf(d.series.tick_ms);
    el('avg-fps-count').textContent = fps != null ? fps.toFixed(1) : '—';
    el('avg-tick-count').textContent = tick != null ? tick.toFixed(1) : '—';

    el('last-update').textContent = '最后更新：' + new Date().toLocaleTimeString('zh-CN', { hour12: false });
    el('total-batches').textContent = '批次：' + d.overview.total_batches;
  }

  function renderRecent(d) {
    const tb = el('recent-batches');
    if (!tb) return;
    const rows = d.recent.batches || [];
    if (rows.length) {
      tb.innerHTML = rows.map(b => `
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
    } else {
      tb.innerHTML = '<tr><td colspan="8" class="empty">暂无批次数据 — 打开 mod 的 uploadEnabled 后这里就会有内容</td></tr>';
    }
  }

  function renderCharts(d) {
    const S = d.series;
    const labelsOf = key => (S[key] || []).map(x => x.time);
    const valuesOf = key => (S[key] || []).map(x => x.value);

    // 概览：FPS 趋势
    draw('fps-trend', 'line', labelsOf('fps'), [lineSet('FPS', PALETTE[0], valuesOf('fps'), true)]);

    // 版本对比
    const groups = d.versions.groups || [];
    const vLabels = groups.map(g => g.key);
    draw('version-fps', 'bar', vLabels, [
      { label: '平均 FPS', data: groups.map(g => g.avg), backgroundColor: PALETTE[0] },
      { label: 'p95 FPS', data: groups.map(g => g.p95), backgroundColor: 'rgba(125,211,252,0.35)' },
    ]);
    const tickGroups = d.tickVersions.groups || [];
    draw('version-tick', 'bar', tickGroups.map(g => g.key), [
      { label: '平均 Tick ms', data: tickGroups.map(g => g.avg), backgroundColor: PALETTE[2] },
    ]);

    // 硬件分析
    const gpuGroups = d.gpuStats.groups || [];
    draw('gpu-vendor', 'bar', gpuGroups.map(g => g.key), [
      { label: '批次数', data: gpuGroups.map(g => g.batches), backgroundColor: PALETTE[1] },
    ]);
    draw('cpu-temp', 'line', labelsOf('cpu_temp_c'), [lineSet('CPU 温度 °C', PALETTE[3], valuesOf('cpu_temp_c'), true)]);

    // 游戏内指标
    draw('chunk-pending', 'line', labelsOf('chunk_pending'), [lineSet('待加载区块', PALETTE[4], valuesOf('chunk_pending'), true)]);
    draw('entities-loaded', 'line', labelsOf('entities_loaded'), [lineSet('已加载实体', PALETTE[5], valuesOf('entities_loaded'), true)]);
    draw('shaders-on', 'line', labelsOf('frame_ms'), [lineSet('帧时间 ms', PALETTE[6], valuesOf('frame_ms'), true)]);

    // 系统资源趋势
    draw('cpu-freq', 'line', labelsOf('cpu_freq_mhz'), [lineSet('CPU 频率 MHz', PALETTE[0], valuesOf('cpu_freq_mhz'), true)]);
    draw('cpu-temp-sys', 'line', labelsOf('gpu_temp_c'), [lineSet('GPU 温度 °C', PALETTE[3], valuesOf('gpu_temp_c'), true)]);
    draw('gpu-freq', 'line', labelsOf('gpu_freq_mhz'), [lineSet('GPU 频率 MHz', PALETTE[1], valuesOf('gpu_freq_mhz'), true)]);
    draw('battery', 'line', labelsOf('battery_pct'), [lineSet('电量 %', PALETTE[2], valuesOf('battery_pct'), true)]);
  }

  async function refresh() {
    try {
      const d = await loadAll();
      renderOverview(d);
      renderRecent(d);
      renderCharts(d);
      setStatus(true, '在线');
    } catch (e) {
      console.error('刷新失败', e);
      setStatus(false, '离线');
    }
  }

  await refresh();
  setInterval(refresh, 60000);
});