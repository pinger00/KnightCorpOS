// Tesla page offline fallback. On bad coverage the phone's tunnel drops and a reload in the car
// landed on Cloudflare's error page, which never retries. Only page loads are intercepted: if the
// phone cannot be reached (network error or a Cloudflare 5xx), show «Reconectando…» and reload by
// itself as soon as PREX answers again. Everything else goes straight to the network, untouched.
'use strict';

const OFFLINE = `<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>PREX</title>
<style>html,body{margin:0;height:100%;background:#000;color:#c33;font:600 28px system-ui,sans-serif}
body{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px}
small{color:#777;font-weight:400;font-size:18px}</style></head><body>
<div>Reconectando con PREX…</div><small>Sin cobertura en el teléfono o en el coche. Vuelve sola.</small>
<script>
try{var r=JSON.parse(localStorage.getItem('prexRespaldo')||'null');
if(r&&r.local&&r.token&&r.hotspot&&Date.now()-r.t<6048e5)setTimeout(function(){location.replace(r.local+'#adopt='+r.token);},6000);}catch(e){}
(function retry(){setTimeout(function(){fetch('/api/auth/status',{cache:'no-store'})
.then(function(r){if(r.ok&&(r.headers.get('content-type')||'').indexOf('json')>=0)location.reload();else retry();})
.catch(retry);},3000);})();
</script></body></html>`;

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

function offline() {
    return new Response(OFFLINE, { status: 503, headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' } });
}

self.addEventListener('fetch', (event) => {
    if (event.request.mode !== 'navigate') return;
    event.respondWith(fetch(event.request).then((response) => {
        // Cloudflare answers 502/521/522/523/524/530 when the tunnel or the phone is gone.
        return response.status >= 500 ? offline() : response;
    }).catch(offline));
});
