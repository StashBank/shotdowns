const C = "svitlo-v1", SHELL = ["/", "/manifest.webmanifest", "/icon.svg"];
self.addEventListener("install", e => e.waitUntil(caches.open(C).then(c => c.addAll(SHELL))));
self.addEventListener("fetch", e => {
  const u = new URL(e.request.url);
  if (u.pathname.startsWith("/api/")) return;           // дані завжди з мережі
  e.respondWith(fetch(e.request).catch(() => caches.match(e.request)));
});
