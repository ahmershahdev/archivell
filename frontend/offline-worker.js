const cacheName = 'archivell-offline-%%BUILD_ID%%';
const shell = ['/offline.html', '/offline.js', '/site.css', '/archivell.svg'];

self.addEventListener('install', event => {
  event.waitUntil(caches.open(cacheName).then(cache => cache.addAll(shell)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', event => {
  event.waitUntil(caches.keys().then(keys => Promise.all(
    keys.filter(key => key.startsWith('archivell-offline-') && key !== cacheName)
      .map(key => caches.delete(key)),
  )).then(() => self.clients.claim()));
});

self.addEventListener('fetch', event => {
  const { request } = event;
  const url = new URL(request.url);
  if (request.method !== 'GET' || url.origin !== self.location.origin) return;
  if (request.mode === 'navigate' && (url.pathname === '/' || url.pathname.startsWith('/workspace'))) {
    event.respondWith(fetch(request).then(response => {
      if (response.status >= 500) return caches.match('/offline.html', { cacheName }).then(cached => cached ?? response);
      return response;
    }).catch(async () => (await caches.match('/offline.html', { cacheName })) ?? Response.error()));
  } else if (shell.includes(url.pathname)) {
    event.respondWith(fetch(request).catch(async () => (await caches.match(url.pathname, { cacheName })) ?? Response.error()));
  }
});
