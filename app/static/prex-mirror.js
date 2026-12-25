// Light cast to the Tesla: instead of a video of the voicebox (≈1.5 GB/h of mobile data), the phone
// sends the page once and then only what changes (LEDs, labels, buttons); the Tesla draws it itself.
// Active only inside the PREX app when «Ligero» is chosen (it adds PrexMirrorBridge).
(function () {
    "use strict";
    const bridge = window.PrexMirrorBridge;
    if (!bridge || typeof bridge.send !== "function") return;

    const compact = new URL(document.currentScript.src).searchParams.get("compact") === "1";
    // (por la LAN): the 50-66 ms pace saves mobile data; when the app says the Tesla is on the phone's
    // local address there is no data to save, so ~30 updates a second.
    const flushMs = () => {
        try { if (typeof bridge.fast === "function" && bridge.fast()) return 33; } catch (_) {}
        return compact ? 50 : 66;
    };
    const ledClasses = ["active", "on", "hot"];
    const gauges = ["kp-spd", "kp-rpm", "kp-set"];
    let leds = [], hiddenLeds = new WeakSet(), ledChanged = false;
    const pendingGauges = new Map();
    const withoutOpacity = style => (style || "").split(";").map(part => part.trim())
        .filter(part => part && !/^opacity\s*:/.test(part)).join(";");
    const withoutLedClasses = cls => (cls || "").split(/\s+/)
        .filter(name => name && !ledClasses.includes(name)).join(" ");

    function encodeLeds() {
        return btoa(leds.map(led => {
            const opacity = led.style.opacity;
            const brightness = opacity === "" ? 31 : Math.round(Math.max(0, Math.min(1, Number(opacity))) * 30);
            const flags = ledClasses.reduce((bits, name, i) => bits | (led.classList.contains(name) ? 32 << i : 0), 0);
            return String.fromCharCode(brightness | flags);
        }).join(""));
    }

    let nextId = 1;
    const pendingAttrs = new Map();   // id -> element whose class/style changed
    const pendingHtml = new Map();    // id -> element whose children or text changed
    let timer = null;
    let started = false;
    // Profile theme, voicebox style and button skin live on <html> as data-*; deltas carry only class and
    // style, so a change there resends the whole page (KARR's voicebox stayed red on the Tesla).
    let wholePage = false;
    // `hidden` travels as an inline display, which beats the copy's own [hidden] (the VOICE label).
    const hiddenTouched = new WeakSet();
    // (Guardian could not be scrolled on the Tesla): the finger scrolls the page here, on the phone, and the copy never
    // knew. The scroll travels as a negative margin of <body>: fixed and sticky bars stay where they belong.
    const conDesplazamiento = (style) => {
        const x = Math.round(window.scrollX), y = Math.round(window.scrollY);
        if (!x && !y) return style;
        return `${style}${style && !style.trim().endsWith(";") ? ";" : ""}margin-top:${-y}px !important;margin-left:${-x}px !important`;
    };
    // The same for areas that scroll inside the page (Guardian's row of buttons): their children travel shifted.
    const zonas = new Set();
    const anotarZona = (el) => {
        if (el === document.documentElement || el === document.body) return false;
        if (el.scrollLeft || el.scrollTop) { zonas.add(el); return true; }
        return zonas.delete(el);
    };
    const conZona = (el, style) => {
        const zona = el.parentElement;
        if (!zona || !zonas.has(zona)) return style;
        const propia = getComputedStyle(el).transform;
        return `${style}${style && !style.trim().endsWith(";") ? ";" : ""}transition:none !important;`
            + `transform:translate(${-Math.round(zona.scrollLeft)}px,${-Math.round(zona.scrollTop)}px)`
            + `${propia && propia !== "none" ? " " + propia : ""} !important`;
    };
    const moverZonas = (raiz, copia) => {
        for (const zona of zonas) {
            if (!zona.isConnected) { zonas.delete(zona); continue; }
            if (!raiz.contains(zona)) continue;
            for (const hijo of zona.children) {
                const id = idOf(hijo), doble = id && copia.querySelector(`[data-mid="${id}"]`);
                if (doble) doble.setAttribute("style", mirrorStyle(hijo));
            }
        }
    };
    const mirrorStyle = (el) => {
        let style = conZona(el, el.getAttribute("style") || "");
        if (el === document.body) style = conDesplazamiento(style);
        if (!hiddenTouched.has(el)) return style;
        return `${style}${style && !style.trim().endsWith(";") ? ";" : ""}display:${el.hidden ? "none" : getComputedStyle(el).display}`;
    };

    const idOf = (el) => {
        if (!el.dataset) return null;
        if (!el.dataset.mid) el.dataset.mid = String(nextId++);
        return el.dataset.mid;
    };
    const tag = (root) => {
        if (root.nodeType !== 1) return;
        idOf(root);
        root.querySelectorAll("*").forEach(idOf);
    };

    function snapshot() {
        tag(document.documentElement);
        pendingAttrs.clear(); pendingHtml.clear(); pendingGauges.clear();
        ledChanged = false;
        if (compact) {
            leds = [];
            hiddenLeds = new WeakSet();
            for (const led of document.querySelectorAll(".led")) {
                if (!led.getClientRects().length || getComputedStyle(led).visibility === "hidden") {
                    delete led.dataset.prexLed;
                    hiddenLeds.add(led);
                } else {
                    led.dataset.prexLed = leds.length;
                    leds.push(led);
                }
            }
        }
        zonas.clear();
        if (document.body) document.body.querySelectorAll("*").forEach(anotarZona);
        const copy = document.documentElement.cloneNode(true);
        moverZonas(document.documentElement, copy);
        copy.querySelectorAll("script, iframe, video, audio").forEach((n) => n.remove());
        // A modal dialog lives above the page; the copy has no script to raise it, so it is placed by style.
        copy.querySelectorAll("dialog[open]").forEach((d) => {
            const real = document.querySelector(`dialog[data-mid="${d.dataset.mid}"]`);
            if (real && real.matches(":modal")) d.setAttribute("style", `${mirrorStyle(real)};position:fixed;inset:0;margin:auto;height:fit-content;z-index:2147483000;box-shadow:0 0 0 100vmax rgba(0,0,0,.6)`);
        });
        const cuerpo = copy.querySelector("body");
        if (cuerpo && (window.scrollX || window.scrollY)) cuerpo.setAttribute("style", mirrorStyle(document.body));
        const head = copy.querySelector("head");
        if (head) {
            const base = document.createElement("base");
            base.href = document.baseURI;   // styles and images keep loading from PREX
            head.prepend(base);
        }
        bridge.send(JSON.stringify({
            type: "vbMirror", t: "s", w: window.innerWidth, h: window.innerHeight,
            html: "<!doctype html>" + copy.outerHTML,
        }));
    }

    function flush() {
        timer = null;
        if (wholePage) { wholePage = false; snapshot(); return; }
        if (!pendingAttrs.size && !pendingHtml.size && !pendingGauges.size && !ledChanged) return;
        const a = [], h = [];
        for (const [id, el] of pendingHtml) {
            if (!el.isConnected) continue;
            tag(el);
            const copy = el.cloneNode(true);
            moverZonas(el, copy);
            copy.querySelectorAll("script, iframe, video, audio").forEach((n) => n.remove());
            h.push([id, copy.innerHTML]);
        }
        for (const [id, el] of pendingAttrs) {
            // Also when its text changed in the same turn: the html sent is only its inside, not its own class.
            if (!el.isConnected) continue;
            a.push([id, el.getAttribute("class") || "", mirrorStyle(el)]);
        }
        pendingAttrs.clear(); pendingHtml.clear();
        const msg = { type: "vbMirror", t: "d", a, h };
        if (compact && ledChanged) msg.l = encodeLeds();
        if (pendingGauges.size) msg.g = Object.fromEntries(pendingGauges);
        ledChanged = false;
        pendingGauges.clear();
        bridge.send(JSON.stringify(msg));
    }

    const schedule = () => { if (!timer) timer = setTimeout(flush, flushMs()); };

    const observer = new MutationObserver((records) => {
        for (const r of records) {
            if (r.type === "attributes") {
                // «open»: a dialog or a details block; the deltas only carry class and style.
                if (r.attributeName === "open" || r.target === document.documentElement && r.attributeName.startsWith("data-")) {
                    wholePage = true;
                    continue;
                }
                if (compact && r.attributeName === "data-prex-rpm" && r.target.id === "kp-arc") {
                    pendingGauges.set("kp-arc", r.target.getAttribute(r.attributeName) || "");
                    continue;
                }
                if (compact && r.oldValue === r.target.getAttribute(r.attributeName)) continue;
                if (compact && hiddenLeds.has(r.target) && ["style", "class"].includes(r.attributeName)) continue;
                if (compact && leds[Number(r.target.dataset?.prexLed)] === r.target) {
                    if (r.attributeName === "style" || r.attributeName === "class") ledChanged = true;
                    const current = r.target.getAttribute(r.attributeName);
                    if (r.attributeName === "style" && withoutOpacity(r.oldValue) === withoutOpacity(current) ||
                        r.attributeName === "class" && withoutLedClasses(r.oldValue) === withoutLedClasses(current)) {
                        continue;
                    }
                }
                if (r.attributeName === "hidden") hiddenTouched.add(r.target);
                const id = idOf(r.target);
                if (id) pendingAttrs.set(id, r.target);
            } else {
                const parent = r.type === "characterData" ? r.target.parentElement : r.target;
                if (compact && parent && gauges.includes(parent.id) && parent.childElementCount === 0) {
                    pendingGauges.set(parent.id, parent.textContent);
                    continue;
                }
                const id = parent && idOf(parent);
                if (id) pendingHtml.set(id, parent);
            }
        }
        schedule();
    });

    function start() {
        if (started) return;
        started = true;
        snapshot();
        observer.observe(document.documentElement, {
            subtree: true, childList: true, characterData: true,
            attributes: true, attributeOldValue: compact, attributeFilter: ["class", "style", "hidden", "open", "src", "data-theme", "data-vbstyle", "data-btnskin", "data-modebtn", "data-prex-rpm"],
        });
    }

    window.PrexMirror = { snapshot: () => (started ? snapshot() : start()) };
    if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
    else start();
    window.addEventListener("resize", () => started && snapshot());
    window.addEventListener("scroll", (e) => {
        if (!started || !document.body) return;
        const zona = e.target;
        if (zona === document || zona === document.documentElement || zona === document.body) {
            pendingAttrs.set(idOf(document.body), document.body);
        } else if (zona.nodeType === 1 && anotarZona(zona)) {
            for (const hijo of zona.children) { const id = idOf(hijo); if (id) pendingAttrs.set(id, hijo); }
        } else return;
        schedule();
    }, { capture: true, passive: true });
})();
