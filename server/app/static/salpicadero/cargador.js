// KITT dashboard panels around the voicebox. OFF by default: with nothing stored in this browser the function
// returns on its first lines and the page is exactly as before. ?paneles=1 all four panels, remembered in
// this browser ?paneles=vel,rpm only those (vel, rpm, aut, mod) ?paneles=carrusel móvil: voicebox en el
// centro y, deslizando, dos paneles a cada lado ?paneles=0 off again
// Nothing of the voicebox is moved or replaced: the panels are added as siblings of .container, and a failure
// at any step leaves the page untouched (the class that changes the layout is set last).
(() => {
    let cfg = null;
    try {
        const asked = new URLSearchParams(location.search).get("paneles");
        if (asked !== null) {
            if (asked === "0" || asked === "off") localStorage.removeItem("prex_paneles");
            else localStorage.setItem("prex_paneles", asked === "1" ? "todos" : asked);
        }
        cfg = localStorage.getItem("prex_paneles");
    } catch (_) { return; }
    if (!cfg) return;

    const base = (document.currentScript && document.currentScript.src || "").replace(/cargador\.js.*$/, "");
    const VERSION = "20261222rev";
    const carrusel = cfg === "carrusel";
    const show = cfg === "todos" || carrusel ? null : new Set(cfg.split(",").map(s => s.trim()));
    const container = document.querySelector("body > .container");
    if (!base || !container) return;

    // (luego: «voicebox está en el centro y es la que se queda siempre. Si desplazas a la izquierda tienes dos paneles
    // nuevos y a la derecha otros dos»). Nada del voicebox se mueve: queda debajo como pantalla del centro
    // (transparente); los paneles van de dos en dos en pantallas negras a cada lado, encima.
    const montarCarrusel = (panels) => {
        const root = document.documentElement;
        const caja = document.createElement("div"); caja.id = "kp-carrusel";
        const pista = document.createElement("div"); pista.id = "kp-pista";
        panels.filter(p => p.classList.contains("kp-off")).forEach(p => p.remove());
        const visibles = panels.filter(p => !p.classList.contains("kp-off"));
        const pagina = (lista) => {
            const pg = document.createElement("div"); pg.className = "kp-pagina";
            lista.forEach(p => { pg.appendChild(p); p.style.display = ""; });
            return pg;
        };
        const centro = document.createElement("div"); centro.className = "kp-pagina kp-vb";
        // Como en el Tesla: velocidad y rpm a un lado; autonomía y módulos al otro.
        const izquierda = visibles.slice(0, 2), derecha = visibles.slice(2);
        if (izquierda.length) pista.appendChild(pagina(izquierda));
        pista.appendChild(centro);
        if (derecha.length) pista.appendChild(pagina(derecha));
        const inicio = [...pista.children].indexOf(centro);
        caja.appendChild(pista);
        const puntos = document.createElement("div"); puntos.id = "kp-puntos";
        const n = pista.children.length;
        for (let k = 0; k < n; k++) puntos.appendChild(document.createElement("i"));
        document.body.appendChild(caja); document.body.appendChild(puntos);
        root.classList.add("prex-carrusel");
        // Cada panel con su ancho de diseño del coche (620 px, más si su contenido lo pide) y escalado entero; los dos de
        // la pantalla, lo más grandes que quepan juntos a lo ancho y a lo alto: así no se corta nada.
        const ajustar = (pg) => {
            const ps = pg ? [...pg.children] : [];
            if (!ps.length || pg.classList.contains("kp-vb") || !pg.clientHeight) return;
            pg.style.setProperty("--kp-mz", "1");
            pg.style.setProperty("--kp-mw", "620px");
            const ancho = Math.max(620, ...ps.map(p => p.scrollWidth));
            pg.style.setProperty("--kp-mw", ancho + "px");
            const alto = () => ps.reduce((a, p) => a + p.getBoundingClientRect().height, 0) + 14 * (ps.length - 1);
            for (let z = Math.min(1.2, (pg.clientWidth - 20) / ancho); z >= 0.25; z -= 0.01) {
                pg.style.setProperty("--kp-mz", z.toFixed(3));
                if (alto() <= pg.clientHeight - 112) break;
            }
        };
        let i = 0;
        const ir = (k) => {
            i = Math.max(0, Math.min(n - 1, k));
            root.style.setProperty("--kp-i", i);
            [...puntos.children].forEach((d, j) => d.classList.toggle("on", j === i));
            ajustar(pista.children[i]);
        };
        let x0 = null, y0 = 0;
        document.addEventListener("touchstart", e => {
            if (e.touches.length !== 1) { x0 = null; return; }
            x0 = e.touches[0].clientX; y0 = e.touches[0].clientY;
        }, { passive: true, capture: true });
        document.addEventListener("touchend", e => {
            if (x0 === null) return;
            const t = e.changedTouches[0], dx = t.clientX - x0, dy = t.clientY - y0;
            x0 = null;
            if (Math.abs(dx) > 60 && Math.abs(dx) > 2 * Math.abs(dy)) ir(i + (dx < 0 ? 1 : -1));
        }, { passive: true, capture: true });
        let t = null;
        window.addEventListener("resize", () => { clearTimeout(t); t = setTimeout(() => { [...pista.children].forEach(ajustar); }, 200); });
        window.PrexCarrusel = { ir, total: n, centro: inicio };
        ir(inicio);
        [...pista.children].forEach(ajustar);
    };

    fetch(base + "paneles.html?v=" + VERSION)
        .then(r => r.ok ? r.text() : Promise.reject(new Error("paneles.html " + r.status)))
        .then(html => new Promise((resolve, reject) => {
            const css = document.createElement("link");
            css.rel = "stylesheet"; css.href = base + "salpicadero.css?v=" + VERSION;
            css.onload = () => resolve(html); css.onerror = () => reject(new Error("salpicadero.css"));
            document.head.appendChild(css);
        }))
        .then(html => {
            const holder = document.createElement("div");
            holder.innerHTML = html;
            const panels = [...holder.querySelectorAll(".kp-panel")];
            panels.forEach(p => {
                if (show && !show.has(p.dataset.panel)) p.classList.add("kp-off");
                p.style.display = "none";   // hidden until the layout class is set, so the voicebox never jumps
                container.parentNode.insertBefore(p, container);
            });
            const js = document.createElement("script");
            js.src = base + "salpicadero.js?v=" + VERSION;
            js.onload = () => {
                document.documentElement.classList.add("prex-paneles");
                if (carrusel) return montarCarrusel(panels);
                panels.forEach(p => { p.style.display = ""; });
                // A fixed size was too small on one screen and cut the bottom panels on the car's. The voicebox takes
                // the biggest size (up to x1.3) at which everything still fits the screen's height. When the voicebox at
                // its smallest still did not fit, nothing else shrank and the bottom pair stayed cut; and it was only
                // measured on load and on a window resize, not when the voicebox itself changed size later. Now the
                // panels shrink too, and any size change of the voicebox or the visible area measures again.
                let fitting = false;
                const fit = () => {
                    if (fitting) return; fitting = true;
                    const root = document.documentElement, fits = () => document.body.scrollHeight <= window.innerHeight + 1;
                    try {
                        // Two steps:
                        // 1) panels at their readable size (.9) and the voicebox as big as the remaining height allows,
                        //    from x1.45 down to x0.75;
                        // 2) if not even that fits, everything shrinks together. The voicebox keeps at least x1.15 while
                        //    the panels can still give a little (down to .76), and only then everything shrinks.
                        const KP = 0.9, KP_MIN = 0.62, VB_MIN = 0.95;   // Real car screen 801x1025 (log)
                        root.style.setProperty("--kp-z", KP.toFixed(3));
                        for (let vb = 1.45; vb >= VB_MIN; vb -= 0.02) {
                            root.style.setProperty("--vb-z", vb.toFixed(3));
                            if (fits()) return;
                        }
                        root.style.setProperty("--vb-z", VB_MIN.toFixed(3));
                        for (let kp = KP; kp >= KP_MIN; kp -= 0.01) {
                            root.style.setProperty("--kp-z", kp.toFixed(3));
                            if (fits()) return;
                        }
                        for (let f = 1; f >= 0.3; f -= 0.02) {
                            root.style.setProperty("--vb-z", (VB_MIN * f).toFixed(3));
                            root.style.setProperty("--kp-z", (KP_MIN * f).toFixed(3));
                            if (fits()) return;
                        }
                    } finally { fitting = false; }
                };
                // With bigger panels the «?» button sat on panel 3. It goes to the free space left of FUEL (the
                // voicebox's bottom-left button), vertically centred on it; back to its corner if FUEL is missing.
                const placeHelp = () => {
                    const help = document.getElementById("btn-help"), fuel = document.getElementById("btn-fuel");
                    if (!help || !fuel) return;
                    const f = fuel.getBoundingClientRect();
                    if (!f.width) { help.style.left = help.style.top = help.style.bottom = ""; return; }
                    help.style.left = Math.max(8, f.left - help.offsetWidth - 40) + "px";
                    help.style.top = Math.round(f.top + (f.height - help.offsetHeight) / 2) + "px";
                    help.style.bottom = "auto";
                };
                // The car's real screen size and the zoom chosen, in PREX's log («Voicebox navegador: accion=salpicadero»), so the
                // layout is tuned to the real screen instead of a guess. Only when it changes.
                let lastReport = "";
                const report = () => {
                    const st = getComputedStyle(document.documentElement);
                    const txt = `${innerWidth}x${innerHeight} dpr ${devicePixelRatio} vb ${st.getPropertyValue("--vb-z").trim()} kp ${st.getPropertyValue("--kp-z").trim()}`;
                    if (txt === lastReport) return; lastReport = txt;
                    fetch("/api/voicebox/action-result", { method: "POST", headers: { "Content-Type": "application/json" },
                        body: JSON.stringify({ action: { client_action: "salpicadero", action: "tamaño" }, result: { ok: true, message: txt } }) }).catch(() => {});
                };
                const fitAll = () => { fit(); placeHelp(); report(); };
                fitAll();
                let t = null;
                const later = () => { clearTimeout(t); t = setTimeout(fitAll, 200); };
                window.addEventListener("resize", later);
                if (window.visualViewport) window.visualViewport.addEventListener("resize", later);
                if (window.ResizeObserver) new ResizeObserver(later).observe(container);
                // The car's browser does not always fire resize when enlarged: check the visible size every second and
                // fit again if it changed.
                let lastW = innerWidth, lastH = innerHeight;
                setInterval(() => { if (innerWidth !== lastW || innerHeight !== lastH) { lastW = innerWidth; lastH = innerHeight; fitAll(); } }, 1000);
                window.dispatchEvent(new Event("resize"));   // the status line measures its width once visible
            };
            js.onerror = () => panels.forEach(p => p.remove());
            document.body.appendChild(js);
        })
        .catch(e => console.warn("Paneles del salpicadero no cargados:", e));
})();
