// Browser smoke test: serves web/ and drives the app in headless Chromium.
// Run with: npm run test:browser
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const assert = require('node:assert/strict');
const { chromium } = require('playwright');

const ROOT = path.join(__dirname, '..', 'web');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css',
  '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml' };

function serve() {
  const server = http.createServer((req, res) => {
    const rel = decodeURIComponent(req.url.split('?')[0]);
    const file = path.join(ROOT, rel === '/' ? 'index.html' : rel);
    if (!file.startsWith(ROOT) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
      res.writeHead(404).end();
      return;
    }
    res.writeHead(200, { 'Content-Type': TYPES[path.extname(file)] || 'application/octet-stream' });
    fs.createReadStream(file).pipe(res);
  });
  return new Promise(resolve => server.listen(0, '127.0.0.1', () => resolve(server)));
}

(async () => {
  const server = await serve();
  const base = `http://127.0.0.1:${server.address().port}`;
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'nicotrack-'));
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 420, height: 900 }, acceptDownloads: true });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push('pageerror: ' + e.message));
  page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  page.on('dialog', d => d.accept());
  const text = sel => page.textContent(sel);
  const logCount = () => page.evaluate(() => JSON.parse(localStorage.getItem('nicotrack_logs_v1') || '[]').length);

  await page.goto(base + '/index.html');

  // New user: nothing in blood, no streak even after setting a goal.
  assert.equal(await text('#bloodNow'), '0.0');
  await page.click('[data-tab=settings]');
  await page.fill('#dailyGoal', '3');
  // Changing the weight unit must convert the number in the field.
  await page.fill('#weight', '80');
  await page.selectOption('#weightUnit', 'lb');
  assert.equal(await page.inputValue('#weight'), '176.4');
  await page.selectOption('#weightUnit', 'kg');
  assert.equal(await page.inputValue('#weight'), '80');
  // Set the real weight: choose lb first, then fill 176 (stored as ~80 kg).
  await page.selectOption('#weightUnit', 'lb');
  await page.fill('#weight', '176');
  await page.selectOption('#metabolism', '1.5');
  assert.equal(await page.inputValue('#halfLife'), '1.5');
  await page.fill('#halfLife', '2');
  await page.fill('#zoneMin', '5');
  await page.fill('#zoneMax', '15');
  await page.fill('#bedtime', '23:00');
  await page.fill('#sleepLimit', '4');
  await page.click('[data-action=save-settings]');

  // Saved product.
  await page.fill('#presetName', 'Zyn <b>6</b>');
  await page.fill('#presetStrength', '6');
  assert.equal(await page.inputValue('#presetMg'), '2.7');
  await page.fill('#presetPrice', '0.5');
  await page.click('#presetForm button[type=submit]');
  assert.equal(await page.locator('#presetList .log-item').count(), 1);

  await page.click('[data-tab=dashboard]');
  assert.equal(await text('#streak'), '0 days');
  assert.match(await text('#zoneInfo'), /Below your target range/);

  // Quick log with the saved product, with a prediction shown first.
  await page.click('[data-action=open-quick]');
  await page.click('#quickProducts .preset');
  assert.match(await text('#quickPredict'), /If taken now: peak ~\d+\.\d ng\/mL/);
  await page.click('[data-action=save-quick]');
  assert.equal(await text('#todayCount'), '1');
  assert.equal(await text('#streak'), '1 day');
  assert.match(await text('#todayList'), /Zyn <b>6<\/b>/);
  assert.equal(await page.locator('#todayList b').count(), 0, 'names are escaped');

  // Seed a realistic history, including hostile notes.
  await page.evaluate(() => {
    const logs = JSON.parse(localStorage.getItem('nicotrack_logs_v1'));
    const now = Date.now(), H = 3600000;
    const mk = (type, mg, h, extra) => Object.assign({
      id: 'seed' + h + type, type, label: '', quantity: 1, strength: null, estimatedMg: mg, durationH: null,
      cost: null, craving: 6, mood: 'calm', notes: '<img src=x onerror=alert(1)>',
      timestamp: new Date(now - h * H).toISOString()
    }, extra);
    [9, 7, 5.5, 4, 2.5, 1].forEach(h => logs.push(mk('cigarette', 1.2, h)));
    // Just now, so today is over the 3 mg goal even when the older doses are yesterday.
    logs.push(mk('cigarette', 0.5, 0));
    logs.push(mk('patch', 14, 30, { durationH: 24 }));
    for (let d = 2; d < 20; d++) logs.push(mk('vape', 1 + d % 4, d * 24));
    localStorage.setItem('nicotrack_logs_v1', JSON.stringify(logs));
  });
  await page.reload();
  const level = parseFloat(await text('#bloodNow'));
  assert.ok(level > 5 && level < 40, `level ${level}`);
  assert.equal(await page.locator('img[src=x]').count(), 0, 'notes are escaped');
  assert.match(await text('#zoneInfo'), /In range today: /);
  assert.match(await text('#sleepInfo'), /At bedtime/);
  assert.match(await text('#goalText'), /over goal/);
  assert.equal(await page.evaluate(() => document.getElementById('goalBar').style.background), 'rgb(220, 38, 38)');
  assert.match(await text('#cotNow'), /^\d+ ng\/mL$/);

  // Chart range toggle persists.
  await page.click('[data-action="chart-range"][data-hours="48"]');
  await page.reload();
  assert.equal(await page.locator('.chip.active').getAttribute('data-hours'), '48');

  // Detailed log: patch with strength and wear time, empty time field.
  await page.click('[data-tab=log]');
  await page.selectOption('#productType', 'patch');
  assert.equal(await page.isVisible('#durationWrap'), true);
  await page.fill('#strength', '21');
  assert.equal(await page.inputValue('#estimatedMg'), '21');
  assert.match(await text('#logPredict'), /If taken now/);
  await page.selectOption('#durationH', '16');
  await page.fill('#logTime', '');
  await page.click('#logSubmit');
  assert.match(await text('#todayList'), /16 h wear/);
  assert.equal(await page.isVisible('#durationWrap'), false, 'form resets to cigarette');

  // Edit keeps the entry count; delete removes one.
  const before = await logCount();
  await page.locator('#todayList [data-action=edit-log]').first().click();
  assert.equal(await text('#logTitle'), 'Edit Entry');
  await page.fill('#notes', 'edited');
  await page.click('#logSubmit');
  assert.equal(await logCount(), before);
  assert.match(await text('#todayList'), /edited/);
  await page.locator('#todayList [data-action=delete-log]').first().click();
  assert.equal(await logCount(), before - 1);

  // Stats and history.
  await page.click('[data-tab=stats]');
  const insights = await text('#insights');
  assert.match(insights, /Average daily peak: \d/);
  assert.match(insights, /Time in target range, last 7 days/);
  await page.click('[data-tab=history]');
  await page.selectOption('#filterDays', 'all');
  assert.equal(await page.locator('#historyList .log-item').count(), before - 1);

  // CSV round trip: export the log, import that same file back, and check that
  // the log is unchanged — nothing added, nothing duplicated.
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    page.locator('#history [data-action=export]').click()
  ]);
  const csv = path.join(tmp, 'export.csv');
  await download.saveAs(csv);
  // One row per stored entry, plus the header.
  const csvRows = fs.readFileSync(csv, 'utf8').trim().split('\n');
  assert.equal(csvRows.length - 1, before - 1, `exported ${csvRows.length - 1} rows`);

  // The stored entries by id and by content, so copies show up either way.
  const stored = () => page.evaluate(() => {
    const logs = JSON.parse(localStorage.getItem('nicotrack_logs_v1') || '[]');
    return {
      ids: logs.map(l => l.id).sort(),
      sigs: logs.map(l => [l.timestamp, l.type, l.quantity, l.estimatedMg].join('|')).sort()
    };
  });
  const assertNoDuplicates = (s, where) => {
    assert.equal(new Set(s.ids).size, s.ids.length, `duplicate ids ${where}`);
    assert.equal(new Set(s.sigs).size, s.sigs.length, `duplicate entries ${where}`);
  };
  const exported = await stored();
  assertNoDuplicates(exported, 'before the import');

  await page.click('[data-tab=settings]');
  await page.setInputFiles('#importFile', csv);
  await page.waitForFunction(() => /Imported 0 entries/.test(document.getElementById('toast').textContent));
  assert.match(await text('#toast'), new RegExp(`skipped ${before - 1} duplicates`));
  assert.equal(await logCount(), before - 1, 'importing our own export added entries');
  const reimported = await stored();
  assertNoDuplicates(reimported, 'after the import');
  assert.deepEqual(reimported, exported, 'the log changed over the round trip');
  await page.click('[data-tab=history]');
  assert.equal(await page.locator('#historyList .log-item').count(), before - 1);

  // The same file also restores the log after a wipe, again without copies.
  await page.evaluate(() => localStorage.removeItem('nicotrack_logs_v1'));
  await page.reload();
  await page.click('[data-tab=settings]');
  await page.setInputFiles('#importFile', csv);
  await page.waitForFunction(n => JSON.parse(localStorage.getItem('nicotrack_logs_v1') || '[]').length === n, before - 1);
  const restored = await stored();
  assertNoDuplicates(restored, 'after the restore');
  assert.deepEqual(restored.sigs, exported.sigs, 'restored entries differ from the export');
  assert.equal(await page.inputValue('#weight'), '176');

  // Repeat-last button logs another of the most recent entry.
  await page.click('[data-tab=dashboard]');
  const n0 = await logCount();
  assert.equal(await page.isVisible('#repeatBtn'), true);
  await page.click('#repeatBtn');
  assert.equal(await logCount(), n0 + 1);

  // Escape closes the quick log.
  await page.click('[data-action=open-quick]');
  await page.keyboard.press('Escape');
  assert.equal(await page.locator('#quickModal.show').count(), 0);

  // Catalogue adds a saved product once.
  await page.click('[data-tab=settings]');
  const presets0 = await page.locator('#presetList .log-item').count();
  await page.selectOption('#catalogSelect', { label: 'Zyn 6 mg (~2.7 mg absorbed)' });
  await page.selectOption('#catalogSelect', { label: 'Zyn 6 mg (~2.7 mg absorbed)' });
  assert.equal(await page.locator('#presetList .log-item').count(), presets0 + 1);

  // Calibration against a cotinine result changes the estimate; removing it restores it.
  const cot0 = parseInt(await text('#cotNow'), 10);
  assert.ok(cot0 > 20, `cotinine ${cot0}`);
  await page.fill('#calValue', String(cot0 * 2));
  await page.click('[data-action=calibrate]');
  assert.match(await text('#calStatus'), /multiplied by (1\.9|2|2\.0)\d?/);
  const cot1 = parseInt(await text('#cotNow'), 10);
  assert.ok(Math.abs(cot1 - cot0 * 2) <= cot0 * 0.1, `calibrated cotinine ${cot1} vs ${cot0 * 2}`);
  await page.fill('#calValue', '99999');
  await page.click('[data-action=calibrate]');
  assert.match(await text('#toast'), /too far from the estimate/);

  // Full backup restores entries, settings, products and calibration after a wipe.
  const [backupDl] = await Promise.all([
    page.waitForEvent('download'),
    page.click('[data-action=export-backup]')
  ]);
  const backup = path.join(tmp, 'backup.json');
  await backupDl.saveAs(backup);
  const nBackup = await logCount();
  await page.click('[data-action=clear]');
  assert.equal(await logCount(), 0);
  assert.equal(await page.locator('#presetList .log-item').count(), 0);
  await page.setInputFiles('#backupFile', backup);
  await page.waitForFunction(n => JSON.parse(localStorage.getItem('nicotrack_logs_v1') || '[]').length === n, nBackup);
  assert.equal(await page.locator('#presetList .log-item').count(), presets0 + 1);
  assert.equal(await page.inputValue('#zoneMin'), '5');
  assert.match(await text('#calStatus'), /Calibrated/);
  const bad = path.join(tmp, 'bad.json');
  fs.writeFileSync(bad, '{"hello":1}');
  await page.setInputFiles('#backupFile', bad);
  await page.waitForFunction(() => /not a NicoTrack backup/.test(document.getElementById('toast').textContent));
  await page.click('[data-action=clear-calibration]');

  // Offline: the service worker serves the app, charts included.
  await page.evaluate(() => navigator.serviceWorker.ready);
  await page.reload();
  await ctx.setOffline(true);
  await page.reload();
  await page.click('[data-tab=stats]');
  assert.match(await text('#insights'), /Average/);
  await ctx.setOffline(false);

  // Every chart is announced to a screen reader: role="img" plus a label that
  // carries the numbers the picture shows.
  const chartLabel = id => page.evaluate(sel => {
    const el = document.getElementById(sel);
    return { role: el.getAttribute('role'), label: el.getAttribute('aria-label') };
  }, id);
  for (const id of ['peakChart', 'trendChart', 'hourChart', 'typeChart', 'bloodChart']) {
    const chart = await chartLabel(id);
    assert.equal(chart.role, 'img', `${id} role`);
    assert.ok(chart.label && chart.label.length > 20, `${id} label: ${chart.label}`);
  }
  assert.match((await chartLabel('peakChart')).label, /highest \d/);
  assert.match((await chartLabel('trendChart')).label, /mg in total/);
  assert.match((await chartLabel('hourChart')).label, /Busiest hour \d\d:00/);
  assert.match((await chartLabel('typeChart')).label, /percent/);
  await page.click('[data-tab=dashboard]');
  const bloodLabel = (await chartLabel('bloodChart')).label;
  const shownHours = await page.locator('.chip.active').getAttribute('data-hours');
  assert.match(bloodLabel, new RegExp(`last ${shownHours} hours`));
  assert.match(bloodLabel, new RegExp(`Now ${(await text('#bloodNow')).replace('.', '\\.')} ng per mL`));

  // Alerts: falling below the range floor raises a notification (and a toast).
  await ctx.grantPermissions(['notifications']);
  const alertPage = await ctx.newPage();
  alertPage.on('pageerror', e => errors.push('pageerror: ' + e.message));
  await alertPage.clock.install({ time: new Date() });
  await alertPage.goto(base + '/index.html');
  await alertPage.evaluate(() => {
    localStorage.setItem('nicotrack_logs_v1', JSON.stringify([{
      id: 'a1', type: 'pouch', label: '', quantity: 1, strength: 6, estimatedMg: 2.7, durationH: null,
      cost: null, craving: 5, mood: '', notes: '', timestamp: new Date(Date.now() - 30 * 60000).toISOString()
    }]));
    localStorage.setItem('nicotrack_settings_v1', JSON.stringify({ zoneMin: 5, alerts: true }));
  });
  await alertPage.reload();
  assert.match(await alertPage.textContent('#zoneInfo'), /In your target range/);
  await alertPage.clock.fastForward('04:00:00');
  await alertPage.waitForFunction(() => /under your 5 ng\/mL floor/.test(document.getElementById('toast').textContent));
  assert.match(await alertPage.textContent('#zoneInfo'), /Below your target range/);

  // Dark mode renders without errors.
  const dark = await browser.newContext({ colorScheme: 'dark' });
  const darkPage = await dark.newPage();
  darkPage.on('pageerror', e => errors.push('pageerror: ' + e.message));
  await darkPage.goto(base + '/index.html');
  await darkPage.click('[data-tab=stats]');
  assert.equal(await darkPage.evaluate(() => getComputedStyle(document.body).backgroundColor), 'rgb(11, 18, 32)');
  await dark.close();

  assert.deepEqual(errors, []);
  await browser.close();
  server.close();
  fs.rmSync(tmp, { recursive: true, force: true });
  console.log('browser smoke test passed');
})().catch(err => {
  console.error(err);
  process.exit(1);
});
