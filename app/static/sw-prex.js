// Intermediario de la app KnightCorp OS. Solo lo instala la app, con «Prepara auto sin red» encendido (startup.js);
// el Tesla y los navegadores normales no lo tienen. Todo va SIEMPRE primero a PREX, sin guardar nada: con red la
// página se comporta igual que sin intermediario. Solo cuando PREX no contesta (sin red, o el túnel caído) la misma
// petición se pide a la copia que lleva la app (https://appassets.androidplatform.net, LocalVoicebox), sin recargar
// la página.
const LOCAL = "https://appassets.androidplatform.net";
// Errores del túnel o de Cloudflare: PREX no está al otro lado. Un 500/503 de PREX es una respuesta de PREX y pasa tal cual.
const SIN_PREX = new Set([502, 504, 520, 521, 522, 523, 524, 525, 526, 530]);
let sinRed = false;

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));

function avisar(valor) {
    if (valor === sinRed) return;
    sinRed = valor;
    self.clients.matchAll().then((cs) => cs.forEach((c) => c.postMessage({ prexSinRed: valor })));
}

self.addEventListener("message", (e) => {
    if (e.data && e.data.prexEstado && e.source) e.source.postMessage({ prexSinRed: sinRed });
});

self.addEventListener("fetch", (e) => {
    const url = new URL(e.request.url);
    if (url.origin !== self.location.origin || url.pathname === "/sw-prex.js") return;
    e.respondWith(tramitar(e.request, url));
});

async function tramitar(req, url) {
    const navega = req.mode === "navigate";
    const copia = navega && req.method === "POST" ? req.clone() : null;
    try {
        const res = await fetch(req);
        if (!SIN_PREX.has(res.status)) {
            if (url.pathname.startsWith("/api/") || navega) avisar(false);
            return res;
        }
    } catch (_) { /* sin red: a la copia */ }
    if (req.signal && req.signal.aborted) return Response.error();
    let ruta = url.pathname + url.search;
    if (navega) {
        // La app entra con un POST a /auth/device y la página real en «next».
        if (copia) {
            try { ruta = (await copia.formData()).get("next") || "/"; } catch (_) { ruta = "/"; }
        }
        if (!ruta.startsWith("/") || ruta.startsWith("/auth/")) ruta = "/";
        // Como PREX: de /auth/device a la página de verdad, para que sus ficheros (static/…) se pidan desde «/».
        if (ruta !== url.pathname + url.search) {
            avisar(true);
            return Response.redirect(new URL(ruta, self.location.origin).href, 303);
        }
    }
    avisar(true);
    try {
        const r = await fetch(LOCAL + ruta, { cache: "no-store" });
        const h = new Headers(r.headers);
        h.set("X-Prex-Sin-Red", "1");
        return new Response(r.body, { status: r.status, statusText: r.statusText, headers: h });
    } catch (_) {
        return new Response(JSON.stringify({ ok: false, offline: true, error: "Sin conexión con el servidor" }),
            { status: 503, headers: { "Content-Type": "application/json", "X-Prex-Sin-Red": "1" } });
    }
}
