const C = "svitlo-v13";
const DATA = "svitlo-data-v1";
const SHELL = ["/", "/login.html", "/account.html", "/manifest.webmanifest", "/icon.svg", "/icon-192.png", "/icon-512.png", "/icon-maskable-192.png", "/icon-maskable-512.png", "/apple-touch-icon.png"];
const DATA_PATH = new Set(["/api/lookup", "/api/cities", "/api/streets", "/api/houses"]);

self.addEventListener("install", e => e.waitUntil(
  caches.open(C).then(async c => {
    await Promise.all(SHELL.map(async url => {
      const res = await fetch(url, {cache: "reload"});
      if (!res.ok) throw new Error(url);
      await c.put(url, res);
    }));
  }).then(() => self.skipWaiting())
));
self.addEventListener("activate", e => e.waitUntil(
  caches.keys()
    .then(keys => Promise.all(keys.filter(k => k !== C && k !== DATA).map(k => caches.delete(k))))
    .then(() => self.clients.claim())
));

function cachedResponse(hit) {
  const headers = new Headers(hit.headers);
  headers.set("X-Svitlo-Cached", "1");
  return hit.blob().then(body => new Response(body, {status: hit.status, statusText: hit.statusText, headers}));
}

async function networkFirstData(req) {
  const cache = await caches.open(DATA);
  try {
    const res = await fetch(req);
    if (res.ok) cache.put(req, res.clone()).catch(() => {});
    return res;
  } catch (err) {
    const hit = await cache.match(req);
    if (hit) return cachedResponse(hit);
    throw err;
  }
}

async function networkFirstShell(req) {
  const path = new URL(req.url).pathname;
  const cache = await caches.open(C);
  const network = fetch(req.url, {cache: "reload", credentials: "same-origin"}).then(res => {
    if (res.ok) cache.put(path, res.clone()).catch(() => {});
    return res;
  });
  network.catch(() => {});
  try {
    // Після сну телефона запит може зависнути, тож за 4 с беремо збережену сторінку.
    const slow = new Promise(done => setTimeout(done, 4000));
    const res = await Promise.race([network, slow]);
    if (res) return res;
    return await cache.match(path) || await network;
  } catch (err) {
    const hit = await cache.match(req) || await cache.match(path);
    if (hit) return hit;
    if (req.mode === "navigate") {
      const home = await cache.match("/");
      if (home) return home;
    }
    throw err;
  }
}

self.addEventListener("fetch", e => {
  const u = new URL(e.request.url);
  if (e.request.method !== "GET" || u.origin !== self.location.origin) return;
  if (u.pathname === "/sw.js") return;
  if (DATA_PATH.has(u.pathname)) {
    e.respondWith(networkFirstData(e.request));
    return;
  }
  if (u.pathname.startsWith("/api/")) return;
  e.respondWith(networkFirstShell(e.request));
});
