// Run with: node --test
const test = require('node:test');
const assert = require('node:assert/strict');
const C = require('../web/core.js');

const HOUR = 3600000;
const T0 = Date.parse('2026-03-10T12:00:00Z');
const profile = { weightKg: 70, halfLifeH: 2 };

function log(type, mg, offsetH, extra) {
  return Object.assign({
    id: 'x' + Math.random().toString(36).slice(2),
    type, quantity: 1, estimatedMg: mg,
    timestamp: new Date(T0 + offsetH * HOUR).toISOString()
  }, extra);
}

test('level is zero before a dose and with no doses', () => {
  const doses = C.toDoses([log('cigarette', 1.2, 0)]);
  assert.equal(C.nicotineLevel(doses, T0 - HOUR, profile), 0);
  assert.equal(C.nicotineLevel([], T0, profile), 0);
  assert.equal(C.cotinineLevel([], T0, profile), 0);
});

test('cigarette peaks within minutes at a plausible level, then halves every half-life', () => {
  const doses = C.toDoses([log('cigarette', 1.2, 0)]);
  const series = C.nicotineSeries(doses, T0, T0 + 2 * HOUR, 1, profile);
  const peak = series.reduce((a, b) => (b.level > a.level ? b : a));
  const peakMin = (peak.t - T0) / 60000;
  assert.ok(peakMin > 5 && peakMin < 20, `peak at ${peakMin} min`);
  // Upper bound is dose / Vd = 1.2 mg / 182 L = 6.6 ng/mL.
  assert.ok(peak.level > 5.5 && peak.level < 6.6, `peak ${peak.level}`);
  const at3 = C.nicotineLevel(doses, T0 + 3 * HOUR, profile);
  const at5 = C.nicotineLevel(doses, T0 + 5 * HOUR, profile);
  assert.ok(Math.abs(at5 / at3 - 0.5) < 0.005);
});

test('pouch peaks later than a cigarette', () => {
  const peakMin = type => {
    const s = C.nicotineSeries(C.toDoses([log(type, 2, 0)]), T0, T0 + 3 * HOUR, 1, profile);
    return (s.reduce((a, b) => (b.level > a.level ? b : a)).t - T0) / 60000;
  };
  assert.ok(peakMin('pouch') > 30 && peakMin('pouch') < 60);
  assert.ok(peakMin('pouch') > peakMin('cigarette') + 15);
});

test('doses add up (superposition) and level scales inversely with weight', () => {
  const a = [log('gum', 1.2, 0)], b = [log('vape', 1, 0.5)];
  const t = T0 + HOUR;
  const sum = C.nicotineLevel(C.toDoses(a), t, profile) + C.nicotineLevel(C.toDoses(b), t, profile);
  assert.ok(Math.abs(C.nicotineLevel(C.toDoses(a.concat(b)), t, profile) - sum) < 1e-9);
  const heavy = C.nicotineLevel(C.toDoses(a), t, { weightKg: 140, halfLifeH: 2 });
  assert.ok(Math.abs(heavy * 2 - C.nicotineLevel(C.toDoses(a), t, profile)) < 1e-9);
});

test('patch releases gradually, plateaus, and decays after removal', () => {
  const doses = C.toDoses([log('patch', 21, 0, { durationH: 24 })]);
  const at = h => C.nicotineLevel(doses, T0 + h * HOUR, profile);
  assert.ok(at(0.25) < 1.5, 'no instant spike');
  // Plateau = rate / clearance = (21 mg / 24 h) / (ln2/2 h * 182 L) = 13.9 ng/mL.
  assert.ok(Math.abs(at(20) - 13.87) < 0.1, `plateau ${at(20)}`);
  assert.ok(Math.abs(at(26) / at(24) - 0.5) < 0.005);
  assert.ok(at(48) < 0.01);
});

test('16 hour patch stops delivering earlier', () => {
  const p16 = C.toDoses([log('patch', 15, 0, { durationH: 16 })]);
  assert.ok(C.nicotineLevel(p16, T0 + 22 * HOUR, profile) < C.nicotineLevel(p16, T0 + 15 * HOUR, profile) / 4);
});

