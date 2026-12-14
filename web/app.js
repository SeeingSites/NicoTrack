// NicoTrack — client-side nicotine tracker.
// All data in localStorage. Model and data helpers live in core.js (NicoCore).

(function () {
  'use strict';

  const C = window.NicoCore;
  const STORAGE_KEY = 'nicotrack_logs_v1';
  const SETTINGS_KEY = 'nicotrack_settings_v1';
  const DEFAULT_SETTINGS = {
    dailyGoal: null, trackStreak: true,
    weightKg: null, weightUnit: 'kg', halfLifeH: null, showCotinine: true,
    zoneMin: null, zoneMax: null, bedtime: '', sleepLimit: null,
    presets: [], chartHours: 12, scale: null, alerts: false
  };
  const BACKUP_VERSION = 1;
  const CHART_FUTURE_H = { 12: 6, 24: 8, 48: 12 };
  const H = 3600000;

  let logs = [];
  let settings = { ...DEFAULT_SETTINGS };
  let charts = {};
  let editingId = null;
  let quickSel = { type: 'cigarette', presetId: null, catalogName: null };
  let toastTimer = null;
  let alertState = { belowFloor: null, cutoffFor: null };
  let latestDoseInfo = null;
  let lastWeightUnit = 'kg'; // unit the #weight field currently shows, so switching converts

  const $ = id => document.getElementById(id);

  // Up to three decimal places, so a single puff (0.006–0.1 mg) does not display as 0.
  function formatMg(n) {
    const rounded = Math.round((Number(n) || 0) * 1000) / 1000;
    return String(rounded);
  }

  document.addEventListener('DOMContentLoaded', () => {
    loadData();
    fillSettingsForm();
    setupTabs();
    setupForm();
    setupQuickLog();
    setupActions();
    setDefaultTime();
    applyChartTheme();
    renderAll();
    // Levels change with time even when nothing is logged.
    setInterval(() => { if (!document.hidden) renderDashboard(); }, 60000);
    document.addEventListener('visibilitychange', () => { if (!document.hidden) renderDashboard(); });
    document.addEventListener('keydown', e => { if (e.key === 'Escape') closeQuickLog(); });
    if (window.matchMedia) {
      const mq = window.matchMedia('(prefers-color-scheme: dark)');
      const onScheme = () => { applyChartTheme(); renderAll(); };
      if (mq.addEventListener) mq.addEventListener('change', onScheme);
    }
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
    let parsed;
    try {
      parsed = JSON.parse(localStorage.getItem(SETTINGS_KEY) || '{}');
    } catch (e) { /* keep defaults */ }
    settings = C.sanitizeSettings(parsed);
    settings.presets = Array.isArray(settings.presets) ? settings.presets.slice() : [];
    if (!CHART_FUTURE_H[settings.chartHours]) settings.chartHours = 12;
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
    return { weightKg: settings.weightKg, halfLifeH: settings.halfLifeH, scale: settings.scale };
  }

  // ---- Small helpers -----------------------------------------------------

  function toast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.remove('show'), 2500);
  }

  function isDark() {
    return !document.body.classList.contains('printing') && !!window.matchMedia
      && window.matchMedia('(prefers-color-scheme: dark)').matches;
  }

  function accent() { return isDark() ? '#2dd4bf' : '#0f766e'; }
  function accentFill() { return isDark() ? 'rgba(45,212,191,.18)' : 'rgba(15,118,110,.15)'; }

  function applyChartTheme() {
    if (!window.Chart) return;
    Chart.defaults.color = isDark() ? '#94a3b8' : '#64748b';
    Chart.defaults.borderColor = isDark() ? 'rgba(148,163,184,.18)' : 'rgba(0,0,0,.1)';
  }

  // System notification when allowed, plus an in-app toast.
  function notify(title, body) {
    toast(body);
    if (!('Notification' in window) || Notification.permission !== 'granted') return;
    const opts = { body, icon: 'icons/icon-192.png', tag: 'nicotrack' };
    if (navigator.serviceWorker && navigator.serviceWorker.controller) {
      navigator.serviceWorker.ready.then(reg => reg.showNotification(title, opts)).catch(() => {});
    } else {
      try { new Notification(title, opts); } catch (e) { /* not supported here */ }
    }
  }

  function checkAlerts(level, now) {
    if (!settings.alerts) { alertState = { belowFloor: null, cutoffFor: null }; return; }
    const floor = num(settings.zoneMin);
    if (floor !== null && floor > 0) {
      const below = level < floor;
      if (below && alertState.belowFloor === false) {
        notify('Below your target range', `Estimated level is ${level.toFixed(1)} ng/mL, under your ${floor} ng/mL floor`);
      }
      alertState.belowFloor = below;
    }
    if (latestDoseInfo && latestDoseInfo.latest !== null) {
      if (C.cutoffAlertDue(latestDoseInfo.latest, now) && alertState.cutoffFor !== latestDoseInfo.bed) {
        alertState.cutoffFor = latestDoseInfo.bed;
        notify('Last-dose time for sleep', `Latest time for another ${latestDoseInfo.name} is ${fmtTime(latestDoseInfo.latest)}`);
      }
    }
  }

  // Hand the same ahead-of-time alerts to the service worker so they can fire while
  // the page is closed (mirror of the native AlarmManager / UNNotificationTrigger).
  function publishScheduledAlerts() {
    if (!('serviceWorker' in navigator) || location.protocol === 'file:') return;

    const now = Date.now();
    const doses = recentDoses(now);
    const p = profile();
    const level = C.nicotineLevel(doses, now, p);
    const floor = num(settings.zoneMin);
    const dropAt = floor !== null && floor > 0 ? C.dropsBelowAt(doses, now, floor, p) : null;
    const latestMs = latestDoseInfo ? latestDoseInfo.latest : null;
    const times = C.scheduledAlertTimes({
      alerts: settings.alerts, nowMs: now, level, floor, dropAtMs: dropAt, latestMs
    });

    // Without granted permission, send an empty list to clear any stale schedule.
    let alerts = [];
    if ('Notification' in window && Notification.permission === 'granted') {
      if (times.floorAt !== null) {
        alerts.push({ tag: 'nicotrack-floor', title: 'Below your target range',
          body: `Your estimated level has dropped under ${floor} ng/mL.`, at: times.floorAt });
      }
      if (times.cutoffAt !== null && latestDoseInfo) {
        alerts.push({ tag: 'nicotrack-cutoff', title: 'Last-dose time for sleep',
          body: `Latest time for another ${latestDoseInfo.name} is ${fmtTime(latestDoseInfo.latest)}`,
          at: times.cutoffAt });
      }
    }
    navigator.serviceWorker.ready
      .then(reg => { if (reg.active) reg.active.postMessage({ type: 'schedule-alerts', alerts }); })
      .catch(() => {});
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

  function unitWord(unit, qty) {
    if (Math.abs(Number(qty) - 1) < 1e-6 && unit.length > 1 && unit.endsWith('s')) return unit.slice(0, -1);
    return unit;
  }

  function fmtAgo(ms) {
    const seconds = (Date.now() - ms) / 1000;
    if (seconds < 45) return 'just now';
    const minutes = Math.floor(seconds / 60);
    if (minutes < 60) return Math.max(1, minutes) + ' min ago';
    const hours = Math.floor(minutes / 60);
    if (hours < 24) return hours + ' h ago';
    return fmtWhen(ms);
  }

  function markCountPicks(container, type, qty) {
    if (!container) return;
    const vape = type === 'vape';
    container.hidden = !vape;
    container.querySelectorAll('button').forEach(btn => {
      btn.classList.toggle('active', vape && Number(btn.dataset.count) === qty);
    });
  }

  function fmtDuration(min) {
    const m = Math.round(min);
    if (m < 60) return m + ' min';
    return Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + (m % 60) + ' min' : '');
  }

  function num(v) {
    return v !== null && v !== undefined && v !== '' && isFinite(v) ? Number(v) : null;
  }

  // Each chart canvas carries role="img", so a screen reader reads its aria-label
  // instead of the picture. Keep that label in step with what is drawn.
  function describeChart(id, sentences) {
    const el = $(id);
    if (el) el.setAttribute('aria-label', sentences.filter(Boolean).join(' '));
  }

  function recentDoses(now) {
    // Older doses no longer affect nicotine or (within 10 days) cotinine.
    return C.toDoses(logs.filter(l => Date.parse(l.timestamp) > now - 11 * 86400000));
  }

  // Next occurrence of the configured bedtime, in ms, or null if not set.
  function nextBedtime(now) {
    const m = /^(\d{1,2}):(\d{2})$/.exec(settings.bedtime || '');
    if (!m) return null;
    const d = new Date(now);
    d.setHours(Number(m[1]), Number(m[2]), 0, 0);
    if (d.getTime() <= now) d.setDate(d.getDate() + 1);
    return d.getTime();
  }

  // "Taking this now" prediction for the quick log and the detailed form.
  function predictionText(type, mg, durationH) {
    if (!(mg > 0)) return '';
    const now = Date.now();
    const extra = C.makeDose(type, mg, now, durationH);
    if (!extra) return '';
    const horizon = type === 'patch' ? 30 * H : 3 * H;
    const peak = C.peakBetween(recentDoses(now).concat([extra]), now, now + horizon, profile(), type === 'patch' ? 10 : 2);
    const ceiling = num(settings.zoneMax);
    return `If taken now: peak ~${peak.level.toFixed(1)} ng/mL around ${fmtWhen(peak.t)}`
      + (ceiling !== null && peak.level > ceiling ? ' — above your ceiling' : '');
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
    $('quantityHint').textContent = unitWord(product.unit, parseFloat($('quantity').value) || 1);
    markCountPicks($('logCounts'), type, parseFloat($('quantity').value) || 1);
    $('strengthHint').textContent = product.strengthHint;
    $('durationWrap').hidden = type !== 'patch';
    setQtyStep($('quantity'), type);
  }

  // Vape quantities are whole puffs. Other products keep the tenth-step field.
  function setQtyStep(input, type) {
    if (!input) return;
    const vape = type === 'vape';
    input.min = vape ? '1' : '0.1';
    input.step = vape ? '1' : '0.1';
    if (vape) input.max = '40';
    else input.removeAttribute('max');
  }

  function snapPuffs(input) {
    if (!input) return;
    const q = parseFloat(input.value);
    if (!isFinite(q) || q < 1) { input.value = '1'; return; }
    input.value = String(Math.min(40, Math.ceil(q - 1e-9)));
  }

  function updateEstimate() {
    const q = parseFloat($('quantity').value) || 1;
    const type = $('productType').value;
    const s = parseFloat($('strength').value);
    const product = C.PRODUCTS[type] || C.PRODUCTS.other;
    $('quantityHint').textContent = unitWord(product.unit, q);
    markCountPicks($('logCounts'), type, q);
    $('estimatedMg').value = C.estimateAbsorbedMg(type, q, s);
    updateLogPrediction();
  }

  function updateLogPrediction() {
    const type = $('productType').value;
    $('logPredict').textContent = editingId ? ''
      : predictionText(type, parseFloat($('estimatedMg').value), type === 'patch' ? parseFloat($('durationH').value) : null);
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
    $('productType').addEventListener('change', () => {
      updateTypeFields();
      if ($('productType').value === 'vape') snapPuffs($('quantity'));
      updateEstimate();
    });
    $('quantity').addEventListener('input', updateEstimate);
    $('strength').addEventListener('input', updateEstimate);
    $('estimatedMg').addEventListener('input', updateLogPrediction);
    $('durationH').addEventListener('change', updateLogPrediction);
    $('craving').addEventListener('input', () => {
      $('cravingVal').textContent = $('craving').value;
    });
    $('weightUnit').addEventListener('change', onWeightUnitChange);

    $('logForm').addEventListener('submit', e => {
      e.preventDefault();
      const type = $('productType').value;
      if (!editingId && type === 'vape') snapPuffs($('quantity'));
      const quantity = parseFloat($('quantity').value) || 1;
      const strength = parseFloat($('strength').value) || null;
      const est = parseFloat($('estimatedMg').value);
      const when = new Date($('logTime').value);
      const entry = {
        id: editingId || C.newId(),
        type,
        label: '',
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
      if (idx >= 0 && logs[idx].type === type) {
        entry.label = logs[idx].label || '';
        entry.cost = logs[idx].cost;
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
    $('logPredict').textContent = '';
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
    $('quickModal').addEventListener('click', e => {
      if (e.target === $('quickModal')) closeQuickLog();
    });
    $('quickQty').addEventListener('input', updateQuickPrediction);
    document.querySelectorAll('#quickCounts button, #logCounts button').forEach(btn => {
      btn.addEventListener('click', () => {
        const input = btn.closest('#logCounts') ? $('quantity') : $('quickQty');
        input.value = btn.dataset.count;
        if (input === $('quantity')) { updateTypeFields(); updateEstimate(); }
        else updateQuickPrediction();
      });
    });
  }

  function sameQuickSel(sel) {
    if (sel.presetId || quickSel.presetId) return sel.presetId === quickSel.presetId;
    if (sel.catalogName || quickSel.catalogName) return sel.catalogName === quickSel.catalogName;
    return sel.type === quickSel.type;
  }

  function quickSelection() {
    const preset = settings.presets.find(p => p.id === quickSel.presetId);
    if (preset) {
      return {
        type: preset.type, label: preset.name, strength: preset.strength,
        mgPerUnit: preset.mg, price: preset.price, saved: true
      };
    }
    const item = C.CATALOG.find(c => c.name === quickSel.catalogName);
    if (item) {
      return {
        type: item.type, label: item.name, strength: item.strength,
        mgPerUnit: C.estimateAbsorbedMg(item.type, 1, item.strength), price: null, saved: false
      };
    }
    const type = C.PRODUCTS[quickSel.type] ? quickSel.type : 'cigarette';
    return { type, label: '', strength: null, mgPerUnit: C.PRODUCTS[type].estPerUnit, price: null, saved: false };
  }

  function quickDoseMg(sel, qty) {
    return sel.saved
      ? Math.round(sel.mgPerUnit * qty * 1000) / 1000
      : C.estimateAbsorbedMg(sel.type, qty, sel.strength);
  }

  // Flat packaging marks: a pod device, a peeled patch, and the other types in the same language.
  function productMark(type) {
    const art = {
      vape: '<rect x="12" y="11" width="8" height="16" rx="3" fill="#143d38"/><rect x="13.5" y="4" width="5" height="9" rx="2" fill="#3d635c"/><rect x="14" y="15" width="4" height="8" rx="1.2" fill="#5eead4"/>',
      patch: '<rect x="6" y="6" width="20" height="20" rx="5" fill="#f4e7d4" stroke="#b08968" stroke-width="1.25"/><path d="M15 6.7 L25.3 6.7 L25.3 17 Z" fill="#c4a574"/><path d="M15 7.2 L24.8 17" fill="none" stroke="#8c6848" stroke-width="0.7"/>',
      pouch: '<rect x="5" y="9" width="22" height="14" rx="4" fill="#e7f6f3" stroke="#0f766e" stroke-width="1.25"/><rect x="7" y="14" width="18" height="3.5" rx="1" fill="#0f766e"/>',
      cigarette: '<rect x="6" y="13.5" width="13" height="5" rx="1" fill="#f7f3ea" stroke="#d6c7ae" stroke-width="0.8"/><rect x="19" y="13.5" width="7" height="5" rx="1" fill="#c4a574"/>',
      gum: '<rect x="8" y="11" width="16" height="10" rx="5" fill="#fff" stroke="#0f766e" stroke-width="1.25"/>',
      other: '<rect x="8" y="8" width="16" height="16" rx="4" fill="#e7e5e4" stroke="#a8a29e" stroke-width="1.25"/>'
    };
    return `<svg class="mark" viewBox="0 0 32 32" aria-hidden="true"><rect class="mark-well" width="32" height="32" rx="8"/>${art[type] || art.other}</svg>`;
  }

  function renderQuickProducts() {
    const container = $('quickProducts');
    container.innerHTML = '';
    if (quickSel.catalogName && !C.CATALOG.some(c => c.name === quickSel.catalogName)) quickSel.catalogName = null;
    if (!settings.presets.some(p => p.id === quickSel.presetId)) quickSel.presetId = null;
    const addHeading = text => {
      const heading = document.createElement('p');
      heading.className = 'quick-heading';
      heading.textContent = text;
      container.appendChild(heading);
    };
    const add = (text, sub, sel, cls) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = cls;
      btn.innerHTML = productMark(sel.type);
      const copy = document.createElement('span');
      copy.className = 'choice-copy';
      const title = document.createElement('span');
      title.className = 'choice-title';
      title.textContent = text;
      copy.appendChild(title);
      if (sub) {
        const small = document.createElement('small');
        small.textContent = sub;
        copy.appendChild(small);
      }
      btn.appendChild(copy);
      btn.classList.toggle('selected', sameQuickSel(sel));
      btn.addEventListener('click', () => {
        quickSel = sel;
        renderQuickProducts();
        if (sel.type === 'vape') snapPuffs($('quickQty'));
        updateQuickPrediction();
      });
      container.appendChild(btn);
    };
    if (settings.presets.length) {
      addHeading('My products');
      settings.presets.forEach(p => add(
        p.name, `${typeLabel(p.type)} · ~${formatMg(p.mg)} mg`,
        { type: p.type, presetId: p.id, catalogName: null }, 'preset'));
    }
    addHeading('One puff');
    C.CATALOG.filter(c => c.type === 'vape').forEach(c => add(
      c.name, `~${formatMg(C.estimateAbsorbedMg(c.type, 1, c.strength))} mg`,
      { type: c.type, presetId: null, catalogName: c.name }, 'strength'));
    addHeading('Pouches');
    C.CATALOG.filter(c => c.type === 'pouch').forEach(c => add(
      c.name, `~${formatMg(C.estimateAbsorbedMg(c.type, 1, c.strength))} mg`,
      { type: c.type, presetId: null, catalogName: c.name }, 'strength'));
    addHeading('Product type');
    Object.keys(C.PRODUCTS).forEach(type => {
      const per = C.PRODUCTS[type].estPerUnit;
      const sub = type === 'vape' ? `~${formatMg(per)} mg per puff` : `~${formatMg(per)} mg`;
      add(typeLabel(type), sub, { type, presetId: null, catalogName: null }, '');
    });
  }

  function updateQuickPrediction() {
    const sel = quickSelection();
    const qty = parseFloat($('quickQty').value) || 1;
    const unit = (C.PRODUCTS[sel.type] || C.PRODUCTS.other).unit;
    setQtyStep($('quickQty'), sel.type);
    if ($('quickUnit')) $('quickUnit').textContent = '(' + unitWord(unit, qty) + ')';
    markCountPicks($('quickCounts'), sel.type, qty);
    $('quickPredict').textContent = predictionText(sel.type, quickDoseMg(sel, qty),
      sel.type === 'patch' ? C.DEFAULT_PATCH_HOURS : null);
  }

  function openQuickLog() {
    renderQuickProducts();
    updateQuickPrediction();
    $('quickModal').classList.add('show');
  }
  function closeQuickLog() { $('quickModal').classList.remove('show'); }

  function saveQuickLog() {
    const sel = quickSelection();
    if (sel.type === 'vape') snapPuffs($('quickQty'));
    const qty = parseFloat($('quickQty').value) || 1;
    logs.push({
      id: C.newId(),
      type: sel.type,
      label: sel.label,
      quantity: qty,
      strength: sel.strength || null,
      estimatedMg: quickDoseMg(sel, qty),
      durationH: sel.type === 'patch' ? C.DEFAULT_PATCH_HOURS : null,
      cost: sel.price > 0 ? Math.round(sel.price * qty * 100) / 100 : null,
      craving: parseInt($('quickCraving').value, 10),
      mood: '',
      notes: '',
      timestamp: new Date().toISOString()
    });
    saveLogs();
    closeQuickLog();
    $('quickQty').value = 1;
    renderAll();
    toast((sel.label || typeLabel(sel.type)) + ' logged');
  }

  function lastEntry() {
    return logs.slice().sort((a, b) => Date.parse(b.timestamp) - Date.parse(a.timestamp))[0] || null;
  }

  function repeatLast() {
    const last = lastEntry();
    if (!last) return;
    logs.push({ ...last, id: C.newId(), notes: '', mood: '', timestamp: new Date().toISOString() });
    saveLogs();
    renderAll();
    toast((last.label || typeLabel(last.type)) + ' logged');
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
      'chart-range': el => {
        settings.chartHours = Number(el.dataset.hours);
        saveSettingsStorage();
        renderBlood();
      },
      'print': printReport,
      'repeat-last': repeatLast,
      'calibrate': calibrate,
      'clear-calibration': () => { settings.scale = null; saveSettingsStorage(); renderCalibration(); renderAll(); toast('Calibration removed'); },
      'export-backup': exportBackup,
      'import-backup': () => $('backupFile').click(),
      'delete-preset': el => deletePreset(el.dataset.id),
      'edit-log': el => editLog(el.dataset.id),
      'delete-log': el => deleteLog(el.dataset.id)
    };
    document.addEventListener('click', e => {
      const el = e.target.closest('[data-action]');
      if (el && actions[el.dataset.action]) actions[el.dataset.action](el);
    });
    $('filterDays').addEventListener('change', renderHistory);
    $('importFile').addEventListener('change', importCSV);
    $('backupFile').addEventListener('change', importBackup);
    $('calTime').value = toLocalInputValue(new Date());
    renderCalibration();
    $('metabolism').addEventListener('change', () => {
      if ($('metabolism').value) $('halfLife').value = $('metabolism').value;
      $('metabolism').value = '';
    });
    setupPresets();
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
    $('todayMg').textContent = formatMg(totalMg) + ' mg';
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
      $('goalBar').style.background = over ? '#dc2626' : accent();
      $('goalText').textContent = goal > 0
        ? `${formatMg(totalMg)} / ${goal} mg (${pct.toFixed(0)}%)${over ? ' — over goal' : ''}`
        : (over ? `${formatMg(totalMg)} mg — over your nicotine-free goal` : 'Nicotine-free so far today');
    } else {
      $('goalDisplay').textContent = 'Not set';
      $('goalProgress').hidden = true;
    }

    const last = lastEntry();
    $('repeatBtn').hidden = !last;
    if (last) $('repeatBtn').textContent = `↻ ${last.label || typeLabel(last.type)} × ${Number(last.quantity) || 1}`;

    $('todayList').innerHTML = todayLogs.length
      ? todayLogs.map(l => renderLogItem(l, false)).join('')
      : '<p class="small">No entries yet today. Tap Quick Log to start.</p>';
  }

  function renderBlood() {
    const now = Date.now();
    const doses = recentDoses(now);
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

    const last = lastEntry();
    $('lastDose').textContent = last
      ? 'Last dose ' + fmtAgo(Date.parse(last.timestamp)) + ' · ' + (last.label || typeLabel(last.type))
      : 'No doses logged yet.';

    $('bloodNote').textContent = (settings.scale ? `Calibrated to your lab test (×${settings.scale}). `
      : '') + (settings.weightKg
      ? 'Estimate from your logged doses — not a measurement.'
      : 'Estimate assumes 70 kg body weight. Set your weight in Settings for a closer figure.');

    renderZoneInfo(doses, now, p, s.now);
    renderSleepInfo(doses, now, p);
    document.querySelectorAll('[data-action="chart-range"]').forEach(b => {
      b.classList.toggle('active', Number(b.dataset.hours) === settings.chartHours);
    });
    renderBloodChart(doses, now, p, s.now);
    checkAlerts(s.now, now);
    publishScheduledAlerts();
  }

  function renderZoneInfo(doses, now, p, level) {
    const lo = num(settings.zoneMin) || 0;
    const hi = num(settings.zoneMax) === null ? Infinity : num(settings.zoneMax);
    const el = $('zoneInfo');
    if (lo === 0 && hi === Infinity) { el.innerHTML = ''; return; }
    const range = hi === Infinity ? `${lo}+ ng/mL` : `${lo}–${hi} ng/mL`;
    const lines = [];
    if (level > hi) lines.push(`<p class="over">Above your ceiling (${escapeHtml(range)}) — hold off</p>`);
    else if (level < lo) lines.push(`<p class="warn">Below your target range (${escapeHtml(range)})</p>`);
    else lines.push(`<p class="ok">In your target range (${escapeHtml(range)})</p>`);

    const dayStart = C.startOfDay(now).getTime();
    const tir = C.timeInRange(doses, dayStart, now, lo, hi, p, 5);
    const elapsed = Math.max(1, (now - dayStart) / 60000);
    lines.push(`<p>In range today: ${fmtDuration(tir.inRange)} (${Math.round(tir.inRange / elapsed * 100)}% of the day so far)`
      + (tir.above >= 1 ? `, above for ${fmtDuration(tir.above)}` : '') + '</p>');

    if (lo > 0 && level >= lo) {
      const drop = C.dropsBelowAt(doses, now, lo, p);
      lines.push(drop === null
        ? `<p>Stays above ${lo} ng/mL for the next 48 hours</p>`
        : `<p>Drops below ${lo} ng/mL around ${escapeHtml(fmtWhen(drop))}</p>`);
    }
    el.innerHTML = lines.join('');
  }

  function renderSleepInfo(doses, now, p) {
    const el = $('sleepInfo');
    const bed = nextBedtime(now);
    latestDoseInfo = null;
    if (bed === null) { el.innerHTML = ''; return; }
    const limit = num(settings.sleepLimit);
    const atBed = C.nicotineLevel(doses, bed, p);
    const lines = [];
    const cls = limit === null ? '' : (atBed < limit ? 'ok' : 'over');
    lines.push(`<p class="${cls}">At bedtime (${escapeHtml(fmtWhen(bed))}): ~${atBed.toFixed(1)} ng/mL`
      + (limit === null ? '' : (atBed < limit ? ` — under your ${limit} ng/mL limit` : ` — above your ${limit} ng/mL limit`)) + '</p>');
    if (limit !== null && atBed < limit) {
      // Use the most recent non-patch entry as the "usual dose".
      const last = logs.filter(l => l.type !== 'patch' && Number(l.estimatedMg) > 0)
        .sort((a, b) => Date.parse(b.timestamp) - Date.parse(a.timestamp))[0];
      const type = last ? last.type : 'cigarette';
      const mg = last ? Number(last.estimatedMg) : C.PRODUCTS.cigarette.estPerUnit;
      const name = `${(last && last.label) || typeLabel(type)} (~${mg} mg)`;
      const latest = C.latestDoseTime(doses, type, mg, now, bed, limit, p);
      latestDoseInfo = { latest, bed, name };
      lines.push(latest === null
        ? `<p class="warn">Another ${escapeHtml(name)} now would leave you above the limit at bedtime</p>`
        : `<p>Latest time for another ${escapeHtml(name)}: ${escapeHtml(fmtWhen(latest))}</p>`);
    }
    el.innerHTML = lines.join('');
  }

  // Spoken summary of the level curve: where it is now, the high point of the
  // hours shown, and where the projection ends.
  function describeBloodChart(points, pastH, futureH, now, levelNow) {
    const high = points.reduce((best, pt) => (pt.y > best.y ? pt : best), { x: 0, y: 0 });
    const end = points.length ? points[points.length - 1].y : 0;
    const lo = num(settings.zoneMin) > 0 ? num(settings.zoneMin) : null;
    const hi = num(settings.zoneMax);
    let range = '';
    if (lo !== null && hi !== null) range = `Your target range of ${lo} to ${hi} ng per mL is drawn as a band.`;
    else if (lo !== null) range = `Your floor of ${lo} ng per mL is drawn across the chart.`;
    else if (hi !== null) range = `Your ceiling of ${hi} ng per mL is drawn across the chart.`;
    describeChart('bloodChart', [
      `Line chart of your estimated blood nicotine level over the last ${pastH} hours,`,
      `with the next ${futureH} hours projected.`,
      `Now ${(Number(levelNow) || 0).toFixed(1)} ng per mL.`,
      high.y >= 0.05 ? `Highest on the chart ${high.y.toFixed(1)} ng per mL at ${fmtWhen(now + high.x * H)}.` : 'The level stays near zero throughout.',
      `Projected to be ${end.toFixed(1)} ng per mL in ${futureH} hours.`,
      range
    ]);
  }

  function renderBloodChart(doses, now, p, levelNow) {
    const pastH = settings.chartHours;
    const futureH = CHART_FUTURE_H[pastH];
    const step = pastH > 12 ? 10 : 5;
    const points = C.nicotineSeries(doses, now - pastH * H, now + futureH * H, step, p)
      .map(pt => ({ x: (pt.t - now) / H, y: Math.round(pt.level * 100) / 100 }));
    describeBloodChart(points, pastH, futureH, now, levelNow);
    if (!window.Chart) return;
    const line = { pointRadius: 0, borderWidth: 2, tension: 0.2 };
    const datasets = [
      { ...line, label: 'Estimated', data: points.filter(pt => pt.x <= 0), borderColor: accent(),
        backgroundColor: accentFill(), fill: 'origin' },
      { ...line, label: 'Projected', data: points.filter(pt => pt.x >= 0), borderColor: accent(),
        borderDash: [5, 4], fill: false }
    ];
    const lo = num(settings.zoneMin);
    const hi = num(settings.zoneMax);
    const flat = y => [{ x: -pastH, y }, { x: futureH, y }];
    const band = { pointRadius: 0, borderWidth: 1, borderColor: 'rgba(245,158,11,.8)', borderDash: [2, 3] };
    if (lo !== null && lo > 0) datasets.push({ ...band, label: 'Target range', data: flat(lo), fill: false });
    if (hi !== null) {
      datasets.push({ ...band, label: lo ? '' : 'Ceiling', data: flat(hi),
        backgroundColor: 'rgba(245,158,11,.12)', fill: lo ? '-1' : false });
    }

    if (charts.blood) charts.blood.destroy();
    charts.blood = new Chart($('bloodChart'), {
      type: 'line',
      data: { datasets },
      options: {
        responsive: true,
        maintainAspectRatio: false,
        animation: false,
        interaction: { mode: 'nearest', axis: 'x', intersect: false },
        plugins: {
          legend: { display: true, labels: { boxWidth: 24, boxHeight: 0, filter: item => item.text !== '' } },
          tooltip: {
            filter: item => item.datasetIndex < 2,
            callbacks: {
              title: items => (items.length ? fmtWhen(now + items[0].parsed.x * H) : ''),
              label: item => `${item.parsed.y.toFixed(1)} ng/mL`
            }
          }
        },
        scales: {
          x: {
            type: 'linear', min: -pastH, max: futureH,
            ticks: {
              stepSize: pastH / 4,
              callback: v => (v === 0 ? 'now' : fmtTime(now + v * H))
            }
          },
          y: { beginAtZero: true, suggestedMax: 5, title: { display: true, text: 'ng/mL' } }
        }
      }
    });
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
    if (log.label) meta.unshift(escapeHtml(typeLabel(log.type)));
    if (log.mood) meta.push(escapeHtml(log.mood));
    const id = escapeHtml(log.id);
    return `<div class="log-item">
      ${productMark(log.type)}
      <div class="log-copy">
        <strong>${escapeHtml(log.label || typeLabel(log.type))}</strong> × ${Number(log.quantity) || 1} · ~${formatMg(log.estimatedMg)} mg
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

  // Spoken summaries of the four stats charts, from the same numbers they plot.
  function describeStatsCharts(s) {
    const day = ms => new Date(ms).toLocaleDateString([], { month: 'short', day: 'numeric' });
    const span = `${day(s.dayStarts[0])} to ${day(s.dayStarts[s.dayStarts.length - 1])}`;
    const ceiling = num(settings.zoneMax);

    const usedPeaks = s.peaks.filter(v => v > 0);
    const highestPeak = usedPeaks.length ? Math.max(...usedPeaks) : 0;
    describeChart('peakChart', [
      `Line chart of the highest estimated blood nicotine level on each of the last 30 days, ${span}.`,
      usedPeaks.length
        ? `Average ${(usedPeaks.reduce((a, b) => a + b, 0) / usedPeaks.length).toFixed(1)} ng per mL on the ${usedPeaks.length} days with use,`
          + ` highest ${highestPeak.toFixed(1)} ng per mL on ${day(s.dayStarts[s.peaks.indexOf(highestPeak)])}.`
        : 'No use logged in this period, so the line stays at zero.',
      ceiling !== null ? `Your ceiling of ${ceiling} ng per mL is drawn across the chart.` : ''
    ]);

    const usedDays = s.data.filter(v => v > 0);
    const highestDay = usedDays.length ? Math.max(...usedDays) : 0;
    describeChart('trendChart', [
      `Bar chart of the estimated nicotine absorbed on each of the last 30 days, ${span}.`,
      usedDays.length
        ? `${formatMg(s.data.reduce((a, b) => a + b, 0))} mg in total, averaging ${formatMg(usedDays.reduce((a, b) => a + b, 0) / usedDays.length)} mg`
          + ` on the ${usedDays.length} days with use, most on ${day(s.dayStarts[s.data.indexOf(highestDay)])} with ${formatMg(highestDay)} mg.`
        : 'No use logged in this period, so every bar is zero.'
    ]);

    const perDay = s.pattern.byHour.map(v => v / 30);
    const busiest = perDay.indexOf(Math.max(...perDay));
    const hourName = h => `${String(h).padStart(2, '0')}:00`;
    describeChart('hourChart', [
      'Bar chart of the estimated nicotine absorbed by hour of the day, averaged over the last 30 days.',
      s.pattern.count
        ? `Busiest hour ${hourName(busiest)} with ${formatMg(perDay[busiest])} mg a day, from ${s.pattern.count} entries.`
        : 'No entries in this period, so every bar is zero.'
    ]);

    const typeTotal = s.typeKeys.reduce((sum, t) => sum + s.byType[t], 0);
    describeChart('typeChart', [
      'Doughnut chart of the estimated nicotine absorbed by product type over the last 30 days.',
      typeTotal > 0
        ? s.typeKeys.map(t => `${typeLabel(t)} ${Math.round(s.byType[t] / typeTotal * 100)} percent,`
            + ` ${formatMg(s.byType[t])} mg`).join('. ') + '.'
        : 'No entries in this period.'
    ]);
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
    const data = keys.map(k => Math.round((byDay[k] || 0) * 1000) / 1000);
    const inRange = logs.filter(l => C.dayKey(l.timestamp) >= keys[0] && C.dayKey(l.timestamp) <= keys[29]);

    const byType = {};
    inRange.forEach(l => {
      const t = C.PRODUCTS[l.type] ? l.type : 'other';
      byType[t] = (byType[t] || 0) + (Number(l.estimatedMg) || 0);
    });
    const typeKeys = Object.keys(byType).sort((a, b) => byType[b] - byType[a]);

    const p = profile();
    const dayStarts = keys.map((k, i) => {
      const d = C.startOfDay(Date.now());
      d.setDate(d.getDate() - (29 - i));
      return d.getTime();
    });
    const allDoses = C.toDoses(logs.filter(l => Date.parse(l.timestamp) > dayStarts[0] - 3 * 86400000));
    const peaks = C.dailyPeaks(allDoses, dayStarts, p).map(v => Math.round(v * 10) / 10);

    const pattern = C.dosingPattern(inRange, p);

    describeStatsCharts({ dayStarts, data, peaks, pattern, byType, typeKeys });

    if (window.Chart) {
      if (charts.peak) charts.peak.destroy();
      const peakSets = [{ label: 'Peak ng/mL', data: peaks, borderColor: accent(),
        backgroundColor: accentFill(), fill: true, pointRadius: 2, borderWidth: 2, tension: 0.2 }];
      const ceiling = num(settings.zoneMax);
      if (ceiling !== null) {
        peakSets.push({ label: 'Your ceiling', data: keys.map(() => ceiling), borderColor: 'rgba(245,158,11,.9)',
          borderDash: [4, 3], borderWidth: 1, pointRadius: 0, fill: false });
      }
      charts.peak = new Chart($('peakChart'), {
        type: 'line',
        data: { labels: keys.map(k => k.slice(5)), datasets: peakSets },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          plugins: { legend: { display: ceiling !== null } },
          scales: { y: { beginAtZero: true, title: { display: true, text: 'ng/mL' } } }
        }
      });

      if (charts.hour) charts.hour.destroy();
      charts.hour = new Chart($('hourChart'), {
        type: 'bar',
        data: {
          labels: pattern.byHour.map((_, h) => String(h).padStart(2, '0')),
          datasets: [{ label: 'Avg mg per day', data: pattern.byHour.map(v => Math.round(v / 30 * 1000) / 1000),
            backgroundColor: accent(), borderRadius: 3 }]
        },
        options: {
          responsive: true,
          maintainAspectRatio: false,
          plugins: { legend: { display: false } },
          scales: {
            x: { title: { display: true, text: 'Hour of day' } },
            y: { beginAtZero: true, title: { display: true, text: 'mg/day' } }
          }
        }
      });

      if (charts.trend) charts.trend.destroy();
      charts.trend = new Chart($('trendChart'), {
        type: 'bar',
        data: {
          labels: keys.map(k => k.slice(5)),
          datasets: [{ label: 'Est. mg absorbed', data, backgroundColor: accent(), borderRadius: 4 }]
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
            data: typeKeys.map(t => Math.round(byType[t] * 1000) / 1000),
            backgroundColor: [accent(), '#f59e0b', '#6366f1', '#ec4899', '#0ea5e9', '#94a3b8'],
            borderWidth: 0
          }]
        },
        options: { responsive: true, maintainAspectRatio: false }
      });
    }

    const total30 = data.reduce((a, b) => a + b, 0);
    const daysWithUse = data.filter(v => v > 0).length;
    const cravings = inRange.map(l => Number(l.craving)).filter(v => v > 0);
    const avgCraving = cravings.length ? cravings.reduce((a, b) => a + b, 0) / cravings.length : null;
    const activePeaks = peaks.filter(v => v > 0);
    const spend = inRange.reduce((sum, l) => sum + (Number(l.cost) || 0), 0);
    const lo = num(settings.zoneMin) || 0;
    const hi = num(settings.zoneMax) === null ? Infinity : num(settings.zoneMax);
    const items = [];
    if (activePeaks.length) {
      items.push(`Average daily peak: ${(activePeaks.reduce((a, b) => a + b, 0) / activePeaks.length).toFixed(1)} ng/mL; highest: ${Math.max(...activePeaks).toFixed(1)} ng/mL`);
    }
    if (lo > 0 || hi !== Infinity) {
      const now = Date.now();
      const tir = C.timeInRange(allDoses, now - 7 * 86400000, now, lo, hi, p, 10);
      items.push(`Time in target range, last 7 days: ${fmtDuration(tir.inRange / 7)} per day`
        + (hi !== Infinity ? `; above ceiling ${fmtDuration(tir.above / 7)} per day` : ''));
    }
    if (pattern.medianGapMin !== null) items.push(`Typical gap between doses: ${fmtDuration(pattern.medianGapMin)}`);
    if (pattern.avgLevelAtDose !== null) {
      items.push(`Average level when you dose: ${pattern.avgLevelAtDose.toFixed(1)} ng/mL`);
    }
    if (spend > 0) items.push(`Spent on logged products, last 30 days: ${spend.toFixed(2)}`);
    items.push(
      `Average ~${formatMg(total30 / 30)} mg/day over the last 30 days`,
      `Days with any nicotine: ${daysWithUse} of 30`,
      `Most used product type: ${typeKeys.length ? typeLabel(typeKeys[0]) : '—'}`,
      `Highest single day: ${formatMg(Math.max(...data, 0))} mg`,
      `Average craving when logging: ${avgCraving === null ? '—' : avgCraving.toFixed(1) + '/10'}`,
      `Total entries: ${logs.length}`
    );
    $('insights').innerHTML = items.map(i => `<li>${escapeHtml(i)}</li>`).join('');
  }

  // ---- Settings ----------------------------------------------------------

  function fillSettingsForm() {
    $('dailyGoal').value = settings.dailyGoal === null || settings.dailyGoal === undefined ? '' : settings.dailyGoal;
    $('trackStreak').checked = settings.trackStreak !== false;
    const unit = settings.weightUnit === 'lb' ? 'lb' : 'kg';
    $('weightUnit').value = unit;
    // Show the stored kilograms in the selected unit; the first value is the last unit's field value.
    const shown = C.displayWeight(settings.weightKg, unit);
    $('weight').value = shown === null ? '' : shown;
    $('weight').min = unit === 'lb' ? 44 : 20; // 20 kg, expressed in the selected unit
    lastWeightUnit = unit;
    $('halfLife').value = settings.halfLifeH || '';
    $('showCotinine').checked = settings.showCotinine !== false;
    $('alerts').checked = !!settings.alerts;
    $('zoneMin').value = num(settings.zoneMin) === null ? '' : settings.zoneMin;
    $('zoneMax').value = num(settings.zoneMax) === null ? '' : settings.zoneMax;
    $('bedtime').value = settings.bedtime || '';
    $('sleepLimit').value = num(settings.sleepLimit) === null ? '' : settings.sleepLimit;
  }

  // Keep the entered number correct as the unit toggles: convert the current field
  // value from the unit it was shown in to the newly selected one.
  function onWeightUnitChange() {
    const unit = $('weightUnit').value === 'lb' ? 'lb' : 'kg';
    const kg = C.weightKgFromDisplay($('weight').value, lastWeightUnit);
    const shown = C.displayWeight(kg, unit);
    $('weight').value = shown === null ? '' : shown;
    $('weight').min = unit === 'lb' ? 44 : 20;
    lastWeightUnit = unit;
  }

  function saveSettings() {
    const goal = parseFloat($('dailyGoal').value);
    const unit = $('weightUnit').value;
    const weightKg = C.weightKgFromDisplay($('weight').value, unit);
    const halfLife = parseFloat($('halfLife').value);

    if (weightKg !== null && (weightKg < 20 || weightKg > 400)) {
      toast('Please enter a realistic body weight');
      return;
    }
    if (isFinite(halfLife) && (halfLife < 0.5 || halfLife > 6)) {
      toast('Half-life should be between 0.5 and 6 hours');
      return;
    }
    const zoneMin = parseFloat($('zoneMin').value);
    const zoneMax = parseFloat($('zoneMax').value);
    const sleepLimit = parseFloat($('sleepLimit').value);
    if (zoneMin > 0 && zoneMax > 0 && zoneMax <= zoneMin) {
      toast('The range ceiling must be higher than the floor');
      return;
    }
    settings.zoneMin = zoneMin > 0 ? zoneMin : null;
    settings.zoneMax = zoneMax > 0 ? zoneMax : null;
    settings.bedtime = $('bedtime').value || '';
    settings.sleepLimit = sleepLimit > 0 ? sleepLimit : null;
    settings.dailyGoal = isFinite(goal) && goal >= 0 ? goal : null;
    settings.trackStreak = $('trackStreak').checked;
    settings.weightKg = weightKg;
    settings.weightUnit = unit;
    settings.halfLifeH = isFinite(halfLife) ? halfLife : null;
    settings.showCotinine = $('showCotinine').checked;
    settings.alerts = $('alerts').checked;
    if (settings.alerts && 'Notification' in window && Notification.permission === 'default') {
      Promise.resolve(Notification.requestPermission())
        .then(perm => { if (perm === 'granted') publishScheduledAlerts(); })
        .catch(() => {});
    }
    saveSettingsStorage();
    renderAll();
    toast('Settings saved');
  }

  // ---- Saved products ---------------------------------------------------

  function setupPresets() {
    const updateMg = () => {
      const type = $('presetType').value;
      $('presetStrengthHint').textContent = C.PRODUCTS[type].strengthHint;
      $('presetMg').value = C.estimateAbsorbedMg(type, 1, parseFloat($('presetStrength').value));
    };
    $('presetType').addEventListener('change', updateMg);
    $('presetStrength').addEventListener('input', updateMg);
    $('presetForm').addEventListener('submit', e => {
      e.preventDefault();
      const name = $('presetName').value.trim().slice(0, 40);
      const mg = parseFloat($('presetMg').value);
      if (!name || !(mg > 0)) { toast('Enter a name and an absorbed amount'); return; }
      const price = parseFloat($('presetPrice').value);
      settings.presets.push({
        id: C.newId(),
        name,
        type: $('presetType').value,
        strength: parseFloat($('presetStrength').value) || null,
        mg,
        price: price > 0 ? price : null
      });
      saveSettingsStorage();
      $('presetForm').reset();
      updateMg();
      renderPresets();
      toast('Product added');
    });
    updateMg();
    renderPresets();

    C.CATALOG.forEach((c, i) => {
      const opt = document.createElement('option');
      opt.value = String(i);
      opt.textContent = `${c.name} (~${C.estimateAbsorbedMg(c.type, 1, c.strength)} mg absorbed)`;
      $('catalogSelect').appendChild(opt);
    });
    $('catalogSelect').addEventListener('change', () => {
      const c = C.CATALOG[Number($('catalogSelect').value)];
      $('catalogSelect').value = '';
      if (!c) return;
      if (settings.presets.some(p => p.name === c.name)) { toast('Already in your products'); return; }
      settings.presets.push({ id: C.newId(), name: c.name, type: c.type, strength: c.strength,
        mg: C.estimateAbsorbedMg(c.type, 1, c.strength), price: null });
      saveSettingsStorage();
      renderPresets();
      toast(c.name + ' added');
    });
  }

  // ---- Calibration -------------------------------------------------------

  function renderCalibration() {
    $('calClear').hidden = !settings.scale;
    $('calStatus').textContent = settings.scale
      ? `Calibrated: estimates are multiplied by ${settings.scale}.`
      : 'Not calibrated — estimates use population averages.';
  }

  function calibrate() {
    const t = new Date($('calTime').value).getTime();
    if (!isFinite(t) || t > Date.now()) { toast('Enter when the sample was taken'); return; }
    const res = C.calibrationFromCotinine(C.toDoses(logs), t, parseFloat($('calValue').value), profile());
    if (res.error) { toast(res.error); return; }
    settings.scale = res.factor === 1 ? null : res.factor;
    saveSettingsStorage();
    renderCalibration();
    renderAll();
    toast(`Calibrated: model said ${Math.round(res.modelled)} ng/mL, factor ×${res.factor}`);
  }

  function renderPresets() {
    $('presetList').innerHTML = settings.presets.length
      ? settings.presets.map(p => `<div class="log-item">
          ${productMark(p.type)}
          <div class="log-copy"><strong>${escapeHtml(p.name)}</strong>
            <div class="meta">${escapeHtml(typeLabel(p.type))} · ~${Number(p.mg)} mg absorbed${p.price ? ' · ' + Number(p.price).toFixed(2) + ' each' : ''}</div>
          </div>
          <div class="actions"><button data-action="delete-preset" data-id="${escapeHtml(p.id)}">Remove</button></div>
        </div>`).join('')
      : '<p class="small">No saved products yet.</p>';
  }

  function deletePreset(id) {
    settings.presets = settings.presets.filter(p => p.id !== id);
    saveSettingsStorage();
    renderPresets();
  }

  // ---- Data --------------------------------------------------------------

  function download(name, text, type) {
    const url = URL.createObjectURL(new Blob([text], { type }));
    const a = document.createElement('a');
    a.href = url;
    a.download = name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function exportBackup() {
    const data = { app: 'nicotrack', version: BACKUP_VERSION, exportedAt: new Date().toISOString(), settings, logs };
    download(`nicotrack-backup-${C.dayKey(Date.now())}.json`, JSON.stringify(data, null, 2), 'application/json');
  }

  function importBackup(e) {
    const file = e.target.files && e.target.files[0];
    e.target.value = '';
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      let data;
      try { data = JSON.parse(reader.result); } catch (err) { data = null; }
      if (!data || data.app !== 'nicotrack' || !Array.isArray(data.logs)) {
        toast('That is not a NicoTrack backup file');
        return;
      }
      if (!confirm('Restore this backup? Entries are merged; settings and saved products are replaced.')) return;
      // Entries go through the same validation as CSV import.
      const added = C.mergeLogs(logs, C.fromCSV(C.toCSV(data.logs)));
      if (data.settings && typeof data.settings === 'object') {
        settings = C.sanitizeSettings(data.settings);
        settings.presets = (Array.isArray(data.settings.presets) ? data.settings.presets : [])
          .filter(p => p && typeof p.name === 'string' && C.PRODUCTS[p.type] && Number(p.mg) > 0)
          .map(p => ({ id: C.newId(), name: p.name.slice(0, 40), type: p.type,
            strength: Number(p.strength) || null, mg: Number(p.mg), price: Number(p.price) || null }));
        if (!CHART_FUTURE_H[settings.chartHours]) settings.chartHours = 12;
        saveSettingsStorage();
      }
      saveLogs();
      fillSettingsForm();
      renderPresets();
      renderCalibration();
      renderAll();
      toast(`Backup restored: ${added} new entr${added === 1 ? 'y' : 'ies'}`);
    };
    reader.onerror = () => toast('Could not read that file');
    reader.readAsText(file);
  }

  function printReport() {
    // Show the dashboard, history and stats together so the charts have a size, then print.
    document.body.classList.add('printing');
    applyChartTheme();
    renderAll();
    renderCharts();
    const done = () => {
      document.body.classList.remove('printing');
      window.removeEventListener('afterprint', done);
      applyChartTheme();
      renderAll();
    };
    window.addEventListener('afterprint', done);
    setTimeout(() => window.print(), 300);
  }


  function exportCSV() {
    if (logs.length === 0) { toast('No data to export'); return; }
    const sorted = logs.slice().sort((a, b) => Date.parse(a.timestamp) - Date.parse(b.timestamp));
    download(`nicotrack-export-${C.dayKey(Date.now())}.csv`, C.toCSV(sorted), 'text/csv');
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
    settings = { ...DEFAULT_SETTINGS, presets: [] };
    localStorage.removeItem(STORAGE_KEY);
    localStorage.removeItem(SETTINGS_KEY);
    fillSettingsForm();
    renderPresets();
    renderCalibration();
    resetForm();
    renderAll();
    toast('All data cleared');
  }
})();
