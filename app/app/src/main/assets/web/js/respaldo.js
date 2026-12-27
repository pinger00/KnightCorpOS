// Respaldo local del Tesla. Por el túnel (https): en cuanto el móvil confirma Tailscale y punto de acceso, salta
// a la dirección local (IP de Tailscale) con la misma sesión, sin pedir código; si el túnel cae antes, salta
// igual con lo guardado. En la local (http://100.x) se queda; solo vuelve al túnel si la local deja de
// responder.
(function () {
    'use strict';
    const KEY = 'prexRespaldo';
    const SEMANA = 7 * 24 * 3600 * 1000;
    const enLocal = location.protocol === 'http:' && /^100\./.test(location.hostname);

    const m = location.hash.match(/adopt=([A-Za-z0-9_-]{40,64})/);
    if (m) {
        history.replaceState(null, '', location.pathname + location.search);
        window.PREX_ADOPTANDO = fetch('/api/auth/adopt', {
            method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: m[1] }),
        }).catch(() => {});
    }

    function conTiempo(url, ms) {
        const ctl = new AbortController();
        const t = setTimeout(() => ctl.abort(), ms);
        return fetch(url, { cache: 'no-store', signal: ctl.signal }).finally(() => clearTimeout(t));
    }

    function respaldo() {
        return conTiempo('/api/respaldo', 5000).then(r => (r.ok ? r.json() : null)).catch(() => null);
    }

    function saltar() {
        let r = null;
        try { r = JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (_) {}
        if (r && r.local && r.token && r.hotspot && Date.now() - r.t < SEMANA) {
            location.replace(r.local + '#adopt=' + r.token);
            return true;
        }
        return false;
    }
    window.PrexRespaldo = { saltar };

    if (enLocal) {
        // La local va «inmediatamente» y sigue viva aunque caiga el túnel. Aquí se queda; solo si deja de
        // responder ~15 s (p. ej. Tailscale apagado) vuelve al túnel, cuya dirección da el propio móvil.
        let tunel = null, fallosL = 0;
        const leer = () => respaldo().then(i => { if (i && i.tunel) tunel = i.tunel; });
        leer();
        setInterval(leer, 60000);
        setInterval(() => {
            conTiempo('/api/auth/status', 4000).then(r => r.ok).catch(() => false).then(ok => {
                fallosL = ok ? 0 : fallosL + 1;
                if (fallosL >= 3 && tunel) location.replace(tunel.split('#')[0] + '#sinlocal');
            });
        }, 5000);
        return;
    }
    if (location.protocol !== 'https:') return;

    // Volvió de una local que no respondía: 10 min sin preferirla, para no rebotar entre las dos.
    if (location.hash.indexOf('sinlocal') >= 0) {
        try { localStorage.setItem('prexSinLocal', String(Date.now())); } catch (_) {}
        history.replaceState(null, '', location.pathname + location.search);
    }
    const pausaLocal = () => { try { return Date.now() - Number(localStorage.getItem('prexSinLocal') || 0) < 600000; } catch (_) { return false; } };

    const guardar = () => respaldo().then(i => {
        if (i && i.local && i.token) {
            try { localStorage.setItem(KEY, JSON.stringify({ local: i.local, token: i.token, hotspot: !!i.hotspot, t: Date.now() })); } catch (_) {}
            // Preferida: el móvil acaba de confirmar Tailscale y punto de acceso → a la local ya.
            if (i.hotspot && !pausaLocal()) location.replace(i.local + '#adopt=' + i.token);
        } else if (i) {
            try { localStorage.removeItem(KEY); } catch (_) {}   // sin Tailscale o sin sesión: no hay a dónde saltar
        }
    });
    setTimeout(guardar, 3000);
    setInterval(guardar, 60000);

    let fallos = 0;
    setInterval(() => {
        conTiempo('/api/auth/status', 4000)
            .then(r => r.ok && (r.headers.get('content-type') || '').includes('json'))
            .catch(() => false)
            .then(ok => {
                fallos = ok ? 0 : fallos + 1;
                if (fallos >= 3) saltar();
            });
    }, 5000);
})();
