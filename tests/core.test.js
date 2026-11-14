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
  assert.equal(C.estimateAbsorbedMg('vape', 1, 20), 1);
  assert.equal(C.estimateAbsorbedMg('pouch', 2, 6), 5.4);
  assert.equal(C.estimateAbsorbedMg('gum', 1, 4), 2.4);
  assert.equal(C.estimateAbsorbedMg('patch', 1, 21), 21);
  assert.equal(C.estimateAbsorbedMg('patch', 1), 14);
  assert.equal(C.estimateAbsorbedMg('other', 3, 9), 3);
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
    { id: 'abc1', type: 'pouch', quantity: 2, strength: 6, estimatedMg: 5.4, durationH: null,
      craving: 7, mood: 'stressed', notes: 'after "lunch", felt\nok', timestamp: '2026-03-10T12:00:00.000Z' },
    { id: 'abc2', type: 'patch', quantity: 1, strength: 21, estimatedMg: 21, durationH: 16,
      craving: null, mood: '', notes: '', timestamp: '2026-03-10T08:00:00.000Z' }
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
