// NicoTrack core — pharmacokinetic model and data helpers.
// No DOM access, so it runs in the browser (window.NicoCore) and in Node (tests).
//
// Model: one-compartment, first-order elimination. Each logged dose is the
// estimated *absorbed* nicotine in mg. Inhaled and oral products enter with
// first-order absorption; patches enter at a constant rate over the wear time.
// Contributions from all doses are summed (superposition).
// These are population averages. Real levels vary several-fold between people.

(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.NicoCore = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  const MIN = 60000;
  const LN2 = Math.LN2;
  const LB_PER_KG = 2.20462;

  // Nicotine: volume of distribution ~2.6 L/kg, elimination half-life ~2 h.
  const NIC_VD_L_PER_KG = 2.6;
  const DEFAULT_WEIGHT_KG = 70;
  const DEFAULT_HALF_LIFE_H = 2;

  // Cotinine: ~72% of nicotine is converted, half-life ~16 h, Vd ~0.88 L/kg.
  const COT_FRACTION = 0.72;
  const COT_MW_RATIO = 176.22 / 162.23;
  const COT_VD_L_PER_KG = 0.88;
  const COT_HALF_LIFE_MIN = 16 * 60;

  const DEFAULT_PATCH_HOURS = 24;
  const CLEAR_THRESHOLD_NG_ML = 1;

  // absorbHalfMin: absorption half-life in minutes (null = constant-rate patch).
  const PRODUCTS = {
    cigarette: { label: 'Cigarette', unit: 'cigarettes', estPerUnit: 1.2, absorbHalfMin: 2,
      strengthHint: 'Nicotine yield per cigarette in mg, if known' },
    // One entry is one puff. estPerUnit is a 50 mg/mL salt puff when strength is unknown.
    vape: { label: 'Vape', unit: 'puffs', estPerUnit: 0.1, absorbHalfMin: 2.5,
      strengthHint: 'Liquid strength in mg/mL' },
    pouch: { label: 'Pouch', unit: 'pouches', estPerUnit: 2.0, absorbHalfMin: 12,
      strengthHint: 'Labelled mg per pouch' },
    gum: { label: 'Gum / Lozenge', unit: 'pieces', estPerUnit: 1.2, absorbHalfMin: 10,
      strengthHint: 'Labelled mg per piece' },
    patch: { label: 'Patch', unit: 'patches', estPerUnit: 14, absorbHalfMin: null,
      strengthHint: 'Labelled mg per patch (for example 21, 14 or 7)' },
    other: { label: 'Other', unit: 'units', estPerUnit: 1.0, absorbHalfMin: 5,
      strengthHint: 'Not used — enter the estimate directly' }
  };

  // Common products for quick setup. Strengths are label values; check your pack.
  const CATALOG = [
    { name: 'Zyn 3 mg', type: 'pouch', strength: 3 },
    { name: 'Zyn 6 mg', type: 'pouch', strength: 6 },
    { name: 'Velo 2 mg', type: 'pouch', strength: 2 },
    { name: 'Velo 4 mg', type: 'pouch', strength: 4 },
    { name: 'Velo 7 mg', type: 'pouch', strength: 7 },
    { name: 'on! 2 mg', type: 'pouch', strength: 2 },
    { name: 'on! 4 mg', type: 'pouch', strength: 4 },
    { name: 'on! 8 mg', type: 'pouch', strength: 8 },
    { name: 'Rogue 3 mg', type: 'pouch', strength: 3 },
    { name: 'Rogue 6 mg', type: 'pouch', strength: 6 },
    { name: 'Nicotine gum 2 mg', type: 'gum', strength: 2 },
    { name: 'Nicotine gum 4 mg', type: 'gum', strength: 4 },
    { name: 'Nicotine lozenge 2 mg', type: 'gum', strength: 2 },
    { name: 'Nicotine lozenge 4 mg', type: 'gum', strength: 4 },
    { name: 'Patch 7 mg', type: 'patch', strength: 7 },
    { name: 'Patch 14 mg', type: 'patch', strength: 14 },
    { name: 'Patch 21 mg', type: 'patch', strength: 21 },
    { name: 'Vape 20 mg/mL (salt)', type: 'vape', strength: 20 },
    { name: 'Vape 50 mg/mL (salt)', type: 'vape', strength: 50 },
    { name: 'Vape 3 mg/mL (freebase)', type: 'vape', strength: 3 },
    { name: 'Vape 6 mg/mL (freebase)', type: 'vape', strength: 6 },
    { name: 'Cigarette (regular)', type: 'cigarette', strength: null },
    { name: 'Cigar / cigarillo (not inhaled)', type: 'other', strength: null }
  ];

  function round1(n) { return Math.round(n * 10) / 10; }
  function round3(n) { return Math.round(n * 1000) / 1000; }

  // Rough absorbed nicotine (mg) for a log entry.
  function estimateAbsorbedMg(type, quantity, strength) {
    const p = PRODUCTS[type] || PRODUCTS.other;
    const q = quantity > 0 ? quantity : 1;
    const s = strength > 0 ? strength : 0;
    let perUnit = p.estPerUnit;
    if (s) {
      if (type === 'cigarette') perUnit = s;          // yield is roughly what is absorbed
      else if (type === 'vape') perUnit = s * 0.002;  // one puff: ~0.004 mL aerosol, ~50% absorbed
      else if (type === 'pouch') perUnit = s * 0.45;  // roughly half of labelled content
      else if (type === 'gum') perUnit = s * 0.6;     // buccal bioavailability ~50-60%
      else if (type === 'patch') perUnit = s;         // label is the delivered dose
    }
    return round3(perUnit * q);
  }

  function resolveProfile(profile) {
    const p = profile || {};
    const weightKg = p.weightKg > 0 ? p.weightKg : DEFAULT_WEIGHT_KG;
    const halfLifeH = p.halfLifeH > 0 ? p.halfLifeH : DEFAULT_HALF_LIFE_H;
    // scale: personal calibration factor from a lab test (1 = population average).
    const scale = p.scale > 0 ? p.scale : 1;
    return { weightKg, halfLifeH, scale, ke: LN2 / (halfLifeH * 60) };
  }

  // Convert stored log entries into doses for the model.
  function toDoses(logs) {
    const doses = [];
    (logs || []).forEach(l => {
      const timeMs = Date.parse(l.timestamp);
      const mg = Number(l.estimatedMg);
      if (!isFinite(timeMs) || !(mg > 0)) return;
      const product = PRODUCTS[l.type] || PRODUCTS.other;
      const isPatch = product.absorbHalfMin === null;
      doses.push({
        timeMs,
        mg,
        ka: isPatch ? null : LN2 / product.absorbHalfMin,
        durationMin: isPatch ? (l.durationH > 0 ? l.durationH : DEFAULT_PATCH_HOURS) * 60 : 0
      });
    });
    return doses;
  }

  // Nicotine in the body (mg) at tMs from a single dose.
  function doseAmount(dose, tMs, ke) {
    const dt = (tMs - dose.timeMs) / MIN;
    if (dt <= 0) return 0;
    if (dose.ka === null) {
      const T = dose.durationMin;
      const rate = dose.mg / T;
      if (dt <= T) return (rate / ke) * (1 - Math.exp(-ke * dt));
      return (rate / ke) * (1 - Math.exp(-ke * T)) * Math.exp(-ke * (dt - T));
    }
    const ka = dose.ka;
    if (Math.abs(ka - ke) < 1e-9) return dose.mg * ka * dt * Math.exp(-ka * dt);
    return dose.mg * (ka / (ka - ke)) * (Math.exp(-ke * dt) - Math.exp(-ka * dt));
  }

  function totalAmount(doses, tMs, ke) {
    // Ignore doses that are more than 14 half-lives past the end of their input.
    const tail = (14 * LN2 / ke) * MIN;
    let sum = 0;
    for (let i = 0; i < doses.length; i++) {
      const d = doses[i];
      if (tMs <= d.timeMs || tMs > d.timeMs + d.durationMin * MIN + tail) continue;
      sum += doseAmount(d, tMs, ke);
    }
    return sum;
  }

  // Estimated plasma nicotine in ng/mL.
  function nicotineLevel(doses, tMs, profile) {
    const p = resolveProfile(profile);
    return (totalAmount(doses, tMs, p.ke) / (NIC_VD_L_PER_KG * p.weightKg)) * 1000 * p.scale;
  }

  function nicotineSeries(doses, fromMs, toMs, stepMin, profile) {
    const out = [];
    for (let t = fromMs; t <= toMs; t += stepMin * MIN) {
      out.push({ t, level: nicotineLevel(doses, t, profile) });
    }
    return out;
  }

  // Estimated plasma cotinine in ng/mL, by integrating formation from nicotine.
  function cotinineLevel(doses, tMs, profile) {
    if (!doses.length) return 0;
    const p = resolveProfile(profile);
    const kc = LN2 / COT_HALF_LIFE_MIN;
    const step = 5;
    const earliest = doses.reduce((m, d) => Math.min(m, d.timeMs), Infinity);
    let t = Math.max(earliest, tMs - 10 * 24 * 60 * MIN);
    if (t >= tMs) return 0;
    const decay = Math.exp(-kc * step);
    const gain = (1 - decay) / kc;
    let cot = 0; // mg of cotinine in the body
    while (t < tMs) {
      const h = Math.min(step, (tMs - t) / MIN);
      const nic = totalAmount(doses, t + (h * MIN) / 2, p.ke);
      const formation = COT_FRACTION * COT_MW_RATIO * p.ke * nic; // mg/min
      if (h === step) cot = cot * decay + formation * gain;
      else cot = cot * Math.exp(-kc * h) + formation * (1 - Math.exp(-kc * h)) / kc;
      t += step * MIN;
    }
    return (cot / (COT_VD_L_PER_KG * p.weightKg)) * 1000 * p.scale;
  }

  // Personal calibration from a blood (serum/plasma) cotinine test: the ratio of
  // the measured value to what the uncalibrated model predicts for that moment.
  // Returns { factor } or { error }.
  function calibrationFromCotinine(doses, testMs, measuredNgMl, profile) {
    if (!(measuredNgMl > 0)) return { error: 'Enter the measured cotinine value' };
    const modelled = cotinineLevel(doses, testMs, Object.assign({}, profile, { scale: 1 }));
    if (modelled < 10) return { error: 'Not enough logged use in the days before that test to calibrate' };
    const factor = measuredNgMl / modelled;
    if (factor < 0.25 || factor > 4) {
      return { error: 'That result is too far from the estimate to calibrate — check the value, unit and your logs' };
    }
    return { factor: Math.round(factor * 100) / 100, modelled };
  }

  // Dosing pattern: absorbed mg by hour of day, gap between doses, and the
  // estimated level at the moment each dose was taken.
  function dosingPattern(logs, profile) {
    const valid = (logs || []).filter(l => isFinite(Date.parse(l.timestamp)) && Number(l.estimatedMg) > 0)
      .sort((a, b) => Date.parse(a.timestamp) - Date.parse(b.timestamp));
    const byHour = new Array(24).fill(0);
    const doses = toDoses(valid);
    const gaps = [];
    let levelSum = 0;
    valid.forEach((l, i) => {
      const t = Date.parse(l.timestamp);
      byHour[new Date(t).getHours()] += Number(l.estimatedMg);
      levelSum += nicotineLevel(doses, t, profile);
      if (i > 0) {
        const gap = (t - Date.parse(valid[i - 1].timestamp)) / MIN;
        if (gap < 12 * 60) gaps.push(gap); // ignore overnight breaks
      }
    });
    gaps.sort((a, b) => a - b);
    return {
      count: valid.length,
      byHour,
      medianGapMin: gaps.length ? gaps[Math.floor(gaps.length / 2)] : null,
      avgLevelAtDose: valid.length ? levelSum / valid.length : null
    };
  }

  // Headline numbers for the dashboard.
  function summarize(doses, nowMs, dayStartMs, profile) {
    const now = nicotineLevel(doses, nowMs, profile);
    const soon = nicotineLevel(doses, nowMs + 5 * MIN, profile);
    let trend = 'steady';
    if (soon - now > 0.05) trend = 'rising';
    else if (now - soon > 0.05) trend = 'falling';

    let peak = { level: now, t: nowMs };
    for (let t = dayStartMs; t < nowMs; t += 2 * MIN) {
      const level = nicotineLevel(doses, t, profile);
      if (level > peak.level) peak = { level, t };
    }

    // Last moment in the next 72 h at which the level is still at or above the threshold.
    let clearAt = null;
    for (let t = nowMs; t <= nowMs + 72 * 60 * MIN; t += 5 * MIN) {
      if (nicotineLevel(doses, t, profile) >= CLEAR_THRESHOLD_NG_ML) clearAt = t + 5 * MIN;
    }
    return { now, trend, peak, clearAt };
  }

  // Minutes spent below, inside and above a target range between two times.
  function timeInRange(doses, fromMs, toMs, lo, hi, profile, stepMin) {
    const step = stepMin || 5;
    const out = { below: 0, inRange: 0, above: 0 };
    for (let t = fromMs; t < toMs; t += step * MIN) {
      const level = nicotineLevel(doses, t, profile);
      const span = Math.min(step, (toMs - t) / MIN);
      if (level < lo) out.below += span;
      else if (level > hi) out.above += span;
      else out.inRange += span;
    }
    return out;
  }

  // When the level next falls below `floor`. Returns nowMs if already below,
  // or null if it stays at or above the floor for the next 48 h.
  function dropsBelowAt(doses, nowMs, floor, profile) {
    for (let t = nowMs; t <= nowMs + 48 * 60 * MIN; t += 2 * MIN) {
      if (nicotineLevel(doses, t, profile) < floor) return t;
    }
    return null;
  }

  // Highest level between two times, and when it happens.
  function peakBetween(doses, fromMs, toMs, profile, stepMin) {
    let peak = { level: 0, t: fromMs };
    for (let t = fromMs; t <= toMs; t += (stepMin || 2) * MIN) {
      const level = nicotineLevel(doses, t, profile);
      if (level > peak.level) peak = { level, t };
    }
    return peak;
  }

  // Build a dose for a hypothetical entry, for "what if" predictions.
  function makeDose(type, mg, timeMs, durationH) {
    return toDoses([{ type, estimatedMg: mg, durationH, timestamp: new Date(timeMs).toISOString() }])[0];
  }

  // Latest time at or after nowMs that `dose` (type + mg) can be taken while the
  // level stays under `limit` from bedtime through the following two hours.
  // Returns null if no time works, including when existing doses already exceed it.
  function latestDoseTime(doses, type, mg, nowMs, bedtimeMs, limit, profile) {
    const peakAfterBed = list => peakBetween(list, bedtimeMs, bedtimeMs + 120 * MIN, profile, 10).level;
    if (bedtimeMs <= nowMs || peakAfterBed(doses) >= limit) return null;
    for (let t = bedtimeMs; t >= nowMs; t -= 5 * MIN) {
      const extra = makeDose(type, mg, t);
      if (extra && peakAfterBed(doses.concat([extra])) < limit) return t;
    }
    return null;
  }

  // Peak estimated level for each local calendar day in dayStarts (ms at local midnight).
  function dailyPeaks(doses, dayStarts, profile) {
    return dayStarts.map(start => {
      const end = start + 24 * 60 * MIN;
      const relevant = doses.filter(d => d.timeMs < end && d.timeMs > start - 72 * 60 * MIN);
      return relevant.length ? peakBetween(relevant, start, end, profile, 10).level : 0;
    });
  }

  // ---- Dates and streaks -------------------------------------------------

  // Local calendar day as YYYY-MM-DD.
  function dayKey(date) {
    const d = new Date(date);
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${d.getFullYear()}-${m}-${day}`;
  }

  function startOfDay(date) {
    const d = new Date(date);
    d.setHours(0, 0, 0, 0);
    return d;
  }

  function totalsByDay(logs) {
    const byDay = {};
    (logs || []).forEach(l => {
      const t = Date.parse(l.timestamp);
      if (!isFinite(t)) return;
      const k = dayKey(t);
      byDay[k] = (byDay[k] || 0) + (Number(l.estimatedMg) || 0);
    });
    return byDay;
  }

  // Consecutive days at or under the goal, ending today. Days before the first
  // entry do not count, so a new user starts at zero.
  function calculateStreak(logs, goal, now) {
    if (goal == null || !isFinite(goal) || !logs || !logs.length) return 0;
    const byDay = totalsByDay(logs);
    const keys = Object.keys(byDay).sort();
    if (!keys.length) return 0;
    const firstKey = keys[0];
    const date = startOfDay(now || new Date());
    let streak = 0;
    while (dayKey(date) >= firstKey) {
      if ((byDay[dayKey(date)] || 0) > goal) break;
      streak++;
      date.setDate(date.getDate() - 1);
    }
    return streak;
  }

  // ---- CSV ---------------------------------------------------------------

  const CSV_HEADERS = ['id', 'timestamp', 'type', 'label', 'quantity', 'strength_mg', 'estimated_mg',
    'duration_h', 'cost', 'craving', 'mood', 'notes'];

  function csvCell(v) {
    if (v === null || v === undefined) return '';
    const s = String(v);
    return /[",\r\n]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s;
  }

  function toCSV(logs) {
    const rows = logs.map(l => [
      l.id, l.timestamp, l.type, l.label, l.quantity, l.strength, l.estimatedMg,
      l.durationH, l.cost, l.craving, l.mood, l.notes
    ].map(csvCell).join(','));
    return [CSV_HEADERS.join(','), ...rows].join('\n');
  }

  function parseCSVRows(text) {
    const rows = [];
    let row = [], cell = '', quoted = false;
    for (let i = 0; i < text.length; i++) {
      const c = text[i];
      if (quoted) {
        if (c === '"') {
          if (text[i + 1] === '"') { cell += '"'; i++; }
          else quoted = false;
        } else cell += c;
      } else if (c === '"') quoted = true;
      else if (c === ',') { row.push(cell); cell = ''; }
      else if (c === '\n' || c === '\r') {
        if (c === '\r' && text[i + 1] === '\n') i++;
        row.push(cell); cell = '';
        rows.push(row); row = [];
      } else cell += c;
    }
    if (cell !== '' || row.length) { row.push(cell); rows.push(row); }
    return rows.filter(r => r.some(v => v !== ''));
  }

  function newId() {
    return Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
  }

  function numOrNull(v) {
    if (v === undefined || v === null || v === '') return null;
    const n = parseFloat(v);
    return isFinite(n) ? n : null;
  }

  // Parse a NicoTrack CSV export back into log entries. Invalid rows are skipped.
  function fromCSV(text) {
    const rows = parseCSVRows(String(text).replace(/^﻿/, ''));
    if (rows.length < 2) return [];
    const header = rows[0].map(h => h.trim().toLowerCase());
    const col = name => header.indexOf(name);
    if (col('timestamp') < 0 || col('type') < 0) return [];
    const get = (r, name) => (col(name) >= 0 ? (r[col(name)] || '').trim() : '');
    const entries = [];
    rows.slice(1).forEach(r => {
      const t = Date.parse(get(r, 'timestamp'));
      if (!isFinite(t)) return;
      const type = PRODUCTS[get(r, 'type')] ? get(r, 'type') : 'other';
      const quantity = numOrNull(get(r, 'quantity')) || 1;
      const strength = numOrNull(get(r, 'strength_mg'));
      const est = numOrNull(get(r, 'estimated_mg'));
      const craving = numOrNull(get(r, 'craving'));
      const id = get(r, 'id');
      entries.push({
        id: /^[A-Za-z0-9_-]{1,40}$/.test(id) ? id : newId(),
        type,
        label: get(r, 'label').slice(0, 40),
        quantity,
        strength,
        estimatedMg: est !== null && est >= 0 ? est : estimateAbsorbedMg(type, quantity, strength),
        durationH: type === 'patch' ? (numOrNull(get(r, 'duration_h')) || DEFAULT_PATCH_HOURS) : null,
        cost: numOrNull(get(r, 'cost')),
        craving: craving !== null ? Math.min(10, Math.max(1, Math.round(craving))) : null,
        mood: get(r, 'mood'),
        notes: get(r, 'notes'),
        timestamp: new Date(t).toISOString()
      });
    });
    return entries;
  }

  function entrySignature(l) {
    return [l.timestamp, l.type, l.quantity, l.estimatedMg].join('|');
  }

  // Add imported entries that are not already present. Returns the number added.
  function mergeLogs(existing, incoming) {
    const ids = new Set(existing.map(l => l.id));
    const sigs = new Set(existing.map(entrySignature));
    let added = 0;
    incoming.forEach(l => {
      if (ids.has(l.id) || sigs.has(entrySignature(l))) return;
      existing.push(l);
      ids.add(l.id);
      sigs.add(entrySignature(l));
      added++;
    });
    return added;
  }

  // Body-weight unit helpers. A field value is kept in the selected unit;
  // weightKgFromDisplay turns it into kilograms, displayWeight back into a display number.
  function weightKgFromDisplay(value, unit) {
    const n = Number(value);
    if (!isFinite(n) || !(n > 0)) return null;
    return unit === 'lb' ? n / LB_PER_KG : n;
  }

  function displayWeight(kg, unit) {
    const k = Number(kg);
    if (!isFinite(k) || !(k > 0)) return null;
    return round1(unit === 'lb' ? k * LB_PER_KG : k);
  }

  // True when now is inside the window ending at latest (both ends included),
  // so a last-dose alert never fires once that time has already passed.
  function cutoffAlertDue(latestMs, nowMs, windowMin) {
    const w = typeof windowMin === 'number' && isFinite(windowMin) ? windowMin : 15;
    if (typeof latestMs !== 'number' || typeof nowMs !== 'number') return false;
    if (!isFinite(latestMs) || !isFinite(nowMs)) return false;
    const start = latestMs - w * MIN;
    return nowMs >= start && nowMs <= latestMs;
  }

  // Ahead-of-time notification times, mirroring the native schedulers: the
  // floor-drop alert and the last-dose alert (15 min before the latest time).
  // Either is null when it should not be scheduled; titles/bodies are the caller's job.
  function scheduledAlertTimes(input) {
    const src = (input && typeof input === 'object') ? input : {};
    const none = { floorAt: null, cutoffAt: null };
    if (src.alerts !== true) return none;
    const now = src.nowMs;
    if (typeof now !== 'number' || !isFinite(now)) return none;
    const minLead = typeof src.minLeadMs === 'number' && isFinite(src.minLeadMs) ? src.minLeadMs : 60000;
    const isNum = v => typeof v === 'number' && isFinite(v);

    let floorAt = null;
    if (isNum(src.floor) && src.floor > 0 && isNum(src.level) && src.level >= src.floor
        && isNum(src.dropAtMs) && src.dropAtMs - now >= minLead) {
      floorAt = src.dropAtMs;
    }

    let cutoffAt = null;
    if (isNum(src.latestMs)) {
      const fire = src.latestMs - 15 * MIN;
      if (fire - now >= minLead) cutoffAt = fire;
    }

    return { floorAt, cutoffAt };
  }

  // Clamp a stored / imported settings blob to the same bounds the settings form uses.
  // A partial object fills missing keys with the defaults; anything else gives defaults only.
  function sanitizeSettings(input) {
    const src = (input && typeof input === 'object') ? input : {};
    const numRange = (v, lo, hi) =>
      typeof v === 'number' && isFinite(v) && v >= lo && v <= hi ? v : null;
    const out = {
      dailyGoal: typeof src.dailyGoal === 'number' && isFinite(src.dailyGoal) && src.dailyGoal >= 0 ? src.dailyGoal : null,
      trackStreak: typeof src.trackStreak === 'boolean' ? src.trackStreak : true,
      weightKg: numRange(src.weightKg, 20, 400),
      weightUnit: src.weightUnit === 'lb' ? 'lb' : 'kg',
      halfLifeH: numRange(src.halfLifeH, 0.5, 6),
      showCotinine: typeof src.showCotinine === 'boolean' ? src.showCotinine : true,
      zoneMin: typeof src.zoneMin === 'number' && isFinite(src.zoneMin) && src.zoneMin > 0 ? src.zoneMin : null,
      zoneMax: typeof src.zoneMax === 'number' && isFinite(src.zoneMax) && src.zoneMax > 0 ? src.zoneMax : null,
      bedtime: '',
      sleepLimit: typeof src.sleepLimit === 'number' && isFinite(src.sleepLimit) && src.sleepLimit > 0 ? src.sleepLimit : null,
      presets: Array.isArray(src.presets) ? src.presets : [],
      chartHours: [12, 24, 48].indexOf(src.chartHours) >= 0 ? src.chartHours : 12,
      scale: numRange(src.scale, 0.25, 4),
      alerts: typeof src.alerts === 'boolean' ? src.alerts : false
    };
    if (typeof src.bedtime === 'string') {
      const m = /^(\d{1,2}):(\d{2})$/.exec(src.bedtime);
      if (m && Number(m[1]) <= 23 && Number(m[2]) <= 59) out.bedtime = src.bedtime;
    }
    if (out.zoneMin !== null && out.zoneMax !== null && out.zoneMax <= out.zoneMin) out.zoneMax = null;
    return out;
  }

  return {
    PRODUCTS, CATALOG, DEFAULT_WEIGHT_KG, DEFAULT_HALF_LIFE_H, DEFAULT_PATCH_HOURS, CLEAR_THRESHOLD_NG_ML,
    NIC_VD_L_PER_KG, COT_FRACTION, COT_MW_RATIO, COT_VD_L_PER_KG, COT_HALF_LIFE_MIN, LB_PER_KG,
    estimateAbsorbedMg, toDoses, doseAmount, nicotineLevel, nicotineSeries, cotinineLevel,
    calibrationFromCotinine, dosingPattern,
    timeInRange, dropsBelowAt, peakBetween, makeDose, latestDoseTime, dailyPeaks,
    summarize, dayKey, startOfDay, totalsByDay, calculateStreak,
    toCSV, fromCSV, mergeLogs, newId,
    weightKgFromDisplay, displayWeight, cutoffAlertDue, scheduledAlertTimes, sanitizeSettings
  };
});