test('cotinine reaches the expected steady state for regular use', () => {
  // 1 mg absorbed every hour for 10 days.
  const logs = [];
  for (let h = -240; h <= 0; h++) logs.push(log('cigarette', 1, h));
  const cot = C.cotinineLevel(C.toDoses(logs), T0, profile);
  const kcPerH = Math.LN2 / 16;
  const expected = (C.COT_FRACTION * C.COT_MW_RATIO * 1) / (kcPerH * C.COT_VD_L_PER_KG * 70) * 1000;
  assert.ok(Math.abs(cot - expected) / expected < 0.03, `cotinine ${cot} vs ${expected}`);
  assert.ok(cot > 200 && cot < 320);
});

test('summarize reports trend, peak and clearance time', () => {
  const doses = C.toDoses([log('cigarette', 1.2, 0)]);
  const dayStart = T0 - 12 * HOUR;
  const rising = C.summarize(doses, T0 + 2 * 60000, dayStart, profile);
  assert.equal(rising.trend, 'rising');
  const later = C.summarize(doses, T0 + 2 * HOUR, dayStart, profile);
  assert.equal(later.trend, 'falling');
  assert.ok(later.peak.level > later.now);
  // 6.4 ng/mL falls below 1 ng/mL after ~2.7 half-lives.
  const clearH = (later.clearAt - T0) / HOUR;
  assert.ok(clearH > 5 && clearH < 6, `clear at ${clearH} h`);
  assert.equal(C.summarize([], T0, dayStart, profile).clearAt, null);
});

test('estimateAbsorbedMg uses strength where it is meaningful', () => {
  assert.equal(C.estimateAbsorbedMg('cigarette', 2), 2.4);
  assert.equal(C.estimateAbsorbedMg('cigarette', 1, 0.8), 0.8);
  // One puff. 0.002 mL-equivalent absorbed: 50 mg/mL → 0.1 mg, 3 mg/mL → 0.006 mg.
  assert.equal(C.estimateAbsorbedMg('vape', 1, 50), 0.1);
  assert.equal(C.estimateAbsorbedMg('vape', 1, 20), 0.04);
  assert.equal(C.estimateAbsorbedMg('vape', 1, 6), 0.012);
  assert.equal(C.estimateAbsorbedMg('vape', 1, 3), 0.006);
  assert.equal(C.estimateAbsorbedMg('vape', 10, 50), 1);
  assert.equal(C.estimateAbsorbedMg('vape', 1), 0.1);
  assert.equal(C.PRODUCTS.vape.unit, 'puffs');
  assert.equal(C.estimateAbsorbedMg('pouch', 2, 6), 5.4);
  assert.equal(C.estimateAbsorbedMg('pouch', 1, 3), 1.35);
  assert.equal(C.estimateAbsorbedMg('pouch', 1, 7), 3.15);
  assert.equal(C.estimateAbsorbedMg('pouch', 1, 8), 3.6);
  assert.equal(C.estimateAbsorbedMg('gum', 1, 4), 2.4);
  assert.equal(C.estimateAbsorbedMg('patch', 1, 21), 21);
  assert.equal(C.estimateAbsorbedMg('patch', 1), 14);
  assert.equal(C.estimateAbsorbedMg('other', 3, 9), 3);
  const vapeDoses = C.CATALOG.filter(c => c.type === 'vape').map(c => C.estimateAbsorbedMg(c.type, 1, c.strength));
  assert.equal(new Set(vapeDoses).size, vapeDoses.length);
  const pouchDoses = C.CATALOG.filter(c => c.type === 'pouch').map(c => C.estimateAbsorbedMg(c.type, 1, c.strength));
  assert.equal(new Set(pouchDoses).size, 6);
});

