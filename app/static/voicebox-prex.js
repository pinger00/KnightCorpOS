// Voicebox "PREX": the same analogue LED panel as KITT, with its own way of moving.
// Active only with html[data-theme="prex"]. The original LED columns (driven by
// realtime.js, script.js and the boot sequence) stay as the hidden source of the level;
// a twin panel of real LED segments shows PREX's animation:
//  - the sound travels outwards: side columns follow the centre ~80 ms later;
//  - incandescent afterglow: segments fade over ~150 ms instead of switching off;
//  - peak segment: the top lit LED of each column lingers, then drops one by one;
//  - at rest a scan line rises every few seconds, fading as it climbs until it vanishes;
//  - listening: a dim breathing core with the driver's voice drawn softer on top;
//  - thinking/connecting: a scanner dot bouncing through the columns, centre first;
//  - starting to speak: a short "ignition" surge from the centre to the ends and back;
//  - finishing: the light closes towards the centre like a curtain.
//
// The state comes from PrexRealtime.setButtonState, wrapped here; realtime.js is untouched. Fluid
// level: PrexRealtime.updateColumn is wrapped too, to read the continuous audio level (0-255)
// before it is cut into whole LEDs; the edge segment then lights partially. Music and button
// effects (script.js) do not go through it and keep the LED reading. KARR (html[data-theme="karr"])
// uses the same twin panel in amber with its own pattern: the centre grows symmetrically
// from its middle and the side columns close in from the top and bottom like jaws, leaving a gap in
// the middle.
(() => {
    const THEMES = ["kitt", "prex", "karr"];
    const isPrex = () => document.documentElement.dataset.theme === "prex";
    // Voicebox format: PREX's own animation (PREX profile) or the KITT columns (KITT profile).
    const prexStyle = () => document.documentElement.dataset.vbstyle || "prex";
    const DEFAULT_STYLE = { prex: "prex", kitt: "kitt", karr: "karr" };
    const currentTheme = () => document.documentElement.dataset.theme || "kitt";
    function restoreStyle() {
        // Each profile keeps its own voicebox: PREX animation for PREX, KITT columns for KITT.
        document.documentElement.dataset.vbstyle = DEFAULT_STYLE[currentTheme()] || "kitt";
    }
    // Side buttons, per profile: ice-white or red (ALT + OIL TEMP). PREX starts ice-white,
    // KITT starts red; the voicebox never changes with them.
    const DEFAULT_SKIN = { prex: "hielo", kitt: "red", karr: "red" };
    function applyButtons() {
        let skin = DEFAULT_SKIN[currentTheme()] || "red";
        try { skin = localStorage.getItem(`prex_btnskin_${currentTheme()}`) || skin; } catch (_) {}
        if (skin === "hielo") document.documentElement.dataset.btnskin = "hielo";
        else delete document.documentElement.dataset.btnskin;
    }
    // NORMAL / AUTO / PURSUIT split like the original dashboard (ALT + NORMAL CRUISE), per profile; off by default.
    function applyModeButtons() {
        let split = false;
        try { split = localStorage.getItem(`prex_modebtn_${currentTheme()}`) === "partido"; } catch (_) {}
        if (split) document.documentElement.dataset.modebtn = "partido";
        else delete document.documentElement.dataset.modebtn;
    }
    restoreStyle();
    applyButtons();
    applyModeButtons();

    function showStyleLabel(text) {
        let label = document.getElementById("prex-vbstyle-label");
        if (!label) {
            label = document.createElement("div");
            label.id = "prex-vbstyle-label";
            Object.assign(label.style, {
                position: "fixed", top: "12px", left: "50%", transform: "translateX(-50%)", zIndex: "9999",
                padding: "7px 14px", border: "1px solid rgba(120, 170, 255, .85)", borderRadius: "5px",
                background: "rgba(0, 0, 0, .82)", color: "#9fc2ff", font: "700 14px Arial, sans-serif",
                letterSpacing: "1px", pointerEvents: "none", transition: "opacity .4s",
            });
            document.body.appendChild(label);
        }
        label.textContent = text;
        label.style.opacity = "1";
        clearTimeout(showStyleLabel.timer);
        showStyleLabel.timer = setTimeout(() => { label.style.opacity = "0"; }, 2200);
    }
    function applyTheme(theme) {
        if (!THEMES.includes(theme)) return;
        document.documentElement.dataset.theme = theme;
        try { localStorage.setItem("prex_theme", theme); } catch (_) {}
        if (typeof restoreStyle === "function") { restoreStyle(); applyButtons(); applyModeButtons(); }   // per-profile look
    }

    const SOURCES = ["firstColumn", "centralColumn", "thirdColumn"];
    const LEDS = 20;
    const DELAY_FRAMES = 5;        // ~80 ms at 60 fps: the ripple towards the sides
    const AFTERGLOW = 0.80;        // brightness kept per frame once a segment is released
    const PEAK_HOLD_MS = 320;
    const PEAK_STEP_MS = 70;       // one segment down per step
    const THINK_PERIOD_MS = 1100;  // scanner: up and down once
    const IDLE_AFTER_MS = 1500;
    const SCAN_PERIOD_MS = 2600;   // one rising sweep...
    const SCAN_PAUSE_MS = 3200;    // ...then darkness
    const SCAN_HALO = [1, 0.6, 0.38, 0.22, 0.12];  // the line, then its halo below
    const BREATH_PERIOD_MS = 1800; // listening pulse
    const IGNITION_MS = 260;
    const CLOSE_MS = 420;
    // KARR: [level %, centre LEDs, outer top LEDs, outer bottom LEDs], linear in between. The
    // jaws are symmetric and close completely on the loudest peaks. Tune here.
    const KARR_ANCHORS = [[0, 0, 0, 0], [18, 2, 2, 2], [35, 12, 4, 4], [65, 17, 7, 7], [90, 20, 9, 9], [100, 20, 10, 10]];
    const KARR_FLOOR_DB = -50;     // below this KARR is silent
    const KARR_SPAN_DB = 30;       // range below the adaptive reference mapped to the LEDs
    const KARR_AFTERGLOW = 0;      // dry on/off, like the prop
    const KARR_UNLIT = 0.45;       // unlit segments glow at about half, as on the prop (frames 3:19-3:22)
    // Measured on the 1984 episode (frame by frame): the panel holds a plateau through each
    // word and only drops, fast (6 -> 2 segments in ~80 ms), in real pauses. So the level
    // keeps the peak of the last 160 ms instead of following every syllable.
    const KARR_HOLD_MS = 160;
    const KARR_RELEASE = 0.35;
    function karrCounts(level) {
        const p = Math.max(0, Math.min(100, level));
        let i = 1;
        while (i < KARR_ANCHORS.length - 1 && p > KARR_ANCHORS[i][0]) i++;
        const a = KARR_ANCHORS[i - 1], b = KARR_ANCHORS[i];
        const f = Math.max(0, Math.min(1, (p - a[0]) / (b[0] - a[0])));
        return a.slice(1).map((v, n) => v + (b[n + 1] - v) * f);
    }

    function start() {
        const box = document.getElementById("voicebox");
        if (!box) return;
        box.classList.add("prex-twin");
        const panel = document.createElement("div");
        panel.className = "prex-leds";
        panel.setAttribute("aria-hidden", "true");
        const columns = SOURCES.map(() => {
            const column = document.createElement("div");
            column.className = "column prex-column";
            const leds = [];
            for (let i = 0; i < LEDS; i++) {
                const led = document.createElement("div");
                led.className = "led prex-led";
                // Real bar graphs shift tint along the bar: deep blue at the centre, cyan at the tips.
                const reach = Math.abs(i - (LEDS - 1) / 2) / ((LEDS - 1) / 2);
                const mix = (from, to) => Math.round(from + (to - from) * Math.pow(reach, 1.3));
                const rgb = `${mix(70, 125)}, ${mix(135, 228)}, ${mix(255, 255)}`;   // bright electric blue to light cyan
                led.style.setProperty("--led-on", `rgb(${rgb})`);
                led.style.setProperty("--led-glow", `rgba(${rgb}, 0.85)`);
                // KARR amber: deeper at the centre, yellower at the tips.
                const amber = `255, ${mix(205, 231)}, ${mix(25, 45)}`;
                led.style.setProperty("--karr-on", `rgb(${amber})`);
                led.style.setProperty("--karr-glow", `rgba(${amber}, 0.85)`);
                column.appendChild(led);
                leds.push(led);
            }
            panel.appendChild(column);
            return leds;
        });
        box.appendChild(panel);

        // ALT arms for 3 s; OIL TEMP then switches the side buttons between ice-white and red in
        // either profile. Registered before realtime.js's ALT + OIL TEMP local/OpenAI switch,
        // which this replaces.
        let altArmedUntil = 0;
        document.getElementById("btn-alt")?.addEventListener("click", () => { altArmedUntil = Date.now() + 3000; }, true);
        document.getElementById("btn-oil-temp")?.addEventListener("click", (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            const ice = document.documentElement.dataset.btnskin === "hielo";
            try { localStorage.setItem(`prex_btnskin_${currentTheme()}`, ice ? "red" : "hielo"); } catch (_) {}
            applyButtons();
            showStyleLabel(`${currentTheme().toUpperCase()} · BOTONES ${ice ? "ROJOS" : "GLACIAR"}`);
        }, true);
        document.getElementById("btn-normal-cruise")?.addEventListener("click", (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            const split = document.documentElement.dataset.modebtn === "partido";
            try { localStorage.setItem(`prex_modebtn_${currentTheme()}`, split ? "entero" : "partido"); } catch (_) {}
            applyModeButtons();
            showStyleLabel(`${currentTheme().toUpperCase()} · CRUISE ${split ? "ENTERO" : "PARTIDO"}`);
        }, true);

        const history = [];             // recent centre levels, newest first
        const glow = columns.map(() => new Float32Array(LEDS));
        const shown = columns.map(() => new Float32Array(LEDS).fill(-1));
        const peaks = columns.map(() => ({ half: 0, at: 0, stepAt: 0 }));
        // Each segment has its own fixed brightness (88-100 %), like real LEDs never match exactly.
        let seed = 7;
        const random = () => ((seed = (seed * 16807) % 2147483647) / 2147483647);
        const spread = columns.map(() => Float32Array.from({ length: LEDS }, () => 0.88 + 0.12 * random()));
        let state = "idle";
        let ignitionAt = -Infinity, closeAt = -Infinity;
        let lastSoundAt = performance.now();
        const setState = (next) => {
            const value = String(next || "idle");
            if (value === "speaking" && state !== "speaking") ignitionAt = performance.now();
            if (value !== "speaking" && state === "speaking") closeAt = performance.now();
            state = value;
        };
        window.PrexVoicebox = { setState };
        const realtime = window.PrexRealtime;
        // The voicebox follows the voice profile (ALT + OIL PRESS): KITT red, PREX blue, KARR amber.
        if (realtime) applyTheme(realtime.localProfile);
        if (realtime && typeof realtime.setLocalProfile === "function") {
            const original = realtime.setLocalProfile.bind(realtime);
            realtime.setLocalProfile = async (profile) => {
                const result = await original(profile);
                applyTheme(result);
                return result;
            };
        }
        if (realtime && typeof realtime.setButtonState === "function") {
            const original = realtime.setButtonState.bind(realtime);
            realtime.setButtonState = (next) => { setState(next); return original(next); };
        }
        const fluid = { level: 0, at: -1 };
        if (realtime && typeof realtime.updateColumn === "function") {
            const original = realtime.updateColumn.bind(realtime);
            realtime.updateColumn = (id, level) => {
                if (id === "centralColumn") { fluid.level = Math.max(0, Math.min(255, Number(level) || 0)); fluid.at = performance.now(); }
                return original(id, level);
            };
        }

        function sourceLevel(id) {
            const column = document.getElementById(id);
            if (!column) return 0;
            let lit = 0, total = 0;
            column.querySelectorAll(".led").forEach((led) => {
                total++;
                if (led.classList.contains("active") || led.classList.contains("boot-lit")) lit++;
            });
            return total ? lit / total : 0;
        }

        function scanRow(now) {
            const t = (now - lastSoundAt - IDLE_AFTER_MS) % (SCAN_PERIOD_MS + SCAN_PAUSE_MS);
            if (t < 0 || t > SCAN_PERIOD_MS) return -1;
            return Math.floor((t / SCAN_PERIOD_MS) * LEDS);   // column-reverse: index 0 is the bottom
        }

        let karrSmooth = 0, karrBins = null;
        const karrRecent = [];   // [time, level %] within KARR_HOLD_MS
        const karrDb = [];       // [time, dB] within KARR_HOLD_MS while speaking
        let karrRef = -30;       // adaptive loudness reference (dB) of the current voice
        function paint(c, i, led, target, hot, afterglow, unlit = 0.05) {
            glow[c][i] = target >= glow[c][i] ? target : glow[c][i] * afterglow;
            if (glow[c][i] < 0.04) glow[c][i] = 0;
            const b = Math.round(glow[c][i] * 20) / 20;   // quantised: fewer DOM writes, same look
            // Unlit segments nearly black so only the light reads on a bright wallpaper.
            const opacity = ((unlit + (1 - unlit) * b) * (b > 0 ? spread[c][i] : 1)).toFixed(2);
            // Other scripts (boot, clearing the voicebox) may have written the style meanwhile:
            // compare with what is actually on the element, not only with the last value set.
            if (b === shown[c][i] && led.style.opacity === opacity) return;
            shown[c][i] = b;
            led.style.opacity = opacity;
            led.classList.toggle("on", b > 0.05);
            led.classList.toggle("hot", hot && b > 0.5);
        }

        function karrFrame(now) {
            const centre = now - fluid.at < 120 ? Math.min(1, fluid.level / 255) : sourceLevel(SOURCES[1]);
            const thinking = state === "thinking" || state === "connecting";
            const listening = state === "listening";
            const anySound = centre > 0.02 || sourceLevel(SOURCES[0]) > 0.02 || sourceLevel(SOURCES[2]) > 0.02;
            // Level in %: rest is a dim 2-LED core, listening a slow amber pulse, speaking follows
            // the voice. While KARR speaks, read the playback analyser in unclamped dB: the 0-255
            // level saturates (the browser clips above -30 dB), which would leave the jaws stuck
            // wide open. Loudness changes 10-15 dB from one answer to the next (and with the voice
            // sample), so the scale adapts: word peaks are measured against a reference that rises
            // at once and falls ~1 dB/s, over a 30 dB range. Sensitivity moves the ceiling (5: 100
            // %).
            let amp = centre * 100;
            const analyser = state === "speaking" && realtime && realtime.analyser;
            if (analyser && typeof analyser.getFloatFrequencyData === "function") {
                if (!karrBins || karrBins.length !== analyser.frequencyBinCount) karrBins = new Float32Array(analyser.frequencyBinCount);
                analyser.getFloatFrequencyData(karrBins);
                let db = -Infinity;
                for (const v of karrBins) if (v > db) db = v;
                if (!Number.isFinite(db)) db = -100;
                karrDb.push([now, db]);
                while (karrDb.length && now - karrDb[0][0] > KARR_HOLD_MS) karrDb.shift();
                const heldDb = karrDb.reduce((max, [, value]) => Math.max(max, value), -100);
                if (heldDb > KARR_FLOOR_DB) karrRef = heldDb > karrRef ? karrRef + (heldDb - karrRef) * 0.3 : karrRef - 0.02;
                const sensitivity = Math.min(10, Math.max(1, Number(document.getElementById("sensitivity")?.value || 5)));
                const ceiling = 75 + sensitivity * 5;   // 5: 100 %, the jaws close on strong words
                amp = Math.max(0, Math.min(1, (heldDb - (karrRef - KARR_SPAN_DB)) / KARR_SPAN_DB)) * ceiling;
                if (heldDb <= KARR_FLOOR_DB) amp = 0;
            }
            if (!anySound && listening) amp = 14 + Math.max(0, Math.sin(now * 0.0045)) * 12;
            amp = Math.max(amp, (now - ignitionAt < IGNITION_MS) ? 90 * Math.sin(Math.PI * (now - ignitionAt) / IGNITION_MS) : 0);
            karrRecent.push([now, amp]);
            while (karrRecent.length && now - karrRecent[0][0] > KARR_HOLD_MS) karrRecent.shift();
            const held = karrRecent.reduce((max, [, value]) => Math.max(max, value), 0);
            karrSmooth += (held - karrSmooth) * (held > karrSmooth ? 0.8 : KARR_RELEASE);
            // The jaws are symmetric on the prop: top and bottom grow by the same amount.
            const [centreCount, top0, bottom0] = karrCounts(karrSmooth);
            const top = (top0 + bottom0) / 2, bottom = top;
            const resting = !anySound && !listening && !thinking && karrSmooth < 3;
            // Thinking: a short mechanical scan through all three columns.
            const phase = Math.floor(now / (1000 / 60)) % 70;
            const scan = Math.floor((phase < 35 ? phase : 70 - phase) / 2);
            const lo = Math.floor((LEDS - 1) / 2), hi = Math.ceil((LEDS - 1) / 2);
            columns.forEach((leds, c) => {
                leds.forEach((led, i) => {
                    let lit;
                    if (thinking) lit = Math.abs(i - scan) < 1;
                    else if (c === 1) lit = Math.min(Math.abs(i - lo), Math.abs(i - hi)) < Math.ceil((resting ? 2 : centreCount) / 2);
                    else lit = i < Math.ceil(bottom) || i >= LEDS - Math.ceil(top);   // index 0 is the bottom
                    const target = lit ? (resting ? 0.35 : 1) : 0;
                    paint(c, i, led, target, thinking && lit, KARR_AFTERGLOW, KARR_UNLIT);
                });
            });
        }

        function frame(now) {
            if (prexStyle() === "karr") { karrFrame(now); requestAnimationFrame(frame); return; }
            // KITT format (either profile): the original LEDs show.
            if (prexStyle() !== "prex") { requestAnimationFrame(frame); return; }
            // Fresh continuous level if the voice path is feeding it; otherwise count LEDs.
            // KITT lights one segment per 25.5 of level on each half: 255 -> 10 segments.
            const centre = now - fluid.at < 120 ? Math.min(1, fluid.level / 255) : sourceLevel(SOURCES[1]);
            const anySound = centre > 0.02 || sourceLevel(SOURCES[0]) > 0.02 || sourceLevel(SOURCES[2]) > 0.02;
            if (anySound) lastSoundAt = now;
            history.unshift(centre);
            if (history.length > DELAY_FRAMES + 1) history.length = DELAY_FRAMES + 1;
            const delayed = history[Math.min(DELAY_FRAMES, history.length - 1)] || 0;
            // Half-heights in segments (0..10); sides keep a little less so the middle leads.
            const targets = [delayed * 0.82, centre, delayed * 0.82].map((f) => f * (LEDS / 2));
            const thinking = state === "thinking" || state === "connecting";
            const listening = state === "listening";
            const scan = anySound || thinking || listening ? -1 : scanRow(now);
            // The resting line loses brightness as it climbs and is gone before the top.
            const scanGlow = scan < 0 ? 0 : 0.9 * Math.pow(1 - scan / LEDS, 1.4);
            // Greeting and farewell, as half-heights in segments laid over everything else.
            const tIgnition = now - ignitionAt, tClose = now - closeAt;
            const ignition = tIgnition < IGNITION_MS ? (LEDS / 2) * Math.sin(Math.PI * tIgnition / IGNITION_MS) : 0;
            const closing = tClose < CLOSE_MS ? (LEDS / 2) * Math.pow(1 - tClose / CLOSE_MS, 2) : 0;
            const middle = (LEDS - 1) / 2;
            // Listening: the voice is drawn softer, over a breathing core of 1-3 segments.
            const voiceGain = listening ? 0.6 : 1;
            const breath = listening ? 1 + Math.sin((now % BREATH_PERIOD_MS) / BREATH_PERIOD_MS * Math.PI * 2) * 0.9 + 0.9 : 0;

            columns.forEach((leds, c) => {
                const peak = peaks[c];
                const half = thinking ? 0 : targets[c];
                if (half >= peak.half) { peak.half = half; peak.at = now; peak.stepAt = now; }
                else if (now - peak.at > PEAK_HOLD_MS && now - peak.stepAt > PEAK_STEP_MS) {
                    peak.half = Math.max(half, peak.half - 1);
                    peak.stepAt = now;
                }
                // Thinking: a triangle wave over the full height; the sides trail the centre.
                const phase = ((now + (c === 1 ? 0 : 140)) % THINK_PERIOD_MS) / THINK_PERIOD_MS;
                const dot = thinking ? Math.round((phase < 0.5 ? phase * 2 : 2 - phase * 2) * (LEDS - 1)) : -1;
                leds.forEach((led, i) => {
                    const distance = Math.abs(i - middle);     // light grows from the middle, like KITT
                    // Partial edge: the segment the level is crossing glows in proportion.
                    let target = Math.max(0, Math.min(1, half - (distance - 0.5))) * voiceGain;
                    const isPeak = !listening && peak.half >= 1 && Math.abs(distance - (peak.half - 0.5)) < 0.5;
                    if (isPeak) target = Math.max(target, 0.95);
                    if (listening && distance < breath) target = Math.max(target, 0.55);
                    if (i === dot) target = 1;
                    if (distance < ignition) target = 1;
                    if (distance < closing) target = Math.max(target, 0.75);
                    // Line plus a 4-segment halo below it, all dimming with the height.
                    if (scan >= 0 && i <= scan && scan - i < SCAN_HALO.length) target = Math.max(target, scanGlow * SCAN_HALO[scan - i]);
                    paint(c, i, led, target, isPeak || i === dot, AFTERGLOW);
                });
            });
            requestAnimationFrame(frame);
        }
        requestAnimationFrame(frame);
    }

    // The script is loaded after the voicebox markup: start at once so window.PrexVoicebox
    // exists for later scripts; fall back to DOMContentLoaded if it is ever moved earlier.
    if (document.getElementById("voicebox")) start();
    else document.addEventListener("DOMContentLoaded", start);
})();
