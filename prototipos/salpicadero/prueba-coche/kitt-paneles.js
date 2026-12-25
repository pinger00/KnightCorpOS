// KITT dash side panels (prototype) with Tesla values. kpUpdate() is what the real data will
// call; until there is a direct connection to the car the demo below moves them.
(function () {
    const $ = id => document.getElementById(id);
    const cells = (id, n) => Array.from({ length: n }, () => { const c = document.createElement("i"); $(id).appendChild(c); return c; });
    // Speed bar 0-200 km/h, one cell per 10 km/h (the 2013 Model S tops out at ~200-210); the cruise set speed is the white cell.
    const sbar = cells("kp-sbar", 20), sig = cells("kp-sig", 14), tun = cells("kp-tun", 14);
    // KM / TRIP / RANGE: tap to switch the counter (odometer, this trip, range). kWh = energy out of the pack this
    // trip, shown with TRIP.
    let mode = 1; const last = {};
    const sel = ["KM", "TRIP", "RANGE", "AUTO"].map(n => {
        const w = document.createElement("div");
        w.style.cssText = "display:flex;flex-direction:column;align-items:center;gap:2px;cursor:pointer";
        w.innerHTML = `<span class="kp-lab kp-dim" style="font-size:10px">${n}</span><div style="width:38px;height:9px;border-radius:1px;background:#4a4a46"></div>`;
        $("kp-sel").appendChild(w); return w.lastChild;
    });
    function counter() {
        sel.forEach((b, i) => { b.style.background = i === mode ? "#f5b98a" : "#4a4a46"; });
        // AUTO: km driven with PrexPilot steering, all time (the server keeps it).
        const v = [last.odo, last.km, last.range, last.autoKm][mode], g = $("kp-km").previousElementSibling;
        const big = mode === 3 && v != null && v >= 999.95;
        g.textContent = mode === 0 ? "888888" : big ? "8888.8" : "888.8";
        $("kp-km").textContent = v == null ? (mode === 0 ? "------" : "---.-") : mode === 0 ? pad(v, 6) : v.toFixed(1).padStart(big ? 6 : 5, "0");
        // TRIP: energy used on the trip. KM and RANGE: energy left in the pack, the «fuel».
        const e = mode === 1 ? last.kwh : last.kwhLeft;
        $("kp-kwh").textContent = e == null ? "--.--" : e >= 100 ? e.toFixed(1) : e.toFixed(2).padStart(5, "0");
    }
    $("kp-sel").onclick = () => { mode = (mode + 1) % 4; counter(); };
    // Three distance buttons; the lit one is what PrexPilot reports, the tapped one shows dim until it agrees.
    let accDistancia = null, accPulsada = null;
    document.querySelectorAll("#kp-dist span").forEach(e => e.onclick = () => {
        const b = window.PrexAndroid, n = +e.dataset.n;
        if (!b || !b.prexPilotDistancia) return;
        if (b.prexPilotDistancia(n)) accPulsada = { n, t: Date.now() };
    });
    // DSEG14 shows A-Z, 0-9 and a few signs; "!" is a blank cell of full width. 11 cells.
    const seg = t => (t || "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").toUpperCase().replace(/[^A-Z0-9.,:'-]+/g, " ").trim();
    let marquee = null, marqueeSong = null, mpos = 0;   // setInterval gives a number: the song is kept apart
    // Cells: as many 14-segment characters as fit the window (measured; DSEG14 is monospaced). Recomputed when the
    // size changes (layout or zoom buttons).
    let CELLS = 11;
    function cells14() {
        const g = $("kp-msg-g"), box = g.parentElement, probe = document.createElement("span");
        probe.style.cssText = "position:absolute;visibility:hidden;white-space:nowrap"; probe.textContent = "~".repeat(20);
        box.appendChild(probe);   // same font and zoom as the line itself
        const per = probe.offsetWidth / 20; probe.remove();
        const room = box.parentElement.clientWidth - 12;   // window padding 6 + 6
        CELLS = Math.max(8, Math.floor(room / per));
        g.textContent = "~".repeat(CELLS); marqueeSong = null; status();
    }
    if (document.fonts) document.fonts.ready.then(cells14); addEventListener("resize", cells14);
    function status() {
        // What to show: the message if it matters or there is no music, otherwise the song. Anything longer than
        // the line scrolls; the 10 Hz updates must not restart a scroll that is already showing the same text.
        const song = last.song ? "REPRODUCIENDO - " + seg(last.song) : "";
        const show = last.important || !song ? seg(last.msg) : song;
        if (show === marqueeSong && last.level === last.shownLevel) return;
        last.shownLevel = last.level;
        clearInterval(marquee); marquee = null; mpos = 0; marqueeSong = show;
        const isSong = show === song && !!song;
        $("kp-msg").closest(".kp-msgwin").className = "kp-msgwin" + (isSong || last.level === "info" ? "" : " " + last.level);
        // A short message that fits stays still (easier to read); the song always scrolls and fills the whole line,
        // repeated if it is shorter.
        if (!isSong && show.length <= CELLS) { $("kp-msg").textContent = show.replace(/ /g, "!"); return; }
        const unit = show + "   ";
        const text = unit.repeat(Math.max(1, Math.ceil(CELLS / unit.length)));
        const tick = () => { $("kp-msg").textContent = (text + text).slice(mpos, mpos + CELLS).replace(/ /g, "!"); mpos = (mpos + 1) % text.length; };
        tick(); marquee = setInterval(tick, 300);
    }
    // Car lights instead of radio bands: one lamp each, lit in its own colour (bigger, they were 6 px).
    const LAMPS = [["lo", "LO", "#5dd35d"], ["hi", "HI", "#4f8cff"], ["left", "◄", "#5dd35d"], ["right", "►", "#5dd35d"],
                   ["brake", "BRAKE", "#ff4a5a"], ["regen", "REGEN", "#f0a53a"], ["cruise", "CRUISE", "#e8e2c8"]];
    const lights = LAMPS.map(([, n]) => { const e = document.createElement("span"); e.textContent = n; $("kp-band").appendChild(e); return e; });
    // Single gear: rpm = speed × 74.7 (measured trip, matches 9.73:1 and the tyre), so an rpm band is a speed band.
    // Scale 0-12000 (160 km/h; the car reaches ~15000 at top speed, the arc is then full), green up to 80 km/h
    // (6000 rpm), amber to 120 (9000), red above, where air drag makes consumption climb fastest. Proposal, still
    // the driver's to set.
    const RPM_MAX = 12000, RPM_PER_KMH = 74.7, ZONES = [[6000, "#5dd35d", "#1c331c"], [9000, "#f0a53a", "#3a2e14"], [1e9, "#ff4a5a", "#3a1416"]];
    const zone = (rpm, dim) => { const z = ZONES.find(([hi]) => rpm < hi); return dim ? z[2] : z[1]; };
    // RPM: upright blocks along a hump, rising steeply on the left, flat across the top, dropping a little at
    // the right; big digits underneath.
    const NS = "http://www.w3.org/2000/svg", arc = [], N = 32, X0 = 14, X1 = 466, BW = 11.5, BH = 30;
    const top = u => u < .45 ? 118 - 108 * Math.sin(u / .45 * Math.PI / 2)   // rising
                   : u < .72 ? 10 : 10 + 34 * Math.pow((u - .72) / .28, 1.6);   // flat, then down
    for (let i = 0; i < N; i++) {
        const u = i / (N - 1), x = X0 + u * (X1 - X0 - BW), r = document.createElementNS(NS, "rect");
        Object.entries({ x, y: top(u), width: BW, height: BH, rx: 1.5 }).forEach(([k, v]) => r.setAttribute(k, v));
        $("kp-arc").appendChild(r); arc.push(r);
    }
    [[0, "0"], [.25, "3000"], [.5, "6000"], [.75, "9000"], [1, "12000"]].forEach(([u, txt]) => {
        const e = document.createElementNS(NS, "text"), x = X0 + u * (X1 - X0 - BW) + BW / 2;
        Object.entries({ x, y: top(u) - 4, "font-size": 11, fill: "#9a9a94", "font-family": "Arial", "text-anchor": "middle" })
            .forEach(([k, v]) => e.setAttribute(k, v));
        e.textContent = txt; $("kp-arc").appendChild(e);
    });
    // Each bar: label, colour, value range. Cabin and outside air, motor torque and battery come from the chassis bus
    // or Tessie; battery temperature only if the BMS shows up on the bus. MCU °C (a Tegra signal, MCU1 only) and 12V
    // V (only from SMT) never had a value: motor (stator) and inverter temperature instead, from 0x306 that the OBD
    // reader does receive.
    const rows = [["CABIN °C", "#f07a80", 0, 40], ["OUTSIDE °C", "#e3ef7a", -10, 40], ["MOTOR °C", "#f07a80", 0, 120],
                  ["TORQUE Nm", "#f07a80", 0, 400], ["INVERSOR °C", "#e3ef7a", 0, 100], ["BATT °C", "#f07a80", 0, 50]].map(([name, color, lo, hi], k) => {
        const w = document.createElement("div");
        // The value in figures too, next to its name; «--» when no source gives it.
        w.innerHTML = `<div class="kp-row"><div class="kp-tab"></div><div class="kp-lab">${name}</div><b class="kp-num" style="margin-left:auto;font:bold 15px Arial,sans-serif;color:#e8e2c8">--</b></div><div class="kp-cells">${"<i></i>".repeat(7)}</div>`;
        $("kp-rows").appendChild(w);
        return { color, lo, hi, cells: [...w.querySelectorAll("i")], num: w.querySelector(".kp-num"), dec: name.startsWith("12V") ? 1 : 0 };
    });
    const pad = (v, n) => String(Math.max(0, Math.round(v))).padStart(n, "0");
    const fill = (cs, n, on, off) => cs.forEach((c, i) => { c.style.background = i < n ? on : off; });

    const bar = (r, v, shown = v) => {
        fill(r.cells, v == null ? 0 : Math.max(1, Math.round((v - r.lo) / (r.hi - r.lo) * 7)), r.color, "#2a2a28");
        if (r.num) r.num.textContent = shown == null ? "--" : Number(shown).toFixed(r.dec);
    };
    // D: speed km/h, rpm (motor), km (selected counter), cell (0-5 bars), batt (%), lights {lo, hi, left, right, brake,
    // regen, cruise}, cabin/outside/mcu °C, torque Nm (negative = regeneration), battTemp °C or null. With the FUEL V8
    // playing, the arc and the digits are the V8's own tachometer (its virtual 5-speed: they rise and drop with every
    // shift, as the sound does), 20 times a second from window.prexV8 (script.js, from the synthesis itself). Scale
    // 0-6000, red from the 305's ~4600; the limiter is at 5200. With the turbine, or no V8, the Tesla motor's rpm as
    // before.
    const V8_MAX = 6000, V8_ZONES = [[3500, "#5dd35d", "#1c331c"], [4600, "#f0a53a", "#3a2e14"], [1e9, "#ff4a5a", "#3a1416"]];
    let teslaRpm = null, showingV8 = false;
    const v8Live = () => { const v = window.prexV8; return !!(v && v.rpm != null && Date.now() - v.t < 500); };
    const drawRpm = (rpm, max, zones) => {
        $("kp-rpm").textContent = pad(rpm / 100, 3);
        const n = Math.round(Math.max(0, Math.min(rpm, max)) / max * N);
        const arcState = `${n},${Number(max === V8_MAX)}`;
        const arcElement = $("kp-arc");
        if (arcElement.dataset.prexRpm !== arcState) arcElement.dataset.prexRpm = arcState;
        arc.forEach((s, i) => { const r = (i + .5) / N * max, z = zones.find(([hi]) => r < hi); s.setAttribute("fill", i >= n ? z[2] : z[1]); });
    };
    setInterval(() => {
        if (v8Live()) { showingV8 = true; drawRpm(window.prexV8.rpm, V8_MAX, V8_ZONES); }
        else if (showingV8) { showingV8 = false; if (teslaRpm != null) drawRpm(teslaRpm, RPM_MAX, ZONES); else $("kp-rpm").textContent = "---"; }
    }, 50);
    window.kpUpdate = function (d) {
        if (d.speed != null) {
            $("kp-spd").textContent = pad(d.speed, 3);
            const n = Math.round(d.speed / 10), set = d.cruiseSet ? Math.round(d.cruiseSet / 10) - 1 : -1;
            sbar.forEach((c, i) => { c.style.background = i === set ? "#ffffff" : i < n ? zone(i * 10 * RPM_PER_KMH) : "#3a3a36"; });
        }
        if (d.rpm != null) { teslaRpm = d.rpm; if (!v8Live()) drawRpm(d.rpm, RPM_MAX, ZONES); }
        ["odo", "km", "range", "kwh", "kwhLeft", "autoKm"].forEach(k => { if (d[k] !== undefined) last[k] = d[k]; });
        // Counter: 0 KM, 1 TRIP, 2 RANGE. PREX starts on RANGE until the trip comes from the CAN (phase 3).
        if (d.counter !== undefined) mode = d.counter;
        counter();
        // Status line: system messages first; when nothing important is going on, the song PREX is playing,
        // scrolling. important defaults to true so an unknown message is never hidden by music.
        if (d.msg !== undefined) { last.msg = d.msg; last.important = d.important !== false; last.level = d.level || "info"; }
        if (d.song !== undefined) last.song = d.song;
        if (d.msg !== undefined || d.song !== undefined) status();
        if (d.cruiseSet !== undefined) $("kp-set").textContent = d.cruiseSet ? pad(d.cruiseSet, 3) : "---";
        // AUTO: lit only when the EPAS reports EAC_ACTIVE, i.e. the car confirms it is steering itself.
        if (d.steerAuto !== undefined) { last.auto = !!d.steerAuto; $("kp-auto").classList.toggle("on", last.auto); }
        // STEER: wheel angle from the centre, left cells for left, right cells for right; ±450° (about lock to lock).
        // A curve, not a straight line ("se mueve poco") motorway trips half the time is under 4° and 90 % under 55°,
        // which a linear 64°-per-cell scale left dark. With ^0.5: 3° 1 cell, 20° 2, 60° 3, 110° 3, 200° 5, 450° 7;
        // under ~2° (straight road) stays dark.
        if (d.steer !== undefined) tun.forEach((c, i) => {
            const k = d.steer == null ? 0 : Math.round(Math.sqrt(Math.min(450, Math.abs(d.steer)) / 450) * 7), right = d.steer > 0;
            const on = right ? i >= 7 && i < 7 + k : i < 7 && i >= 7 - k;
            // Yellow while the car steers itself (AUTO), PREX blue (voicebox LEDs) while the driver drives.
            c.style.background = on ? (last.auto ? "#e3c33a" : "#4687ff") : (i === 6 || i === 7 ? "#5a5a54" : "#3a3a36");
        });
        // Shadow mode: white cell where PrexPilot's plan wants the wheel, same scale as the bar; the bar stays what the wheel
        // really does.
        if (d.steerPlan !== undefined && d.steerPlan !== null) {
            const kp = Math.round(Math.sqrt(Math.min(450, Math.abs(d.steerPlan)) / 450) * 7);
            const idx = kp === 0 ? (d.steerPlan > 0 ? 7 : 6) : (d.steerPlan > 0 ? 6 + kp : 7 - kp);
            if (tun[idx]) tun[idx].style.background = "#ffffff";
        }
        // «Sigue a NAP»: NAP runs in shadow on the P30 (nothing is transmitted). White cell on STEER where NAP wants the
        // wheel, and underneath how far the driver's wheel is from it, so they can steer as NAP would and feel it before
        // ever turning it on. Both angles are the EPAS's (the one NAP reads), + = right. d.nap = null hides it.
        if (d.nap !== undefined && $("kp-nap")) {   // never break the panels if the page is an older build
            const e = $("kp-nap"), n = d.nap;
            // Only touch the DOM when something visible changes: the mirror to the Tesla sends every mutation.
            const set = (cls, html) => { if (e.className !== cls) e.className = cls; if (html !== null && e.dataset.t !== html) { e.dataset.t = html; e.innerHTML = html; } };
            if (!n) set("", null);
            else {
                const k = Math.round(Math.sqrt(Math.min(450, Math.abs(n.pedido)) / 450) * 7);
                const idx = k === 0 ? (n.pedido > 0 ? 7 : 6) : (n.pedido > 0 ? 6 + k : 7 - k);
                if (d.steer !== undefined && tun[idx]) tun[idx].style.background = "#ffffff";   // only over a bar just redrawn
                const diff = n.pedido - n.volante, a = Math.abs(diff);
                const arrow = a < 1 ? "=" : diff > 0 ? "▶" : "◀";
                set("on" + (a >= 10 ? " muy" : a >= 3 ? " lejos" : ""),
                    `NAP ${Math.round(n.pedido)}° · TÚ ${Math.round(n.volante)}° &nbsp;<b>${arrow}${a < 1 ? "" : " " + Math.round(a) + "°"}</b>` +
                    (n.tope ? " · TOPE" : ""));
            }
        }
        // PrexPilot's adaptive cruise. ACC is a lamp: blue = acts, grey-blue = only watches, red blinking =
        // «frena tú». «RESUME» = the driver's own set speed, where the adaptive goes back when the road clears;
        // CRUISE SET (kp-set, above) = what the car holds now, which the adaptive moves. d.acc = null: off.
        if (d.acc !== undefined && $("kp-acc")) {
            const e = $("kp-acc"), a = d.acc, on = !!(a && a.estado > 0);
            const frena = on && a.estado === 6, mira = on && (a.bloqueado || !a.actua);
            const cls = !on ? "" : frena ? (Date.now() % 660 < 380 ? "frena" : "") : mira ? "mira" : "on";
            if (e.className !== cls) e.className = cls;
            const vuelve = on && a.marcada > 0 ? pad(a.marcada, 3) : "---";
            if ($("kp-vuelve") && $("kp-vuelve").textContent !== vuelve) $("kp-vuelve").textContent = vuelve;
            if (a && a.distancia) accDistancia = a.distancia;
            if (accPulsada && (accDistancia === accPulsada.n || Date.now() - accPulsada.t > 3000)) accPulsada = null;
            document.querySelectorAll("#kp-dist span").forEach(s => {
                const n = +s.dataset.n, c = n === accDistancia ? "on" : accPulsada && n === accPulsada.n ? "pide" : "";
                if (s.className !== c) s.className = c;
            });
        }
        // kW bar (was 4G): motor shaft power = torque × rpm; green while regenerating. square-root scale so cruising (15-30
        // kW) already lights 4-5 cells, full scale at the Model S 85's peak (270 kW driving, ~60 kW regen); any power above
        // 1 kW lights at least one cell.
        if (d.power !== undefined) {
            const p = d.power == null ? 0 : Math.abs(d.power), top = d.power < 0 ? 60 : 270;
            const n = p < 1 ? 0 : Math.max(1, Math.min(14, Math.round(Math.sqrt(p / top) * 14)));
            fill(sig, n, d.power < 0 ? "#5dd35d" : "#ff4a5a", "#3a1c1e");
        }
        if (d.gear !== undefined) document.querySelectorAll("#kp-gear span").forEach(e => e.classList.toggle("on", e.textContent === d.gear));
        // Date and time, unless there is something to say: charging (kW and %) or a Guardian report.
        if (d.time !== undefined) last.time = d.time;
        if (d.info !== undefined) last.info = d.info;
        if (d.time !== undefined || d.info !== undefined)
            $("kp-search").textContent = seg(last.info || last.time || "-- -- ---- --:--").replace(/ /g, "!").slice(0, 18);
        if (d.invTemp !== undefined) bar(rows[4], d.invTemp);
        if (d.lights) LAMPS.forEach(([k, , color], i) => {
            // The car reports an indicator as on while it is set; blink it here like the real lamp (~1.5 Hz).
            const on = d.lights[k] && (k !== "left" && k !== "right" || Date.now() % 660 < 380);
            lights[i].classList.toggle("on", !!on); lights[i].style.background = on ? color : "";
        });
        if (d.cabin !== undefined) bar(rows[0], d.cabin);
        if (d.outside !== undefined) bar(rows[1], d.outside);
        if (d.motorTemp !== undefined) bar(rows[2], d.motorTemp);
        if (d.torque !== undefined) { rows[3].color = d.torque < 0 ? "#5dd35d" : "#f07a80"; bar(rows[3], d.torque == null ? null : Math.abs(d.torque), d.torque); }
        if (d.battTemp !== undefined) bar(rows[5], d.battTemp);
    };
    window.kpUpdate({ msg: "NO DATA", speed: 0, rpm: 0, km: 0, cell: 0, batt: null, cabin: null, outside: null, motorTemp: null, invTemp: null, torque: null, battTemp: null });
})();
