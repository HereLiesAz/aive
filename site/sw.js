// Retires the service worker the puppet-rig editor installed at the Pages root (scope /aive/).
// That worker served its own index.html cache-first, so without this a returning visitor would keep
// seeing the editor instead of this page. When the browser fetches this script as the update, the
// new worker deletes the editor's caches (only those named puppet-rig-*), unregisters itself and
// reloads any open page so it is served from the network. The intro page registers no worker.
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter((k) => k.startsWith('puppet-rig-')).map((k) => caches.delete(k)));
    await self.registration.unregister();
    const windows = await self.clients.matchAll({ type: 'window' });
    windows.forEach((client) => client.navigate(client.url));
  })());
});
