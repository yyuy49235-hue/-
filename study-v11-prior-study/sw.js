const CACHE_NAME = 'study-pwa-v7-clean-bw';
const ASSETS = [
  './',
  './index.html',
  './manifest.json',
  './sounds/click.wav',
  './sounds/streak.wav',
  './sounds/focus-start.wav',
  './sounds/break-start.wav',
  './sounds/session-complete.wav'
];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE_NAME).then((c) => c.addAll(ASSETS)));
  self.skipWaiting();
});

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k)))
    )
  );
  self.clients.claim();
});

self.addEventListener('fetch', (e) => {
  e.respondWith(caches.match(e.request).then((res) => res || fetch(e.request)));
});
