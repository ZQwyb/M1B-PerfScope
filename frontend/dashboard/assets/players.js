// ============================================================
// 玩家档案：认领设备 + 设备列表 + 单设备详情
//
// 隐私边界：认领只存玩家自己填的昵称；device_id 是客户端本地
// 随机串，与 MC 账号零关联。页面上只展示 8 位短前缀。
// ============================================================

(function () {
  'use strict';

  const PAPI = '/dashboard/api';
  let currentFilter = 'all';
  let devicesCache = [];

  function el(id) { return document.getElementById(id); }

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  async function getJSON(path) {
    const res = await fetch(PAPI + path);
    if (!res.ok) throw new Error(path + ' -> ' + res.status);
    return res.json();
  }

  // ---------- 设备列表 ----------
  function renderList() {
    const box = el('device-list');
    if (!box) return;
    let list = devicesCache;
    if (currentFilter === 'claimed') list = list.filter(d => d.alias);
    else if (currentFilter === 'anonymous') list = list.filter(d => !d.alias);

    if (!list.length) {
      box.innerHTML = '<p class="empty">没有设备 —— 玩家打开上传后这里就会出现档案</p>';
      return;
    }

    box.innerHTML = list.map(d => {
      const name = d.alias ? esc(d.alias) : '<span class="anon">未认领</span>';
      const seen = d.last_seen ? new Date(d.last_seen).toLocaleString('zh-CN', { hour12: false }) : '—';
      return '<div class="device" data-short="' + esc(d.device_short) + '">' +
        '<div class="device-top"><span class="device-name">' + name + '</span>' +
        '<span class="device-id">' + esc(d.device_short) + '</span></div>' +
        '<div class="device-meta">' + esc(d.mc_version) + ' · ' + esc(d.loader) +
        ' · ' + esc(d.gpu_vendor) + ' · ' + d.batches + ' 批</div>' +
        '<div class="device-seen">最近上报：' + seen + '</div>' +
      '</div>';
    }).join('');

    const items = box.querySelectorAll('.device');
    for (let i = 0; i < items.length; i++) {
      items[i].addEventListener('click', function () {
        openDetail(this.getAttribute('data-short'));
      });
    }
  }

  async function loadDevices() {
    const box = el('device-list');
    if (!box) return;
    try {
      const d = await getJSON('/v1/devices?since=30d');
      devicesCache = d.devices || [];
      renderList();
    } catch (e) {
      box.innerHTML = '<p class="empty">加载失败：' + esc(e.message) + '</p>';
    }
  }

  // ---------- 单设备详情 ----------
  const METRIC_LABELS = {
    fps: 'FPS', frame_ms: '帧时间 ms', tick_ms: 'Tick ms',
    chunk_pending: '待加载区块', chunks_loaded: '已加载区块', entities_loaded: '已加载实体',
    cpu_load: 'CPU 负载', cpu_freq_mhz: 'CPU 频率 MHz', cpu_temp_c: 'CPU 温度 °C',
    gpu_util: 'GPU 占用', gpu_freq_mhz: 'GPU 频率 MHz', gpu_temp_c: 'GPU 温度 °C',
    mem_used_pct: '内存占用 %', jvm_heap_used_mb: 'JVM 堆 MB', proc_rss_mb: '进程 RSS MB',
    load_avg_1m: '系统负载', battery_pct: '电量 %', battery_temp_c: '电池温度 °C',
  };

  async function openDetail(short) {
    const box = el('device-detail');
    if (!box) return;
    box.classList.remove('hidden');
    box.innerHTML = '<p class="loading">加载设备 ' + esc(short) + ' …</p>';
    try {
      const d = await getJSON('/v1/device/' + encodeURIComponent(short) + '?since=30d');
      const s = d.summary || {};
      const head = '<div class="detail-head">' +
        '<h3>' + (d.alias ? esc(d.alias) : '未认领设备 ' + esc(d.device_short)) + '</h3>' +
        '<button class="close" type="button">关闭</button></div>' +
        '<div class="detail-meta">' +
          '<span>MC ' + esc(s.mc_version) + '</span><span>' + esc(s.loader) + '</span>' +
          '<span>' + esc(s.gpu_vendor) + '</span><span>' + esc(s.cpu_model) + '</span>' +
          '<span>' + esc(s.os) + '</span><span>' + (s.batches || 0) + ' 批</span>' +
        '</div>';

      const rows = (d.metrics || []).map(m => {
        const label = METRIC_LABELS[m.metric] || m.metric;
        return '<tr><td>' + esc(label) + '</td>' +
          '<td>' + fmtNum(m.avg, 2) + '</td><td>' + fmtNum(m.p50, 2) + '</td>' +
          '<td>' + fmtNum(m.p95, 2) + '</td><td>' + fmtNum(m.p99, 2) + '</td>' +
          '<td>' + fmtNum(m.min, 2) + '</td><td>' + fmtNum(m.max, 2) + '</td></tr>';
      }).join('');

      const table = '<div class="table-wrap"><table><thead><tr>' +
        '<th>指标</th><th>平均</th><th>p50</th><th>p95</th><th>p99</th><th>最小</th><th>最大</th>' +
        '</tr></thead><tbody>' + rows + '</tbody></table></div>';

      box.innerHTML = head + table;
      const btn = box.querySelector('.close');
      if (btn) btn.addEventListener('click', function () { box.classList.add('hidden'); });
    } catch (e) {
      box.innerHTML = '<p class="empty">加载失败：' + esc(e.message) + '</p>';
    }
  }

  // ---------- 认领 ----------
  async function doClaim() {
    const msg = el('claim-msg');
    const code = (el('claim-code').value || '').trim();
    const alias = (el('claim-alias').value || '').trim();
    if (!code || !alias) {
      if (msg) { msg.textContent = '认领码和名字都要填'; msg.className = 'msg err'; }
      return;
    }
    if (msg) { msg.textContent = '提交中…'; msg.className = 'msg'; }
    try {
      const res = await fetch(PAPI + '/v1/claim', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ claim_code: code, alias: alias }),
      });
      const d = await res.json();
      if (!res.ok || !d.ok) {
        if (msg) { msg.textContent = '失败：' + (d.error || res.status); msg.className = 'msg err'; }
        return;
      }
      if (msg) { msg.textContent = '已认领：' + d.alias + '（设备 ' + d.device_short + '）'; msg.className = 'msg ok'; }
      el('claim-code').value = '';
      el('claim-alias').value = '';
      loadDevices();
    } catch (e) {
      if (msg) { msg.textContent = '失败：' + e.message; msg.className = 'msg err'; }
    }
  }

  function bindChips() {
    const chips = document.querySelectorAll('.chip');
    for (let i = 0; i < chips.length; i++) {
      chips[i].addEventListener('click', function () {
        for (let j = 0; j < chips.length; j++) chips[j].classList.remove('on');
        this.classList.add('on');
        currentFilter = this.getAttribute('data-filter');
        renderList();
      });
    }
  }

  document.addEventListener('DOMContentLoaded', function () {
    bindChips();
    const btn = el('claim-btn');
    if (btn) btn.addEventListener('click', doClaim);
    loadDevices();
  });
})();
