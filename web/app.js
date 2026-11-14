// NicoTrack — client-side nicotine tracker
// All data in localStorage. Estimates are rough averages only.

const STORAGE_KEY = 'nicotrack_logs_v1';
const SETTINGS_KEY = 'nicotrack_settings_v1';

const PRODUCT_DEFAULTS = {
  cigarette: { unit: 'sticks', estPerUnit: 1.2 },
  vape: { unit: 'sessions / puffs', estPerUnit: 1.0 },
  pouch: { unit: 'pouches', estPerUnit: 2.0 },
  gum: { unit: 'pieces', estPerUnit: 1.2 },
  patch: { unit: 'patches', estPerUnit: 10 },
  other: { unit: 'units', estPerUnit: 1.0 }
};

let logs = [];
let settings = { dailyGoal: null, trackStreak: true };
let charts = {};

// Init
document.addEventListener('DOMContentLoaded', () => {
  loadData();
  setupTabs();
  setupForm();
  setupQuickLog();
  setDefaultTime();
  renderAll();
  // PWA
  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('sw.js').catch(() => {});
  }
});

function loadData() {
  try {
    logs = JSON.parse(localStorage.getItem(STORAGE_KEY) || '[]');
    settings = { ...settings, ...JSON.parse(localStorage.getItem(SETTINGS_KEY) || '{}') };
  } catch (e) {
    logs = [];
  }
  if (settings.dailyGoal !== null && settings.dailyGoal !== undefined) {
    document.getElementById('dailyGoal').value = settings.dailyGoal;
  }
  document.getElementById('trackStreak').checked = settings.trackStreak !== false;
}

function saveLogs() {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(logs));
}
function saveSettingsStorage() {
  localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
}

function setupTabs() {
  document.querySelectorAll('.tab').forEach(btn => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });
}
function switchTab(name) {
  document.querySelectorAll('.tab').forEach(t => t.classList.toggle('active', t.dataset.tab === name));
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('active', p.id === name));
  if (name === 'stats') renderCharts();
  if (name === 'history') renderHistory();
}

function setDefaultTime() {
  const now = new Date();
  now.setMinutes(now.getMinutes() - now.getTimezoneOffset());
  document.getElementById('logTime').value = now.toISOString().slice(0, 16);
}

function setupForm() {
  const typeSel = document.getElementById('productType');
  const qty = document.getElementById('quantity');
  const strength = document.getElementById('strength');
  const est = document.getElementById('estimatedMg');
  const craving = document.getElementById('craving');

  function updateEstimate() {
    const type = typeSel.value;
    const q = parseFloat(qty.value) || 1;
    const s = parseFloat(strength.value);
    let mg = PRODUCT_DEFAULTS[type].estPerUnit * q;
    if (type === 'pouch' && s > 0) {
      // rough: ~30-50% of labeled for typical use, but use ~0.5 * strength as ballpark
      mg = s * 0.45 * q;
    }
    if (type === 'gum' && s > 0) mg = Math.min(s * 0.6, s) * q;
    est.value = Math.round(mg * 10) / 10;
  }

  typeSel.addEventListener('change', () => {
    document.getElementById('quantityHint').textContent = PRODUCT_DEFAULTS[typeSel.value].unit;
    updateEstimate();
  });
  qty.addEventListener('input', updateEstimate);
  strength.addEventListener('input', updateEstimate);
  craving.addEventListener('input', () => {
    document.getElementById('cravingVal').textContent = craving.value;
  });

  document.getElementById('logForm').addEventListener('submit', e => {
    e.preventDefault();
    const entry = {
      id: Date.now().toString(36) + Math.random().toString(36).slice(2, 6),
      type: typeSel.value,
      quantity: parseFloat(qty.value),
      strength: parseFloat(strength.value) || null,
      estimatedMg: parseFloat(est.value) || 0,
      craving: parseInt(craving.value),
      mood: document.getElementById('mood').value,
      notes: document.getElementById('notes').value.trim(),
      timestamp: new Date(document.getElementById('logTime').value).toISOString()
    };
    logs.push(entry);
    saveLogs();
    document.getElementById('logForm').reset();
    setDefaultTime();
    craving.value = 5;
    document.getElementById('cravingVal').textContent = '5';
    updateEstimate();
    renderAll();
    switchTab('dashboard');
    alert('Entry saved');
  });

  updateEstimate();
}

