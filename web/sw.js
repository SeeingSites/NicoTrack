// Service worker for offline use / installable PWA.
// Network-first: updates show up as soon as you are online; the cache is the offline fallback.
const CACHE = 'nicotrack-v5';
const ASSETS = [
  './',
  './index.html',
  './styles.css',
  './core.js',
  './app.js',
  './vendor/chart.umd.js',
  './manifest.json',
  './icons/icon.svg',
  './icons/icon-192.png',
  './icons/icon-512.png',
  './icons/apple-touch-icon.png'
];

self.addEventListener('install', e => {
  e.waitUntil(
    caches.open(CACHE).then(cache => cache.addAll(ASSETS)).then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys().then(keys => Promise.all(
      keys.filter(k => k !== CACHE).map(k => caches.delete(k))
    )).then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== self.location.origin) return;
  e.respondWith(
    fetch(req).then(res => {
      if (res.ok) {
        const copy = res.clone();
        caches.open(CACHE).then(cache => cache.put(req, copy));
      }
      return res;
    }).catch(() => caches.match(req, { ignoreSearch: true }).then(hit => hit || caches.match('./index.html')))
  );
});

// Schedule the two ahead-of-time alerts so they arrive with the page closed.
// The page republishes this list about once a minute. Pending schedules are
// updated in place. A notification already in the tray is left alone.
// Only installed Chromium has TimestampTrigger.
function alertKind(tag) {
  if (typeof tag !== 'string') return '';
  if (tag === 'nicotrack-floor' || tag.startsWith('nicotrack-floor:')) return 'nicotrack-floor';
  if (tag === 'nicotrack-cutoff' || tag.startsWith('nicotrack-cutoff:')) return 'nicotrack-cutoff';
  return '';
}

function pendingAt(n) {
  const trigger = n && n.showTrigger;
  if (trigger && typeof trigger.timestamp === 'number') return trigger.timestamp;
  const at = n && n.data && n.data.at;
  return typeof at === 'number' ? at : null;
}

self.addEventListener('message', e => {
  const data = e.data || {};
  if (data.type !== 'schedule-alerts') return;

  e.waitUntil((async () => {
    let existing = [];
    try {
      existing = await self.registration.getNotifications({ includeTriggered: true });
    } catch (err) {
      try { existing = await self.registration.getNotifications(); } catch (e2) { existing = []; }
    }

    const wanted = [];
    for (const item of (Array.isArray(data.alerts) ? data.alerts : [])) {
      if (!item || !alertKind(item.tag) || typeof item.title !== 'string'
          || !Number.isFinite(item.at)) continue;
      wanted.push(item);
    }
    const keep = new Set(wanted.map(item => item.tag + ':' + item.at));
    const now = Date.now();
    for (const n of existing) {
      if (!alertKind(n && n.tag)) continue;
      const at = pendingAt(n);
      if (typeof at !== 'number' || at <= now) continue;
      if (keep.has(n.tag) || keep.has(alertKind(n.tag) + ':' + at)) continue;
      try { n.close(); } catch (err) { /* ignore */ }
    }
    if (typeof TimestampTrigger !== 'function') return;

    const still = new Set();
    for (const n of existing) {
      if (!alertKind(n && n.tag)) continue;
      const at = pendingAt(n);
      if (typeof at === 'number' && at > now) still.add(alertKind(n.tag) + ':' + at);
    }
    for (const item of wanted) {
      const key = item.tag + ':' + item.at;
      if (still.has(key)) continue;
      try {
        await self.registration.showNotification(item.title, {
          body: item.body,
          tag: key,
          icon: 'icons/icon-192.png',
          data: { at: item.at },
          showTrigger: new TimestampTrigger(item.at)
        });
      } catch (err) {
        // Advertises TimestampTrigger but refuses it outside an installed app.
      }
    }
  })());
});