test('streak ignores days before the first entry', () => {
  const now = new Date(2026, 2, 10, 15, 0);
  const at = (daysAgo, mg) => ({
    timestamp: new Date(2026, 2, 10 - daysAgo, 10, 0).toISOString(), estimatedMg: mg
  });
  assert.equal(C.calculateStreak([], 10, now), 0);
  assert.equal(C.calculateStreak([at(0, 5)], 10, now), 1);
  assert.equal(C.calculateStreak([at(0, 15)], 10, now), 0);
  // First entry 4 days ago; day 2 had no entries (counts as under goal).
  assert.equal(C.calculateStreak([at(4, 5), at(3, 5), at(1, 5), at(0, 5)], 10, now), 5);
  // Over goal 2 days ago breaks the streak.
  assert.equal(C.calculateStreak([at(4, 5), at(2, 50), at(1, 5)], 10, now), 2);
  assert.equal(C.calculateStreak([at(1, 5)], null, now), 0);
  // Nicotine-free goal.
  assert.equal(C.calculateStreak([at(3, 2)], 0, now), 3);
});

test('dayKey uses the local calendar day', () => {
  assert.equal(C.dayKey(new Date(2026, 0, 5, 23, 59)), '2026-01-05');
  assert.equal(C.dayKey(new Date(2026, 0, 6, 0, 0)), '2026-01-06');
});

test('CSV round-trips entries, including awkward notes', () => {
  const logs = [
    { id: 'abc1', type: 'pouch', label: 'Zyn, "Cool Mint" 6', quantity: 2, strength: 6, estimatedMg: 5.4,
      durationH: null, cost: 0.5, craving: 7, mood: 'stressed', notes: 'after "lunch", felt\nok', timestamp: '2026-03-10T12:00:00.000Z' },
    { id: 'abc2', type: 'patch', label: '', quantity: 1, strength: 21, estimatedMg: 21, durationH: 16,
      cost: null, craving: null, mood: '', notes: '', timestamp: '2026-03-10T08:00:00.000Z' }
  ];
  assert.deepEqual(C.fromCSV(C.toCSV(logs)), logs);
});

test('CSV import skips bad rows, sanitizes fields, and reads the old export format', () => {
  const old = 'timestamp,type,quantity,strength_mg,estimated_mg,craving,mood,notes\n' +
    '2026-03-10T12:00:00.000Z,cigarette,1,,1.2,5,calm,"hi, there"\n' +
    'not-a-date,cigarette,1,,1.2,5,,""\n' +
    '2026-03-11T12:00:00.000Z,<script>,2,,,99,,""\n';
  const rows = C.fromCSV(old);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].notes, 'hi, there');
  assert.equal(rows[1].type, 'other');
  assert.equal(rows[1].estimatedMg, 2);
  assert.equal(rows[1].craving, 10);
  assert.match(rows[1].id, /^[a-z0-9]+$/);
  assert.deepEqual(C.fromCSV('nonsense'), []);
});

test('mergeLogs skips duplicates by id and by content', () => {
  const existing = [{ id: 'a', timestamp: 't1', type: 'gum', quantity: 1, estimatedMg: 1.2 }];
  const added = C.mergeLogs(existing, [
    { id: 'a', timestamp: 't9', type: 'gum', quantity: 1, estimatedMg: 1.2 },
    { id: 'b', timestamp: 't1', type: 'gum', quantity: 1, estimatedMg: 1.2 },
    { id: 'c', timestamp: 't2', type: 'gum', quantity: 1, estimatedMg: 1.2 }
  ]);
  assert.equal(added, 1);
  assert.equal(existing.length, 2);
});

test('pouch peaks agree with published ranges (about 3 ng/mL for 1.5 mg, 14.5 for 8 mg)', () => {
  const peak = strength => {
    const mg = C.estimateAbsorbedMg('pouch', 1, strength);
    return C.peakBetween(C.toDoses([log('pouch', mg, 0)]), T0, T0 + 3 * HOUR, profile).level;
  };
  assert.ok(peak(1.5) > 2 && peak(1.5) < 4.5, `1.5 mg: ${peak(1.5)}`);
  assert.ok(peak(8) > 11 && peak(8) < 18, `8 mg: ${peak(8)}`);
});