// Quick log
let quickType = 'cigarette';
function setupQuickLog() {
  const container = document.getElementById('quickProducts');
  Object.keys(PRODUCT_DEFAULTS).forEach(type => {
    const btn = document.createElement('button');
    btn.textContent = type.charAt(0).toUpperCase() + type.slice(1);
    btn.dataset.type = type;
    btn.onclick = () => {
      quickType = type;
      container.querySelectorAll('button').forEach(b => b.classList.remove('selected'));
      btn.classList.add('selected');
    };
    if (type === 'cigarette') btn.classList.add('selected');
    container.appendChild(btn);
  });
}
function openQuickLog() { document.getElementById('quickModal').classList.add('show'); }
function closeQuickLog() { document.getElementById('quickModal').classList.remove('show'); }
function saveQuickLog() {
  const qty = parseFloat(document.getElementById('quickQty').value) || 1;
  const craving = parseInt(document.getElementById('quickCraving').value);
  const est = PRODUCT_DEFAULTS[quickType].estPerUnit * qty;
  const entry = {
    id: Date.now().toString(36) + Math.random().toString(36).slice(2, 6),
    type: quickType,
    quantity: qty,
    strength: null,
    estimatedMg: Math.round(est * 10) / 10,
    craving,
    mood: '',
    notes: '',
    timestamp: new Date().toISOString()
  };
  logs.push(entry);
  saveLogs();
  closeQuickLog();
  document.getElementById('quickQty').value = 1;
  renderAll();
}

// Rendering
function renderAll() {
  renderDashboard();
  renderHistory();
  if (document.getElementById('stats').classList.contains('active')) renderCharts();
}

function getTodayLogs() {
  const today = new Date().toDateString();
  return logs.filter(l => new Date(l.timestamp).toDateString() === today);
}

function renderDashboard() {
  const todayLogs = getTodayLogs();
  const totalMg = todayLogs.reduce((s, l) => s + (l.estimatedMg || 0), 0);
  document.getElementById('todayMg').textContent = totalMg.toFixed(1) + ' mg';
  document.getElementById('todayCount').textContent = todayLogs.length;

  // Streak
  const streak = calculateStreak();
  document.getElementById('streak').textContent = streak + ' day' + (streak !== 1 ? 's' : '');

  // Goal
  const goalEl = document.getElementById('goalDisplay');
  const progressWrap = document.getElementById('goalProgress');
  if (settings.dailyGoal != null && settings.dailyGoal !== '') {
    const goal = parseFloat(settings.dailyGoal);
    goalEl.textContent = goal + ' mg';
    progressWrap.style.display = 'block';
    const pct = Math.min(100, (totalMg / Math.max(goal, 0.1)) * 100);
    document.getElementById('goalBar').style.width = pct + '%';
    document.getElementById('goalText').textContent = `${totalMg.toFixed(1)} / ${goal} mg (${pct.toFixed(0)}%)`;
    document.getElementById('goalBar').style.background = pct > 100 ? '#dc2626' : '#0f766e';
  } else {
    goalEl.textContent = 'Not set';
    progressWrap.style.display = 'none';
  }

  // Today list
  const list = document.getElementById('todayList');
  if (todayLogs.length === 0) {
    list.innerHTML = '<p class="small">No entries yet today. Tap Quick Log to start.</p>';
  } else {
    list.innerHTML = todayLogs.slice().reverse().map(renderLogItem).join('');
  }
}

