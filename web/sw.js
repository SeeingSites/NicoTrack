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

// Schedule the two ahead-of-time alerts so they arrive with the page closed; repeated
// calls replace the previous ones. Only installed Chromium has TimestampTrigger.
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
    for (const n of existing) {
      if (n && (n.tag === 'nicotrack-floor' || n.tag === 'nicotrack-cutoff')) {
        try { n.close(); } catch (err) { /* ignore */ }
      }
    }
    if (typeof TimestampTrigger !== 'function') return;

    for (const item of (Array.isArray(data.alerts) ? data.alerts : [])) {
      if (!item || typeof item.tag !== 'string' || typeof item.title !== 'string'
          || !Number.isFinite(item.at)) continue;
      try {
        await self.registration.showNotification(item.title, {
          body: item.body, tag: item.tag, icon: 'icons/icon-192.png',
          showTrigger: new TimestampTrigger(item.at)
        });
      } catch (err) {
        // Advertises TimestampTrigger but refuses it outside an installed app.
      }
    }
  })());
});
