/**
 * Light cast (PREX): the phone sends the voicebox page once and then only what changes; this draws it
 * here instead of decoding a video (≈1.5 GB/h of mobile data). The page is shown at the phone's own
 * size and scaled to fit, so touches map exactly as in video mode. The video path stays untouched:
 * the phone keeps sending frames until this confirms it is drawing ({vbMirror ok}).
 * */
(function () {
    'use strict';
    let frame = null, overlay = null, touch = null, size = null, socketRef = null;

    const ledClasses = ['active', 'on', 'hot'];
    const gaugeIds = ['kp-spd', 'kp-rpm', 'kp-set', 'kp-arc'];
    let loading = false, pendingLeds = null, drawing = null;
    let loadedHead = null;
    const waitingAttrs = new Map(), waitingHtml = new Map(), waitingGauges = new Map();

    function renderLeds() {
        drawing = null;
        const doc = frame && frame.contentDocument;
        if (!doc || loading || pendingLeds === null) return;
        const bytes = pendingLeds;
        pendingLeds = null;
        for (const led of doc.querySelectorAll('[data-prex-led]')) {
            const index = Number(led.dataset.prexLed);
            if (!Number.isInteger(index) || index < 0 || index >= bytes.length) continue;
            const value = bytes.charCodeAt(index), brightness = value & 31;
            const opacity = brightness === 31 ? '' : String(brightness / 30);
            if (led.style.opacity !== opacity) led.style.opacity = opacity;
            ledClasses.forEach((name, bit) => led.classList.toggle(name, !!(value & (32 << bit))));
        }
    }

    function drawRpmArc(element, value) {
        if (!/^\d{1,2},[01]$/.test(value)) return;
        const [lit, v8] = value.split(',').map(Number);
        const segments = element.querySelectorAll('rect');
        if (lit > segments.length) return;
        const palette = [['#5dd35d', '#1c331c'], ['#f0a53a', '#3a2e14'], ['#ff4a5a', '#3a1416']];
        const limits = v8 ? [3500 / 6000, 4600 / 6000] : [6000 / 12000, 9000 / 12000];
        segments.forEach((segment, i) => {
            const position = (i + 0.5) / segments.length;
            const zone = position < limits[0] ? 0 : position < limits[1] ? 1 : 2;
            const color = palette[zone][i < lit ? 0 : 1];
            if (segment.getAttribute('fill') !== color) segment.setAttribute('fill', color);
        });
    }

    function applyCompact(msg, doc) {
        if (typeof msg.l === 'string' && msg.l.length <= 1024) {
            pendingLeds = atob(msg.l);
            if (drawing === null) drawing = requestAnimationFrame(renderLeds);
        }
        if (!msg.g) return;
        for (const id of gaugeIds) {
            const value = msg.g && msg.g[id], element = doc.getElementById(id);
            if (!element || typeof value !== 'string' || value.length > 12) continue;
            if (id === 'kp-arc') drawRpmArc(element, value);
            else if (element.textContent !== value) element.textContent = value;
        }
    }

    function waitForPage(msg) {
        for (const entry of msg.a || []) waitingAttrs.set(entry[0], entry);
        for (const entry of msg.h || []) waitingHtml.set(entry[0], entry);
        for (const id of gaugeIds) if (typeof msg.g?.[id] === 'string') waitingGauges.set(id, msg.g[id]);
        if (typeof msg.l === 'string' && msg.l.length <= 1024) pendingLeds = atob(msg.l);
    }

    function ensureLayer() {
        if (frame) return;
        const pane = document.getElementById('stream-pane') || document.body;
        frame = document.createElement('iframe');
        frame.id = 'mirror-frame';
        frame.setAttribute('sandbox', 'allow-same-origin');   // the copy carries no scripts
        frame.style.cssText = 'position:absolute;left:0;top:0;border:0;transform-origin:0 0;background:#000;z-index:5;pointer-events:none;';
        overlay = document.createElement('div');
        overlay.id = 'mirror-touch';
        overlay.style.cssText = 'position:absolute;z-index:6;touch-action:none;';
        pane.appendChild(frame);
        pane.appendChild(overlay);
        // Passive and in capture: the touch still travels to the phone exactly as before.
        overlay.addEventListener('pointerdown', (e) => pressFeedback(e.clientX, e.clientY), { capture: true, passive: true });
        window.addEventListener('resize', fit);
    }

    // The copy is right here, so the button under the finger glows at once, without waiting for the
    // round trip to the phone; it only says «touch received», the button's real state still comes from
    // the phone.
    function pressFeedback(clientX, clientY) {
        const doc = frame && frame.contentDocument;
        if (!doc || !size) return;
        const box = overlay.getBoundingClientRect();
        const scale = box.width / size.w;
        if (!scale) return;
        const hit = doc.elementFromPoint((clientX - box.left) / scale, (clientY - box.top) / scale);
        const button = hit && hit.closest('button, [id^="btn-"]');
        if (!button) return;
        const r = button.getBoundingClientRect();
        const glow = document.createElement('div');
        glow.className = 'mirror-press';
        glow.style.cssText = `position:absolute;left:${r.left * scale}px;top:${r.top * scale}px;width:${r.width * scale}px;`
            + `height:${r.height * scale}px;border-radius:6px;pointer-events:none;transition:opacity .3s;`
            + 'box-shadow:0 0 0 3px rgba(255,255,255,.9),0 0 18px 4px rgba(255,255,255,.55);background:rgba(255,255,255,.18);';
        overlay.appendChild(glow);
        setTimeout(() => { glow.style.opacity = '0'; }, 250);
        setTimeout(() => glow.remove(), 600);
    }

    function fit() {
        if (!frame || !size) return;
        const pane = frame.parentElement.getBoundingClientRect();
        const scale = Math.min(pane.width / size.w, pane.height / size.h);
        const left = (pane.width - size.w * scale) / 2, top = (pane.height - size.h * scale) / 2;
        frame.style.width = size.w + 'px';
        frame.style.height = size.h + 'px';
        frame.style.transform = `translate(${left}px, ${top}px) scale(${scale})`;
        Object.assign(overlay.style, {
            left: left + 'px', top: top + 'px', width: size.w * scale + 'px', height: size.h * scale + 'px',
        });
    }

    function attachTouch(socket) {
        if (touch && socketRef === socket) return;
        if (touch) touch.destroy();
        socketRef = socket;
        socket.addEventListener('close', () => {
            if (socketRef !== socket) return;
            pendingLeds = null;
            const doc = frame && frame.contentDocument;
            if (!doc?.querySelector('[data-prex-led]')) return;
            for (const led of doc.querySelectorAll('[data-prex-led]')) {
                led.style.opacity = '0';
                ledClasses.forEach(name => led.classList.remove(name));
            }
            for (const id of ['kp-spd', 'kp-rpm', 'kp-set']) {
                const element = doc.getElementById(id);
                if (element) element.textContent = '---';
            }
            const arc = doc.getElementById('kp-arc');
            if (arc) drawRpmArc(arc, '0,0');
        }, { once: true });
        // No renderer: coordinates are normalized over the overlay, which covers the page exactly.
        touch = new TouchHandler(overlay, null, socket, 'primary');
    }

    function byId(doc, id) { return doc.querySelector(`[data-mid="${id}"]`); }

    function applyDelta(msg) {
        const doc = frame && frame.contentDocument;
        if (!doc || !doc.body) return false;
        for (const [id, html] of msg.h || []) {
            const el = byId(doc, id);
            if (el) el.innerHTML = html;
        }
        for (const [id, cls, style] of msg.a || []) {
            const el = byId(doc, id);
            if (!el) continue;
            if (cls) el.setAttribute('class', cls); else el.removeAttribute('class');
            if (style) el.setAttribute('style', style); else el.removeAttribute('style');
        }
        applyCompact(msg, doc);
        return true;
    }

    function confirm(socket, ok) {
        if (socket && socket.readyState === WebSocket.OPEN) {
            socket.send(JSON.stringify({ type: 'vbMirror', ok }));
        }
    }

    function finishPage(socket) {
        loading = false;
        applyDelta({ a: [...waitingAttrs.values()], h: [...waitingHtml.values()], g: Object.fromEntries(waitingGauges) });
        waitingAttrs.clear(); waitingHtml.clear(); waitingGauges.clear();
        if (pendingLeds !== null && drawing === null) drawing = requestAnimationFrame(renderLeds);
        fit();
        confirm(socket, true);
    }

    window.PrexMirrorView = {
        handle(msg, socket) {
            try {
                if (msg.t === 's') {
                    ensureLayer();
                    size = { w: msg.w || 800, h: msg.h || 450 };
                    const alreadyLoading = loading;
                    loading = true;
                    pendingLeds = null;
                    waitingAttrs.clear(); waitingHtml.clear(); waitingGauges.clear();
                    const snapshot = new DOMParser().parseFromString(msg.html, 'text/html');
                    const head = snapshot.head.innerHTML;
                    const current = frame.contentDocument;
                    attachTouch(socket);
                    document.body.classList.add('mirror-mode');
                    if (!alreadyLoading && loadedHead === head && current?.body) {
                        // Keep the live document and its loaded styles/fonts. The new
                        // snapshot supplies the current body and theme after reconnecting.
                        current.body.replaceWith(current.importNode(snapshot.body, true));
                        const root = current.documentElement;
                        for (const attr of [...root.attributes]) root.removeAttribute(attr.name);
                        for (const attr of snapshot.documentElement.attributes) root.setAttribute(attr.name, attr.value);
                        finishPage(socket);
                    } else {
                        frame.onload = () => {
                            const doc = frame.contentDocument;
                            const style = doc.createElement('style');
                            style.textContent = 'html body .led[data-prex-led] { transition: opacity 55ms linear; }';
                            doc.head.appendChild(style);
                            loadedHead = head;
                            finishPage(socket);
                        };
                        frame.srcdoc = msg.html;
                    }
                } else if (msg.t === 'd') {
                    if (loading) { waitForPage(msg); return; }
                    // A delta before any page means we joined late: ask for the whole page.
                    if (!applyDelta(msg) && socket && socket.readyState === WebSocket.OPEN) {
                        socket.send(JSON.stringify({ type: 'vbResync' }));
                    }
                }
            } catch (e) {
                console.error('[Mirror]', e);
                confirm(socket, false);   // the phone goes back to video
            }
        },
    };
})();