test('timeInRange splits a window into below / in / above', () => {
  const doses = C.toDoses([log('cigarette', 1.2, 0)]);
  const r = C.timeInRange(doses, T0, T0 + 8 * HOUR, 2, 5, profile, 1);
  assert.equal(Math.round(r.below + r.inRange + r.above), 480);
  assert.ok(r.above > 20 && r.above < 60, `above ${r.above}`);   // > 5 ng/mL for under an hour
  assert.ok(r.inRange > 120 && r.inRange < 200, `in ${r.inRange}`);
  assert.ok(r.below > 240);
});

test('dropsBelowAt finds when the level leaves the range', () => {
  const doses = C.toDoses([log('cigarette', 1.2, 0)]);
  const t = C.dropsBelowAt(doses, T0 + 0.5 * HOUR, 3, profile);
  // 6.4 ng/mL peak decays to 3 after roughly one half-life.
  assert.ok((t - T0) / HOUR > 2 && (t - T0) / HOUR < 2.6, `${(t - T0) / HOUR}`);
  assert.equal(C.dropsBelowAt(doses, T0 - HOUR, 3, profile), T0 - HOUR);
  const patch = C.toDoses([log('patch', 21, -10, { durationH: 24 })]);
  assert.ok(C.dropsBelowAt(patch, T0, 3, profile) > T0 + 14 * HOUR);
});

test('latestDoseTime respects the sleep limit', () => {
  const bed = T0 + 10 * HOUR;
  // A 2 mg pouch peaks near 8.5 ng/mL; it needs about 4 half-lives to fall under 0.5.
  const t = C.latestDoseTime([], 'pouch', 2, T0, bed, 0.5, profile);
  const before = (bed - t) / HOUR;
  assert.ok(before > 7.5 && before < 9.5, `${before} h before bed`);
  // With a generous limit, dosing right at bedtime is fine.
  assert.equal(C.latestDoseTime([], 'pouch', 2, T0, bed, 20, profile), bed);
  // Already over the limit at bedtime: nothing fits.
  const heavy = C.toDoses([log('patch', 21, 0, { durationH: 24 })]);
  assert.equal(C.latestDoseTime(heavy, 'pouch', 2, T0, bed, 5, profile), null);
  // Too late: the dose would not clear in time.
  assert.equal(C.latestDoseTime([], 'pouch', 2, bed - HOUR, bed, 0.5, profile), null);
});

test('dailyPeaks reports one peak per day', () => {
  const day0 = T0 - 12 * HOUR;
  const doses = C.toDoses([log('cigarette', 1.2, 0), log('cigarette', 2.4, 24)]);
  const peaks = C.dailyPeaks(doses, [day0 - 24 * HOUR, day0, day0 + 24 * HOUR], profile);
  assert.equal(peaks[0], 0);
  assert.ok(peaks[1] > 5.5 && peaks[1] < 6.6);
  assert.ok(peaks[2] > 11 && peaks[2] < 13.3);
});

test('calibration scales levels to match a measured cotinine value', () => {
  const logs = [];
  for (let h = -240; h <= 0; h++) logs.push(log('cigarette', 1, h));
  const doses = C.toDoses(logs);
  const modelled = C.cotinineLevel(doses, T0, profile);
  const cal = C.calibrationFromCotinine(doses, T0, modelled * 1.5, profile);
  assert.equal(cal.factor, 1.5);
  const scaled = Object.assign({ scale: cal.factor }, profile);
  assert.ok(Math.abs(C.cotinineLevel(doses, T0, scaled) - modelled * 1.5) < 0.01);
  assert.ok(Math.abs(C.nicotineLevel(doses, T0, scaled) / C.nicotineLevel(doses, T0, profile) - 1.5) < 1e-9);
  // An existing calibration does not compound.
  assert.equal(C.calibrationFromCotinine(doses, T0, modelled * 1.5, scaled).factor, 1.5);
  assert.ok(C.calibrationFromCotinine(doses, T0, modelled * 10, profile).error);
  assert.ok(C.calibrationFromCotinine([], T0, 200, profile).error);
  assert.ok(C.calibrationFromCotinine(doses, T0, 0, profile).error);
});

