// Minimal service worker: caches the app shell and hashed assets so OLChat opens offline (data syncs when online).
const CACHE = 'olchat-web-v1';
const SHELL = ['./', './index.html', './manifest.webmanifest', './icon.svg', './icon-192.png', './icon-512.png'];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys().then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim()),
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  const p = url.pathname;
  const isAsset = /\.(?:js|css|svg|png|jpg|jpeg|webp|woff2?|webmanifest)$/i.test(p);
  const isNavigate = req.mode === 'navigate';
  // Never intercept API endpoints or the AI stream (but allow cached web assets under /olchat-api/web/assets/).
  const isWebAsset = /\/web\/assets\//.test(p) || /^\/olchat\/assets\//.test(p);
  if (!isWebAsset && p.includes('/olchat-api/')) return;

  if (isNavigate) {
    event.respondWith(
      fetch(req).then((res) => { const copy = res.clone(); caches.open(CACHE).then((c) => c.put('./index.html', copy)); return res; })
        .catch(() => caches.match('./index.html').then((hit) => hit || caches.match('./'))),
    );
    return;
  }
  if (!isAsset) return;
  event.respondWith(
    caches.match(req).then((hit) => hit || fetch(req).then((res) => {
      if (res.ok && isWebAsset) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(req, copy)); }
      return res;
    })),
  );
});
