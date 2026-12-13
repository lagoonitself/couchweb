// Only the interface can be used offline. TV state and commands always go to the TV.
const cacheName = 'couchweb-remote-v1';
const shell = ['/', '/remote.css', '/remote.js', '/gestures.js', '/manrope.woff2',
  '/manifest.json', '/icon.png', '/icon.svg', '/icon-192.png', '/icon-512.png'];

self.addEventListener('install', event => {
  event.waitUntil(caches.open(cacheName).then(cache => cache.addAll(shell)));
});

self.addEventListener('activate', event => {
  event.waitUntil(caches.keys().then(keys => Promise.all(keys
    .filter(key => key.startsWith('couchweb-remote-') && key !== cacheName)
    .map(key => caches.delete(key)))));
});

self.addEventListener('fetch', event => {
  const request = event.request;
  const url = new URL(request.url);
  const path = url.pathname === '/index.html' ? '/' : url.pathname;
  if (request.method !== 'GET' || url.origin !== self.location.origin || !shell.includes(path)) return;
  event.respondWith(fetch(request).catch(() => caches.match(path, { cacheName })));
});
