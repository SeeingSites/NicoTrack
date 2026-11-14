// NicoTrack — client-side nicotine tracker.
// All data in localStorage. Model and data helpers live in core.js (NicoCore).

(function () {
  'use strict';

  const C = window.NicoCore;
  const STORAGE_KEY = 'nicotrack_logs_v1';
  const SETTINGS_KEY = 'nicotrack_settings_v1';
  const DEFAULT_SETTINGS = {
    dailyGoal: null, trackStreak: true,
    weightKg: null, weightUnit: 'kg', halfLifeH: null, showCotinine: true
  };
  const LB_PER_KG = 2.20462;
  const CHART_PAST_H = 12;
  const CHART_FUTURE_H = 6;

  let logs = [];
  let settings = { ...DEFAULT_SETTINGS };
  let charts = {};
  let editingId = null;
  let quickType = 'cigarette';
  let toastTimer = null;

  const $ = id => document.getElementById(id);

  document.addEventListener('DOMContentLoaded', () => {
    loadData();
    fillSettingsForm();
    setupTabs();
    setupForm();
    setupQuickLog();
    setupActions();
    setDefaultTime();
    renderAll();
    // Levels change with time even when nothing is logged.
    setInterval(() => { if (!document.hidden) renderDashboard(); }, 60000);
    document.addEventListener('visibilitychange', () => { if (!document.hidden) renderDashboard(); });
    if ('serviceWorker' in navigator && location.protocol !== 'file:') {
      navigator.serviceWorker.register('sw.js').catch(() => {});
    }
  });

  // ---- Storage -----------------------------------------------------------

  function loadData() {
    try {
      const parsed = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]');
      logs = Array.isArray(parsed) ? parsed.filter(l => l && isFinite(Date.parse(l.timestamp))) : [];
    } catch (e) {
      logs = [];
    }
    try {
      const parsed = JSON.parse(localStorage.getItem(SETTINGS_KEY) || '{}');
      if (parsed && typeof parsed === 'object') settings = { ...DEFAULT_SETTINGS, ...parsed };
    } catch (e) { /* keep defaults */ }
  }

  function saveLogs() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(logs));
    } catch (e) {
      toast('Could not save — browser storage is full or blocked');
    }
  }

  function saveSettingsStorage() {
    try {
      localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
    } catch (e) {
      toast('Could not save settings');
    }
  }

  function profile() {
    return { weightKg: settings.weightKg, halfLifeH: settings.halfLifeH };
  }

  // ---- Small helpers -----------------------------------------------------

  function toast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.remove('show'), 2500);
  }

  function escapeHtml(s) {
    return String(s).replace(/[&<>"']/g, c => (
      { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }

  function typeLabel(type) {
    return (C.PRODUCTS[type] || C.PRODUCTS.other).label;
  }

  function fmtTime(ms) {
    return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  }

  // Clock time, with the weekday when it is not today.
  function fmtWhen(ms) {
    const sameDay = C.dayKey(ms) === C.dayKey(Date.now());
    if (sameDay) return fmtTime(ms);
    return new Date(ms).toLocaleDateString([], { weekday: 'short' }) + ' ' + fmtTime(ms);
  }

  function toLocalInputValue(date) {
    const d = new Date(date);
    d.setMinutes(d.getMinutes() - d.getTimezoneOffset());
    return d.toISOString().slice(0, 16);
  }

  function setDefaultTime() {
    $('logTime').value = toLocalInputValue(new Date());
  }

  // ---- Tabs --------------------------------------------------------------

  function setupTabs() {
    document.querySelectorAll('.tab').forEach(btn => {
      btn.addEventListener('click', () => switchTab(btn.dataset.tab));
    });
  }

  function switchTab(name) {
    document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === name));
    document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === name));
    if (name === 'dashboard') renderDashboard();
    if (name === 'stats') renderCharts();
    if (name === 'history') renderHistory();
  }

  // ---- Detailed log form -------------------------------------------------

  function updateTypeFields() {
    const type = $('productType').value;
    const product = C.PRODUCTS[type];
    $('quantityHint').textContent = product.unit;
    $('strengthHint').textContent = product.strengthHint;
    $('durationWrap').hidden = type !== 'patch';
  }

  function updateEstimate() {
    const q = parseFloat($('quantity').value) || 1;
    const s = parseFloat($('strength').value);
    $('estimatedMg').value = C.estimateAbsorbedMg($('productType').value, q, s);
  }

  function resetForm() {
    editingId = null;
    $('logForm').reset();
    $('logTitle').textContent = 'New Entry';
    $('logSubmit').textContent = 'Save Entry';
    $('logCancel').hidden = true;
    $('cravingVal').textContent = $('craving').value;
    setDefaultTime();
    updateTypeFields();
    updateEstimate();
  }

  function setupForm() {
    $('productType').addEventListener('change', () => { updateTypeFields(); updateEstimate(); });
    $('quantity').addEventListener('input', updateEstimate);
    $('strength').addEventListener('input', updateEstimate);
    $('craving').addEventListener('input', () => {
      $('cravingVal').textContent = $('craving').value;
    });

    $('logForm').addEventListener('submit', e => {
      e.preventDefault();
      const type = $('productType').value;
      const quantity = parseFloat($('quantity').value) || 1;
      const strength = parseFloat($('strength').value) || null;
      const est = parseFloat($('estimatedMg').value);
      const when = new Date($('logTime').value);
      const entry = {
        id: editingId || C.newId(),
        type,
        quantity,
        strength,
        estimatedMg: isFinite(est) && est >= 0 ? est : C.estimateAbsorbedMg(type, quantity, strength),
        durationH: type === 'patch' ? parseFloat($('durationH').value) : null,
        craving: parseInt($('craving').value, 10),
        mood: $('mood').value,
        notes: $('notes').value.trim(),
        timestamp: (isNaN(when.getTime()) ? new Date() : when).toISOString()
      };
      const idx = editingId ? logs.findIndex(l => l.id === editingId) : -1;
      // The time field has minute precision; keep the original time if it was not changed.
      if (idx >= 0 && $('logTime').value === toLocalInputValue(logs[idx].timestamp)) {
        entry.timestamp = logs[idx].timestamp;
      }
      if (idx >= 0) logs[idx] = entry;
      else logs.push(entry);
      saveLogs();
      const wasEdit = idx >= 0;
      resetForm();
      renderAll();
      switchTab('dashboard');
      toast(wasEdit ? 'Entry updated' : 'Entry saved');
    });

    updateTypeFields();
    updateEstimate();
  }

  function editLog(id) {
    const l = logs.find(x => x.id === id);
    if (!l) return;
    editingId = id;
    $('productType').value = C.PRODUCTS[l.type] ? l.type : 'other';
    updateTypeFields();
    $('quantity').value = l.quantity;
    $('strength').value = l.strength || '';
    $('durationH').value = l.durationH === 16 ? '16' : '24';
    $('estimatedMg').value = l.estimatedMg;
    $('craving').value = l.craving || 5;
    $('cravingVal').textContent = $('craving').value;
    $('mood').value = l.mood || '';
    $('notes').value = l.notes || '';
    $('logTime').value = toLocalInputValue(l.timestamp);
    $('logTitle').textContent = 'Edit Entry';
    $('logSubmit').textContent = 'Update Entry';
    $('logCancel').hidden = false;
    switchTab('log');
  }

  function deleteLog(id) {
    if (!confirm('Delete this entry?')) return;
    logs = logs.filter(l => l.id !== id);
    if (editingId === id) resetForm();
    saveLogs();
    renderAll();
  }

  // ---- Quick log ---------------------------------------------------------

  function setupQuickLog() {
    const container = $('quickProducts');
    Object.keys(C.PRODUCTS).forEach(type => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.textContent = typeLabel(type);
      btn.classList.toggle('selected', type === quickType);
      btn.addEventListener('click', () => {
        quickType = type;
        container.querySelectorAll('button').forEach(b => b.classList.toggle('selected', b === btn));
      });
      container.appendChild(btn);
    });
    $('quickModal').addEventListener('click', e => {
      if (e.target === $('quickModal')) closeQuickLog();
    });
  }

  function openQuickLog() { $('quickModal').classList.add('show'); }
  function closeQuickLog() { $('quickModal').classList.remove('show'); }

  function saveQuickLog() {
    const qty = parseFloat($('quickQty').value) || 1;
    logs.push({
      id: C.newId(),
      type: quickType,
      quantity: qty,
      strength: null,
      estimatedMg: C.estimateAbsorbedMg(quickType, qty),
      durationH: quickType === 'patch' ? C.DEFAULT_PATCH_HOURS : null,
      craving: parseInt($('quickCraving').value, 10),
      mood: '',
      notes: '',
      timestamp: new Date().toISOString()
    });
    saveLogs();
    closeQuickLog();
    $('quickQty').value = 1;
    renderAll();
    toast(typeLabel(quickType) + ' logged');
  }

  // ---- Actions (event delegation; no inline handlers) ----------------------

  function setupActions() {
    const actions = {
      'open-quick': openQuickLog,
      'close-quick': closeQuickLog,
      'save-quick': saveQuickLog,
      'go-log': () => switchTab('log'),
      'cancel-edit': () => { resetForm(); switchTab('history'); },
      'export': exportCSV,
      'import': () => $('importFile').click(),
      'clear': clearData,
      'save-settings': saveSettings,
      'edit-log': el => editLog(el.dataset.id),
      'delete-log': el => deleteLog(el.dataset.id)
    };
    document.addEventListener('click', e => {
      const el = e.target.closest('[data-action]');
      if (el && actions[el.dataset.action]) actions[el.dataset.action](el);
    });
    $('filterDays').addEventListener('change', renderHistory);
    $('importFile').addEventListener('change', importCSV);
  }

  // ---- Rendering ---------------------------------------------------------

  function renderAll() {
    renderDashboard();
    renderHistory();
    if ($('stats').classList.contains('active')) renderCharts();
  }

  function getTodayLogs() {
    const today = C.dayKey(Date.now());
    return logs.filter(l => C.dayKey(l.timestamp) === today)
      .sort((a, b) => Date.parse(b.timestamp) - Date.parse(a.timestamp));
  }

  function renderDashboard() {
    renderBlood();

    const todayLogs = getTodayLogs();
    const totalMg = todayLogs.reduce((s, l) => s + (Number(l.estimatedMg) || 0), 0);
    $('todayMg').textContent = totalMg.toFixed(1) + ' mg';
    $('todayCount').textContent = todayLogs.length;

    const goal = settings.dailyGoal;
    const hasGoal = goal !== null && goal !== undefined && isFinite(goal);
    const streak = settings.trackStreak && hasGoal ? C.calculateStreak(logs, goal, new Date()) : 0;
    $('streak').textContent = streak + ' day' + (streak !== 1 ? 's' : '');

    if (hasGoal) {
      $('goalDisplay').textContent = goal + ' mg';
      $('goalProgress').hidden = false;
      const over = totalMg > goal;
      const pct = goal > 0 ? (totalMg / goal) * 100 : (totalMg > 0 ? 100 : 0);
      $('goalBar').style.width = Math.min(100, pct) + '%';
      $('goalBar').style.background = over ? '#dc2626' : '#0f766e';
      $('goalText').textContent = goal > 0
        ? `${totalMg.toFixed(1)} / ${goal} mg (${pct.toFixed(0)}%)${over ? ' — over goal' : ''}`
        : (over ? `${totalMg.toFixed(1)} mg — over your nicotine-free goal` : 'Nicotine-free so far today');
    } else {
      $('goalDisplay').textContent = 'Not set';
      $('goalProgress').hidden = true;
    }

    $('todayList').innerHTML = todayLogs.length
      ? todayLogs.map(l => renderLogItem(l, false)).join('')
      : '<p class="small">No entries yet today. Tap Quick Log to start.</p>';
  }

  function renderBlood() {
    const now = Date.now();
    // Older doses no longer affect nicotine or (within 10 days) cotinine.
    const doses = C.toDoses(logs.filter(l => Date.parse(l.timestamp) > now - 11 * 86400000));
    const p = profile();
    const s = C.summarize(doses, now, C.startOfDay(now).getTime(), p);

    $('bloodNow').textContent = s.now.toFixed(1);
    $('bloodTrend').textContent = s.now < 0.05 && s.trend === 'steady' ? ''
      : { rising: '▲ rising', falling: '▼ falling', steady: 'steady' }[s.trend];
    $('bloodPeak').textContent = s.peak.level >= 0.05
      ? `${s.peak.level.toFixed(1)} at ${fmtTime(s.peak.t)}` : '—';
    $('bloodClear').textContent = s.clearAt === null ? 'now'
      : (s.clearAt > now + 71 * 3600000 ? '3+ days' : '~' + fmtWhen(s.clearAt));

    $('cotStat').hidden = !settings.showCotinine;
    if (settings.showCotinine) {
      $('cotNow').textContent = Math.round(C.cotinineLevel(doses, now, p)) + ' ng/mL';
    }

    $('bloodNote').textContent = (settings.weightKg
      ? 'Estimate from your logged doses — not a measurement.'
      : 'Estimate assumes 70 kg body weight. Set your weight in Settings for a closer figure.');

    renderBloodChart(doses, now, p);
  }

  function renderBloodChart(doses, now, p) {
    if (!window.Chart) return;
    const H = 3600000;
    const points = C.nicotineSeries(doses, now - CHART_PAST_H * H, now + CHART_FUTURE_H * H, 5, p)
      .map(pt => ({ x: (pt.t - now) / H, y: Math.round(pt.level * 100) / 100 }));
    const past = points.filter(pt => pt.x <= 0);
    const future = points.filter(pt => pt.x >= 0);

    if (charts.blood) {
      charts.blood.data.datasets[0].data = past;
      charts.blood.data.datasets[1].data = future;
      charts.blood.$now = now;
      charts.blood.update('none');
      return;
    }
    charts.blood = new Chart($('bloodChart'), {
      type: 'line',
      data: {
        datasets: [
          { label: 'Estimated', data: past, borderColor: '#0f766e', backgroundColor: 'rgba(15,118,110,.15)',
            fill: true, pointRadius: 0, borderWidth: 2, tension: 0.2 },
          { label: 'Projected', data: future, borderColor: '#0f766e', borderDash: [5, 4],
            fill: false, pointRadius: 0, borderWidth: 2, tension: 0.2 }
        ]
      },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        animation: false,
        interaction: { mode: 'nearest', axis: 'x', intersect: false },
        plugins: {
          legend: { display: true, labels: { boxWidth: 24, boxHeight: 0 } },
          tooltip: {
            callbacks: {
              title: items => fmtWhen(charts.blood.$now + items[0].parsed.x * H),
              label: item => `${item.parsed.y.toFixed(1)} ng/mL`
            }
          }
        },
        scales: {
          x: {
            type: 'linear', min: -CHART_PAST_H, max: CHART_FUTURE_H,
            ticks: {
              stepSize: 3,
              callback: v => (v === 0 ? 'now' : fmtTime(charts.blood ? charts.blood.$now + v * H : now + v * H))
            }
          },
          y: { beginAtZero: true, suggestedMax: 5, title: { display: true, text: 'ng/mL' } }
        }
      }
    });
    charts.blood.$now = now;
  }

  function renderLogItem(log, withDate) {
    const t = Date.parse(log.timestamp);
    const when = withDate
      ? new Date(t).toLocaleDateString([], { month: 'short', day: 'numeric' }) + ' ' + fmtTime(t)
      : fmtTime(t);
    const meta = [when];
    if (log.type === 'patch') meta.push((log.durationH || C.DEFAULT_PATCH_HOURS) + ' h wear');
    if (log.strength) meta.push(Number(log.strength) + (log.type === 'vape' ? ' mg/mL' : ' mg strength'));
    if (log.craving) meta.push('craving ' + Number(log.craving) + '/10');
    if (log.mood) meta.push(escapeHtml(log.mood));
    const id = escapeHtml(log.id);
    return `<div class="log-item">
      <div>
        <strong>${escapeHtml(typeLabel(log.type))}</strong> × ${Number(log.quantity) || 1} · ~${Number(log.estimatedMg) || 0} mg
        <div class="meta">${meta.join(' · ')}${log.notes ? '<br>' + escapeHtml(log.notes) : ''}</div>
      </div>
      <div class="actions">
        <button class="edit" data-action="edit-log" data-id="${id}">Edit</button>
        <button data-action="delete-log" data-id="${id}">Delete</button>
      </div>
    </div>`;
  }

  function renderHistory() {
    const days = parseInt($('filterDays').value, 10);
    const cutoff = isNaN(days) ? 0 : Date.now() - days * 86400000;
    const filtered = logs.filter(l => Date.parse(l.timestamp) >= cutoff)
      .sort((a, b) => Date.parse(b.timestamp) - Date.parse(a.timestamp));
    $('historyList').innerHTML = filtered.length
      ? filtered.map(l => renderLogItem(l, true)).join('')
      : '<p class="small">No entries in this period.</p>';
  }

  function renderCharts() {
    // Last 30 local calendar days, including today.
    const byDay = C.totalsByDay(logs);
    const keys = [];
    for (let i = 29; i >= 0; i--) {
      const d = C.startOfDay(Date.now());
      d.setDate(d.getDate() - i);
      keys.push(C.dayKey(d));
    }
    const data = keys.map(k => Math.round((byDay[k] || 0) * 10) / 10);
    const inRange = logs.filter(l => C.dayKey(l.timestamp) >= keys[0] && C.dayKey(l.timestamp) <= keys[29]);

    const byType = {};
    inRange.forEach(l => {
      const t = C.PRODUCTS[l.type] ? l.type : 'other';
      byType[t] = (byType[t] || 0) + (Number(l.estimatedMg) || 0);
    });
    const typeKeys = Object.keys(byType).sort((a, b) => byType[b] - byType[a]);

    if (window.Chart) {
      if (charts.trend) charts.trend.destroy();
      charts.trend = new Chart($('trendChart'), {
        type: 'bar',
        data: {
          labels: keys.map(k => k.slice(5)),
          datasets: [{ label: 'Est. mg absorbed', data, backgroundColor: '#0f766e', borderRadius: 4 }]
        },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          plugins: { legend: { display: false } },
          scales: { y: { beginAtZero: true, title: { display: true, text: 'mg' } } }
        }
      });

      if (charts.type) charts.type.destroy();
      charts.type = new Chart($('typeChart'), {
        type: 'doughnut',
        data: {
          labels: typeKeys.map(typeLabel),
          datasets: [{
            data: typeKeys.map(t => Math.round(byType[t] * 10) / 10),
            backgroundColor: ['#0f766e', '#f59e0b', '#6366f1', '#ec4899', '#0ea5e9', '#94a3b8']
          }]
        },
        options: { responsive: true, maintainAspectRatio: false }
      });
    }

    const total30 = data.reduce((a, b) => a + b, 0);
    const daysWithUse = data.filter(v => v > 0).length;
    const cravings = inRange.map(l => Number(l.craving)).filter(v => v > 0);
    const avgCraving = cravings.length ? cravings.reduce((a, b) => a + b, 0) / cravings.length : null;
    const items = [
      `Average ~${(total30 / 30).toFixed(1)} mg/day over the last 30 days`,
      `Days with any nicotine: ${daysWithUse} of 30`,
      `Most used product type: ${typeKeys.length ? typeLabel(typeKeys[0]) : '—'}`,
      `Highest single day: ${Math.max(...data, 0).toFixed(1)} mg`,
      `Average craving when logging: ${avgCraving === null ? '—' : avgCraving.toFixed(1) + '/10'}`,
      `Total entries: ${logs.length}`
    ];
    $('insights').innerHTML = items.map(i => `<li>${escapeHtml(i)}</li>`).join('');
  }

  // ---- Settings ----------------------------------------------------------

  function fillSettingsForm() {
    $('dailyGoal').value = settings.dailyGoal === null || settings.dailyGoal === undefined ? '' : settings.dailyGoal;
    $('trackStreak').checked = settings.trackStreak !== false;
    $('weightUnit').value = settings.weightUnit === 'lb' ? 'lb' : 'kg';
    $('weight').value = settings.weightKg
      ? Math.round((settings.weightUnit === 'lb' ? settings.weightKg * LB_PER_KG : settings.weightKg) * 10) / 10
      : '';
    $('halfLife').value = settings.halfLifeH || '';
    $('showCotinine').checked = settings.showCotinine !== false;
  }

  function saveSettings() {
    const goal = parseFloat($('dailyGoal').value);
    const weight = parseFloat($('weight').value);
    const unit = $('weightUnit').value;
    const halfLife = parseFloat($('halfLife').value);
    const weightKg = weight > 0 ? (unit === 'lb' ? weight / LB_PER_KG : weight) : null;

    if (weightKg !== null && (weightKg < 20 || weightKg > 400)) {
      toast('Please enter a realistic body weight');
      return;
    }
    if (isFinite(halfLife) && (halfLife < 0.5 || halfLife > 6)) {
      toast('Half-life should be between 0.5 and 6 hours');
      return;
    }
    settings.dailyGoal = isFinite(goal) && goal >= 0 ? goal : null;
    settings.trackStreak = $('trackStreak').checked;
    settings.weightKg = weightKg;
    settings.weightUnit = unit;
    settings.halfLifeH = isFinite(halfLife) ? halfLife : null;
    settings.showCotinine = $('showCotinine').checked;
    saveSettingsStorage();
    renderAll();
    toast('Settings saved');
  }

  // ---- Data --------------------------------------------------------------

  function exportCSV() {
    if (logs.length === 0) { toast('No data to export'); return; }
    const sorted = logs.slice().sort((a, b) => Date.parse(a.timestamp) - Date.parse(b.timestamp));
    const blob = new Blob([C.toCSV(sorted)], { type: 'text/csv' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `nicotrack-export-${C.dayKey(Date.now())}.csv`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function importCSV(e) {
    const file = e.target.files && e.target.files[0];
    e.target.value = '';
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const incoming = C.fromCSV(reader.result);
      if (!incoming.length) { toast('No valid entries found in that file'); return; }
      const added = C.mergeLogs(logs, incoming);
      saveLogs();
      renderAll();
      const skipped = incoming.length - added;
      toast(`Imported ${added} entr${added === 1 ? 'y' : 'ies'}` + (skipped ? `, skipped ${skipped} duplicate${skipped === 1 ? '' : 's'}` : ''));
    };
    reader.onerror = () => toast('Could not read that file');
    reader.readAsText(file);
  }

  function clearData() {
    if (!confirm('This will permanently delete all logs and settings on this device. Continue?')) return;
    logs = [];
    settings = { ...DEFAULT_SETTINGS };
    localStorage.removeItem(STORAGE_KEY);
    localStorage.removeItem(SETTINGS_KEY);
    fillSettingsForm();
    resetForm();
    renderAll();
    toast('All data cleared');
  }
})();