test('dosingPattern summarises hours, gaps and level at dosing', () => {
  const base = new Date(2026, 2, 10, 9, 0).getTime();
  const at = (h, mg) => ({ type: 'cigarette', estimatedMg: mg, timestamp: new Date(base + h * HOUR).toISOString() });
  const p = C.dosingPattern([at(0, 1), at(2, 1), at(4, 1), at(24, 2)], profile);
  assert.equal(p.count, 4);
  assert.equal(p.byHour[9], 3);
  assert.equal(p.byHour[11], 1);
  assert.equal(p.byHour[13], 1);
  assert.equal(p.medianGapMin, 120);          // the 20 h overnight gap is ignored
  assert.ok(p.avgLevelAtDose > 0.5 && p.avgLevelAtDose < 4);
  assert.equal(C.dosingPattern([], profile).medianGapMin, null);
});

test('catalogue entries are valid products with usable estimates', () => {
  assert.ok(C.CATALOG.length > 10);
  C.CATALOG.forEach(c => {
    assert.ok(C.PRODUCTS[c.type], c.name);
    assert.ok(C.estimateAbsorbedMg(c.type, 1, c.strength) > 0, c.name);
  });
  assert.equal(new Set(C.CATALOG.map(c => c.name)).size, C.CATALOG.length);
});

test('weight unit helpers convert the field value both ways', () => {
  // 80 kg <-> 176.4 lb (80 * 2.20462 rounded to one decimal).
  assert.equal(C.displayWeight(80, 'lb'), 176.4);
  assert.equal(C.displayWeight(176.4, 'kg'), 176.4);
  assert.equal(C.displayWeight(80, 'kg'), 80);
  // weightKgFromDisplay returns raw kg (only displayWeight rounds).
  assert.ok(Math.abs(C.weightKgFromDisplay('176.4', 'lb') - 176.4 / 2.20462) < 1e-9);
  assert.equal(C.weightKgFromDisplay(80, 'kg'), 80);
  assert.ok(Math.abs(C.weightKgFromDisplay(80, 'lb') - 80 / 2.20462) < 1e-9);
  // Non-positive / missing values stay empty.
  assert.equal(C.weightKgFromDisplay('', 'kg'), null);
  assert.equal(C.weightKgFromDisplay(0, 'kg'), null);
  assert.equal(C.weightKgFromDisplay(-5, 'kg'), null);
  assert.equal(C.displayWeight(0, 'kg'), null);
  assert.equal(C.displayWeight(null, 'kg'), null);
});

test('cutoffAlertDue fires only inside the window ending at the latest dose time', () => {
  const MIN = 60000;
  const latest = 12 * 60 * MIN; // midnight-ish anchor
  assert.equal(C.cutoffAlertDue(latest, latest - 20 * MIN), false); // too early
  assert.equal(C.cutoffAlertDue(latest, latest - 15 * MIN), true);  // exactly 15 min before
  assert.equal(C.cutoffAlertDue(latest, latest - 5 * MIN), true);   // inside the window
  assert.equal(C.cutoffAlertDue(latest, latest), true);              // exactly at latest
  assert.equal(C.cutoffAlertDue(latest, latest + 1), false);         // just past the cutoff
  assert.equal(C.cutoffAlertDue(null, latest), false);               // no time set
});