function renderLogItem(log) {
  const time = new Date(log.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  const typeLabel = log.type.charAt(0).toUpperCase() + log.type.slice(1);
  return `<div class="log-item">
    <div>
      <strong>${typeLabel}</strong> × ${log.quantity} · ~${log.estimatedMg} mg
      <div class="meta">${time}${log.craving ? ' · craving ' + log.craving + '/10' : ''}${log.mood ? ' · ' + log.mood : ''}${log.notes ? '<br>' + escapeHtml(log.notes) : ''}</div>
    </div>
    <div class="actions"><button onclick="deleteLog('${log.id}')">Delete</button></div>
  </div>`;
}

function escapeHtml(s) {
  return s.replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
}

function renderHistory() {
  const days = parseInt(document.getElementById('filterDays').value);
  const cutoff = days === 9999 || isNaN(days) ? 0 : Date.now() - days * 86400000;
  const filtered = logs.filter(l => new Date(l.timestamp).getTime() >= cutoff)
    .sort((a, b) => new Date(b.timestamp) - new Date(a.timestamp));
  const list = document.getElementById('historyList');
  list.innerHTML = filtered.length
    ? filtered.map(renderLogItem).join('')
    : '<p class="small">No entries in this period.</p>';
}

document.getElementById('filterDays').addEventListener('change', renderHistory);

function calculateStreak() {
  if (!settings.trackStreak || settings.dailyGoal == null) return 0;
  const goal = parseFloat(settings.dailyGoal);
  const byDay = {};
  logs.forEach(l => {
    const d = new Date(l.timestamp).toDateString();
    byDay[d] = (byDay[d] || 0) + (l.estimatedMg || 0);
  });
  let streak = 0;
  let date = new Date();
  // check today
  const todayStr = date.toDateString();
  if ((byDay[todayStr] || 0) > goal) return 0;
  // go backwards
  while (true) {
    const ds = date.toDateString();
    if ((byDay[ds] || 0) <= goal) {
      streak++;
      date.setDate(date.getDate() - 1);
    } else break;
    if (streak > 365) break;
  }
  return streak;
}

function renderCharts() {
  const last30 = logs.filter(l => Date.now() - new Date(l.timestamp).getTime() < 30 * 86400000);
  const byDate = {};
  last30.forEach(l => {
    const d = new Date(l.timestamp).toISOString().slice(0, 10);
    byDate[d] = (byDate[d] || 0) + (l.estimatedMg || 0);
  });
  const labels = [];
  const data = [];
  for (let i = 29; i >= 0; i--) {
    const d = new Date();
    d.setDate(d.getDate() - i);
    const key = d.toISOString().slice(0, 10);
    labels.push(key.slice(5));
    data.push(byDate[key] || 0);
  }

  if (charts.trend) charts.trend.destroy();
  charts.trend = new Chart(document.getElementById('trendChart'), {
    type: 'bar',
    data: {
      labels,
      datasets: [{
        label: 'Est. mg absorbed',
        data,
        backgroundColor: '#0f766e',
        borderRadius: 4
      }]
    },
    options: {
      responsive: true,
      plugins: { legend: { display: false } },
      scales: { y: { beginAtZero: true } }
    }
  });

  // By type
  const byType = {};
  last30.forEach(l => {
    byType[l.type] = (byType[l.type] || 0) + (l.estimatedMg || 0);
  });
  const typeLabels = Object.keys(byType);
  const typeData = typeLabels.map(t => byType[t]);

  if (charts.type) charts.type.destroy();
  charts.type = new Chart(document.getElementById('typeChart'), {
    type: 'doughnut',
    data: {
      labels: typeLabels.map(t => t.charAt(0).toUpperCase() + t.slice(1)),
      datasets: [{
        data: typeData,
        backgroundColor: ['#0f766e', '#14b8a6', '#5eead4', '#99f6e4', '#ccfbf1', '#f0fdfa']
      }]
    },
    options: { responsive: true }
  });

  // Insights
  const insights = document.getElementById('insights');
  const total30 = data.reduce((a, b) => a + b, 0);
  const avg = total30 / 30;
  const topType = typeLabels.sort((a, b) => byType[b] - byType[a])[0];
  insights.innerHTML = `
    <li>Average ~${avg.toFixed(1)} mg/day over the last 30 days</li>
    <li>Most used product type: ${topType ? topType.charAt(0).toUpperCase() + topType.slice(1) : '—'}</li>
    <li>Total entries: ${logs.length}</li>
    <li>Highest single day: ${Math.max(...data, 0).toFixed(1)} mg</li>
  `;
}

function deleteLog(id) {
  if (!confirm('Delete this entry?')) return;
  logs = logs.filter(l => l.id !== id);
  saveLogs();
  renderAll();
}

function saveSettings() {
  const g = document.getElementById('dailyGoal').value;
  settings.dailyGoal = g === '' ? null : parseFloat(g);
  settings.trackStreak = document.getElementById('trackStreak').checked;
  saveSettingsStorage();
  renderAll();
  alert('Settings saved');
}

function exportCSV() {
  if (logs.length === 0) { alert('No data to export'); return; }
  const headers = ['timestamp','type','quantity','strength_mg','estimated_mg','craving','mood','notes'];
  const rows = logs.map(l => [
    l.timestamp,
    l.type,
    l.quantity,
    l.strength || '',
    l.estimatedMg,
    l.craving || '',
    l.mood || '',
    '"' + (l.notes || '').replace(/"/g, '""') + '"'
  ].join(','));
  const csv = [headers.join(','), ...rows].join('\n');
  const blob = new Blob([csv], { type: 'text/csv' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = 'nicotrack-export.csv';
  a.click();
  URL.revokeObjectURL(url);
}

function clearData() {
  if (!confirm('This will permanently delete all logs and settings on this device. Continue?')) return;
  logs = [];
  settings = { dailyGoal: null, trackStreak: true };
  localStorage.removeItem(STORAGE_KEY);
  localStorage.removeItem(SETTINGS_KEY);
  document.getElementById('dailyGoal').value = '';
  document.getElementById('trackStreak').checked = true;
  renderAll();
  alert('All data cleared');
}

// Make functions global for onclick
window.openQuickLog = openQuickLog;
window.closeQuickLog = closeQuickLog;
window.saveQuickLog = saveQuickLog;
window.deleteLog = deleteLog;
window.saveSettings = saveSettings;
window.exportCSV = exportCSV;
window.clearData = clearData;
window.switchTab = switchTab;