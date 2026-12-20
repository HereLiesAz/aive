// The Aive's service worker: the web app opens again with no network.
//
// Every same-origin GET is tried on the network first and kept in one cache when it answers 200;
// when the network fails, the kept copy answers. Online, the keeper always gets the current build;
// offline, the last build they opened. Nothing else is cached: not other origins (provider and
// relay calls), not partial (Range) responses, not model files (.onnx, .gguf, .bin: large, and the
// memory layer keeps its own copies). The cache is named with a prefix so an older worker's cache
// is deleted on activate.
const CACHE_PREFIX = "aive-web-";
const CACHE_NAME = CACHE_PREFIX + "v1";
const NEVER_CACHED = /\.(onnx|gguf|bin|safetensors)$/i;

// True when a request for `url` (a URL string) with `method` and an optional `range` header may be
// kept, given the worker's own `origin`.
function shouldCache(url, method, range, origin) {
  if (method !== "GET" || range) return false;
  let parsed;
  try {
    parsed = new URL(url);
  } catch (_) {
    return false;
  }
  if (parsed.origin !== origin) return false;
  return !NEVER_CACHED.test(parsed.pathname);
}

if (typeof self !== "undefined" && typeof self.addEventListener === "function") {
  self.addEventListener("install", () => self.skipWaiting());
  self.addEventListener("activate", (event) => {
    event.waitUntil((async () => {
      const keys = await caches.keys();
      await Promise.all(
        keys.filter((k) => k.startsWith(CACHE_PREFIX) && k !== CACHE_NAME).map((k) => caches.delete(k)),
      );
      await self.clients.claim();
    })());
  });
  self.addEventListener("fetch", (event) => {
    const request = event.request;
    if (!shouldCache(request.url, request.method, request.headers.get("range"), self.location.origin)) return;
    event.respondWith((async () => {
      const cache = await caches.open(CACHE_NAME);
      try {
        const response = await fetch(request);
        if (response.status === 200) await cache.put(request, response.clone());
        return response;
      } catch (error) {
        const kept = await cache.match(request, { ignoreSearch: false });
        if (kept) return kept;
        // A reload of the page itself, offline, with a changed query: fall back to the start page.
        if (request.mode === "navigate") {
          const start = await cache.match(new URL("./", self.location.href).href);
          if (start) return start;
        }
        throw error;
      }
    })());
  });
}

if (typeof module !== "undefined") module.exports = { shouldCache, CACHE_PREFIX, CACHE_NAME };