test('scheduledAlertTimes mirrors the native ahead-of-time scheduling', () => {
  const MIN = 60000;
  // Missing / disabled input: nothing scheduled.
  assert.deepEqual(C.scheduledAlertTimes({}), { floorAt: null, cutoffAt: null });
  assert.deepEqual(C.scheduledAlertTimes({ alerts: false, nowMs: 0, level: 10, floor: 5,
    dropAtMs: 120000, latestMs: 20 * MIN }), { floorAt: null, cutoffAt: null });

  // On: the floor-drop alert, plus the last-dose alert 15 min before its time.
  const on = C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 10, floor: 5,
    dropAtMs: 120000, latestMs: 30 * MIN });
  assert.deepEqual(on, { floorAt: 120000, cutoffAt: 15 * MIN });

  // Already under the floor: no floor alert, but the last-dose alert still applies.
  const under = C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 4, floor: 5,
    dropAtMs: 120000, latestMs: 30 * MIN });
  assert.equal(under.floorAt, null);
  assert.equal(under.cutoffAt, 15 * MIN);

  // Too soon to schedule the drop (less than the 60 s lead time).
  const tooSoon = C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 10, floor: 5,
    dropAtMs: 30000, latestMs: 30 * MIN });
  assert.equal(tooSoon.floorAt, null);
  assert.equal(tooSoon.cutoffAt, 15 * MIN);

  // Exactly the lead time away is scheduled.
  assert.equal(C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 10, floor: 5,
    dropAtMs: 60000, latestMs: 30 * MIN }).floorAt, 60000);

  // Last-dose fire times, independent of the floor.
  assert.equal(C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 4, floor: 5,
    dropAtMs: 60000, latestMs: 20 * MIN }).cutoffAt, 5 * MIN);
  assert.equal(C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 4, floor: 5,
    dropAtMs: 60000, latestMs: 10 * MIN }).cutoffAt, null);
  assert.equal(C.scheduledAlertTimes({ alerts: true, nowMs: 0, level: 4, floor: 5,
    dropAtMs: 60000, latestMs: 16 * MIN }).cutoffAt, 60000);

  // Non-finite now: nothing scheduled.
  assert.deepEqual(C.scheduledAlertTimes({ alerts: true, nowMs: NaN, level: 10, floor: 5,
    dropAtMs: 120000, latestMs: 20 * MIN }), { floorAt: null, cutoffAt: null });
});

test('sanitizeSettings keeps a valid object, fixes bad values, and defaults on null', () => {
  const full = {
    dailyGoal: 30, trackStreak: true, weightKg: 80, weightUnit: 'lb', halfLifeH: 2,
    showCotinine: false, zoneMin: 5, zoneMax: 15, bedtime: '23:00', sleepLimit: 4,
    presets: [{ id: 'a', name: 'x', type: 'pouch', strength: 6, mg: 2, price: 0.5 }],
    chartHours: 24, scale: 1.5, alerts: true
  };
  // A full valid object is kept as-is.
  assert.deepEqual(C.sanitizeSettings(full), full);

  // Out-of-bounds / wrong-type values are corrected to defaults; the equal-range case clears the ceiling.
  const bad = C.sanitizeSettings({
    weightKg: 10, weightUnit: 'oz', halfLifeH: 0.1, scale: 10,
    chartHours: 7, bedtime: '99:00', zoneMin: 5, zoneMax: 5, presets: 'nope'
  });
  assert.equal(bad.weightKg, null);
  assert.equal(bad.weightUnit, 'kg');
  assert.equal(bad.halfLifeH, null);
  assert.equal(bad.scale, null);
  assert.equal(bad.chartHours, 12);
  assert.equal(bad.bedtime, '');
  assert.equal(bad.zoneMin, 5);
  assert.equal(bad.zoneMax, null);   // ceiling not above the floor
  assert.deepEqual(bad.presets, []);

  // Partial / missing keys fill the documented defaults.
  const def = C.sanitizeSettings(null);
  assert.deepEqual(def, {
    dailyGoal: null, trackStreak: true, weightKg: null, weightUnit: 'kg', halfLifeH: null,
    showCotinine: true, zoneMin: null, zoneMax: null, bedtime: '', sleepLimit: null,
    presets: [], chartHours: 12, scale: null, alerts: false
  });

  // Presets pass through when they are an array, otherwise become an empty array.
  const arr = [{ id: 'a' }, 3, null];
  assert.equal(C.sanitizeSettings({ presets: arr }).presets, arr);
  assert.deepEqual(C.sanitizeSettings({}).presets, []);
});
