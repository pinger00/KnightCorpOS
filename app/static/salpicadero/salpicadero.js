// Built by prototipos/salpicadero/construir.py; edit the prototype.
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

(function () {
  const $ = id => document.getElementById(id), pad = (v, n) => String(Math.max(0, Math.round(v))).padStart(n, "0");
  const lamps = [["CHARGE", 0], ["LOCK", 0], ["DOOR", 0], ["12V", 1], ["TPMS", 1], ["SENTRY", 0]].map(([n, amb]) => {
    const e = document.createElement("span"); e.textContent = n; if (amb) e.classList.add("amb"); $("kp2-lamps").appendChild(e); return e; });
  // Numbered rows: module number, then its bar.
  const cells = Array.from({ length: 16 }, (_, i) => {
    const row = document.createElement("div"); row.style.cssText = "display:flex;align-items:center;gap:5px;flex:1;min-height:4px";
    const n = document.createElement("span"); n.className = "kp-lab kp-dim"; n.style.cssText = "width:14px;text-align:right;font-size:9px"; n.textContent = i + 1;
    const e = document.createElement("i"); e.style.cssText = "display:block;height:100%;min-height:4px;border-radius:1px;background:#2a2a28";
    const track = document.createElement("div"); track.style.cssText = "flex:1;height:100%"; track.appendChild(e);
    // «como lo muestra SMT». Right of each bar: the module's temperature and its cells' mean voltage; the enlarged
    // panel shows its 6 cells (bricks 6i+1…6i+6), lowest of the pack in blue and highest in red.
    const val = document.createElement("span"); val.className = "kp2-val"; val.id = "kp2-val" + i;
    row.append(n, track, val); $("kp2-cells").appendChild(row); return e; });
  // Colours report real problems, not a warm pack. 36 °C after a Supercharger is normal (the car heats the
  // pack to charge fast, and to prepare for it). A module is amber/red when it parts from the others (what
  // Guardian watches) or when it is really hot for any situation; blue only says the pack is cold.
  const band = (t, med) => { const dev = med == null ? 0 : Math.abs(t - med);
    return t >= 55 || dev >= 4 ? "#e8323c" : t >= 50 || dev >= 2.5 ? "#e3c33a" : t < 10 ? "#2c6cd6" : "#39b54a"; };
  const median = a => { const s = [...a].sort((x, y) => x - y); return s.length ? (s.length % 2 ? s[(s.length - 1) / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2) : null; };
  // Car's own mobile coverage (UI_status.UI_cellSignalBars, 0-5), moved here from the speed panel.
  const sig = Array.from({ length: 5 }, () => { const c = document.createElement("i"); $("kp2-sig").appendChild(c); return c; });
  const fuel = Array.from({ length: 20 }, () => { const c = document.createElement("i"); $("kp2-fuel").appendChild(c); return c; });
  const base = window.kpUpdate;
  // Only what comes in a call is touched: a partial update (e.g. just a message) must not blank the rest.
  window.kpUpdate = function (d) {
    base(d);
    if (d.batt !== undefined) $("kp2-batt").textContent = d.batt == null ? "---" : pad(d.batt, 3);
    if (d.cell !== undefined) sig.forEach((c, i) => { c.style.background = d.cell != null && i < d.cell ? "#ff4a5a" : "#3a1c1e"; });
    // Fuel gauge: kWh left over the full pack (both from the car via Tessie). Last fifth red, then amber.
    if (d.kwhLeft !== undefined || d.kwhFull !== undefined) {
      const f = d.kwhLeft != null && d.kwhFull ? d.kwhLeft / d.kwhFull : null, n = f == null ? 0 : Math.max(1, Math.round(f * 20));
      fuel.forEach((c, i) => { c.style.background = i >= n ? "#2a2a28" : n <= 4 ? "#e8323c" : n <= 7 ? "#e3c33a" : "#39b54a"; });
    }
    if (d.status !== undefined) { const st = d.status || {};
      ["charging", "locked", "door", "low12v", "tpms", "sentry"].forEach((k, i) => lamps[i].classList.toggle("on", !!st[k])); }
    if (d.cells === undefined && d.modMin === undefined && d.modMax === undefined) return;
    const ts = Array.isArray(d.cells) ? d.cells : [];
    const ok = ts.filter(t => t != null), med = median(ok);
    cells.forEach((e, i) => { const t = ts[i];
      e.style.width = t == null ? "8%" : Math.min(100, Math.max(8, (t + 10) / 70 * 100)) + "%";
      e.style.background = t == null ? "#2a2a28" : band(t, med); });
    if ($("kp2-val0")) {
      const vs = Array.isArray(d.cellsV) ? d.cellsV : [], okV = vs.filter(x => x != null);
      const vlo = okV.length ? Math.min(...okV) : null, vhi = okV.length ? Math.max(...okV) : null;
      for (let i = 0; i < 16; i++) {
        const t = ts[i], mine = vs.slice(i * 6, i * 6 + 6), got = mine.filter(x => x != null);
        const media = got.length ? (got.reduce((a, b) => a + b, 0) / got.length).toFixed(3) : "-.---";
        const celdas = mine.length ? mine.map(x => x == null ? `<b>-.---</b>`
          : `<b class="${x === vlo ? "lo" : x === vhi ? "hi" : ""}">${x.toFixed(3)}</b>`).join("") : "";
        $("kp2-val" + i).innerHTML = `<span class="t">${t == null ? "--.-" : t.toFixed(1)}°</span>`
          + `<span class="m">${media}</span><span class="c6">${celdas}</span>`;
      }
    }
    // Why the pack is warm, where the label said MÓDULO: charging or getting ready to charge (Tessie).
    if (d.ctx !== undefined && $("kp2-ctx")) $("kp2-ctx").textContent = d.ctx || "MÓDULO";
    // Without per-module values (no OBD yet) Tessie still gives the pack's min and max module temperature.
    const lo = ok.length ? Math.min(...ok) : (d.modMin ?? null), hi = ok.length ? Math.max(...ok) : (d.modMax ?? null);
    $("kp2-min").textContent = lo == null ? "--" : pad(lo, 2);
    $("kp2-max").textContent = hi == null ? "--" : pad(hi, 2);
    $("kp2-delta").textContent = lo == null ? "-.-" : (hi - lo).toFixed(1);
    if (d.cellVMin !== undefined && $("kp2-vdelta")) {
      const vmin = d.cellVMin, vmax = d.cellVMax, ok = vmin != null && vmax != null;
      $("kp2-vrango").textContent = ok ? `${vmin.toFixed(3)} / ${vmax.toFixed(3)}` : "-.--- / -.---";
      $("kp2-vdelta").textContent = ok ? String(Math.round((vmax - vmin) * 1000)).padStart(3, " ") : "---";
      $("kp2-vctx").textContent = !ok ? "SIN DATO DE CELDAS" : d.vEnUso ? "EN CARGA O EN MARCHA: SOLO ORIENTATIVO" : "COCHE EN REPOSO";
      document.querySelector("#kp-right2 .kp2-volt")?.classList.toggle("uso", ok && !!d.vEnUso);   // dimmed: indicative only
    }
  };

  // ---- Panel 4 as Guardian's screen: CELDAS / COCHE / TERMICO prototype. ----
  const NS = "http://www.w3.org/2000/svg", p4pack = $("p4pack");
  for (let i = 0; i < 16 && p4pack; i++) {   // 16 modules, two rows of eight under the floor (mapping unconfirmed)
    const col = Math.floor(i / 2), row = i % 2, r = document.createElementNS(NS, "rect");
    Object.entries({ class: "z", id: "p4z-mod" + (i + 1), x: 92 + col * 13.6, y: row ? 91 : 53, width: 12, height: 34, rx: 1 })
      .forEach(([k, v]) => r.setAttribute(k, v));
    p4pack.appendChild(r);
  }
  const P4 = { celdas: "MODULE °C", coche: "GUARDIAN", termico: "AVERIAS" };
  let p4vista = "celdas", p4peorAv = null, p4peor = {}, p4tocado = 0, p4firma = "";
  // An amber/red tab says «something in that other view»: never on the one being looked at.
  const p4marcar = () => Object.keys(P4).forEach(v => {
    const t = $("p4t-" + v), peor = v === "termico" ? p4peorAv : p4peor[v], m = !!peor && v !== p4vista;
    if (t) { t.classList.toggle("alert", m); t.classList.toggle("crit", m && peor === "crit"); }
  });
  function p4ver(v) {
    p4vista = v;
    Object.keys(P4).forEach(k => { $("p4v-" + k)?.classList.toggle("on", k === v); $("p4t-" + k)?.classList.toggle("on", k === v); });
    $("p4-titulo").textContent = P4[v];
    const ctx = $("kp2-ctx"); if (ctx) ctx.style.visibility = v === "celdas" ? "" : "hidden";   // «CARGANDO» is about the modules
    p4marcar();
  }
  Object.keys(P4).forEach(k => { const t = $("p4t-" + k); if (t) t.onclick = () => { p4tocado = Date.now(); p4ver(k); }; });
  const zonas = z => z === "pack" ? [...Array.from({ length: 16 }, (_, i) => "mod" + (i + 1))] : [z];   // modules first: the car view
  let p4inc = [];
  const p4esc = t => String(t ?? "").replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
  const p4marca = i => i.nivel === "crit" ? "▲" : "●";
  function p4lista() {
    const lista = p4inc.length ? p4inc.map((i, k) => `<div class="${i.nivel}" data-inc="${k}">${p4marca(i)} ${p4esc(i.texto)}</div>`).join("")
                               : `<div class="ok">SIN INCIDENCIAS · GUARDIAN VIGILANDO</div>`;
    document.querySelectorAll("#kp-right2 .incid").forEach(d => { d.innerHTML = lista; });
  }
  // «que al pulsar te explique por qué está en amarillo». Guardian's own words, sent by the server.
  function p4detalle(k) {
    const i = p4inc[k]; if (!i) return;
    const d = i.detalle || {}, l = (t, v) => v ? `<div class="p4d-l">${t ? `<b>${t}</b> ` : ""}${p4esc(v)}</div>` : "";
    const nada = !d.por_que && !d.ultima && !d.que_hacer ? `<div class="p4d-l">Guardian no da más detalle de este aviso.</div>` : "";
    const html = `<div class="p4d ${i.nivel}"><div class="p4d-t">${p4marca(i)} ${p4esc(i.texto)}</div>${l("POR QUÉ:", d.por_que)}`
      + `${l("CUÁNTAS:", d.cuantas)}${l("", d.ultima)}${l("QUÉ HACER:", d.que_hacer)}${nada}<button class="p4d-volver">‹ VOLVER</button></div>`;
    document.querySelectorAll("#kp-right2 .incid").forEach(x => { x.innerHTML = html; });
    p4grande(true);
  }
  function p4incidencias(inc) {
    const firma = JSON.stringify(inc);
    if (firma === p4firma) return;   // Same findings: leave the view the driver chose alone
    p4firma = firma;
    document.querySelectorAll("#kp-right2 svg.coche .z").forEach(z => z.classList.remove("warn", "crit"));
    p4peor = {};
    let critVista = null;
    inc.forEach(i => (i.zonas || []).flatMap(zonas).forEach(id => {
      const z = $("p4z-" + id); if (!z) return;
      z.classList.add(i.nivel);
      const v = z.closest(".vista").id.slice(4);
      if (i.nivel === "crit" || !p4peor[v]) p4peor[v] = i.nivel;
      if (i.nivel === "crit" && !critVista) critVista = v;
    }));
    if (inc.length && !Object.keys(p4peor).length) p4peor.coche = inc.some(i => i.nivel === "crit") ? "crit" : "warn";
    p4inc = inc;
    // Each zone remembers its finding, so a tap on it explains it (the first finding wins on a shared zone).
    document.querySelectorAll("#kp-right2 svg.coche [data-inc]").forEach(z => z.removeAttribute("data-inc"));
    inc.forEach((i, k) => (i.zonas || []).flatMap(zonas).forEach(id => {
      const z = $("p4z-" + id); if (z && !z.hasAttribute("data-inc")) z.setAttribute("data-inc", k); }));
    p4lista();
    // Something serious takes the panel by itself (unless the driver touched a tab in the last minute); a trend only marks the tab.
    const grave = critVista || (inc.some(i => i.nivel === "crit") ? "coche" : null);
    if (grave && Date.now() - p4tocado > 60000) p4ver(grave); else p4marcar();
  }
  // AVERIAS. d.termico = {key: [text, level]}, d.averias = the server's {lista, antiguas}. The buttons need the big panel (a
  // first tap enlarges it) and a second tap to confirm; «DESHACER» stays 20 s. Not while driving.
  let p4av = null, p4datos = {}, p4seguro = null, p4hecho = null, p4rodando = false, p4avHtml = "";
  const p4fecha = t => { const x = new Date(t * 1000); return `${String(x.getDate()).padStart(2, "0")}/${String(x.getMonth() + 1).padStart(2, "0")}`; };
  function p4pintarAv() {
    const caja = $("p4-av"); if (!caja) return;
    const lista = p4av ? p4av.lista : [];
    const fila = a => {
      const boton = p4rodando ? "" : `<button data-av="${p4esc(a.codigo)}" class="${p4seguro === a.codigo ? "seguro" : ""}">${p4seguro === a.codigo ? "¿SEGURO?" : "RESUELTO"}</button>`;
      return `<div class="fila ${a.nivel}"><span class="t">${a.nivel === "crit" ? "▲" : a.nivel === "warn" ? "●" : "○"} ${p4esc(a.texto)}`
        + `<small>${a.veces === 1 ? "1 vez" : a.veces + " veces"} · ${p4fecha(a.ultima)}</small></span>${boton}</div>`;
    };
    // What Guardian watches by itself (cells read at rest, capacity). No button: it goes away when the reading does.
    const vigila = ((p4av && p4av.vigilancia) || []).map(v => `<div class="fila ${v.nivel}"><span class="t">${v.nivel === "crit" ? "▲" : "●"} ${p4esc(v.texto)}</span></div>`).join("");
    const c = p4av && p4av.celdas;
    const celdas = !p4av ? "" : `<div class="pie">${c ? `CELDAS EN REPOSO: ${c.delta} mV · LA MAS BAJA, LA ${c.peor} (MODULO ${c.modulo}) · ${p4fecha(c.fecha)} · ${c.lecturas} ${c.lecturas === 1 ? "LECTURA" : "LECTURAS"}${c.pendiente ? " · SIN EQUILIBRAR HACE SEMANAS: CARGA LENTA AL 90 % O MAS Y VUELVE A MIRAR" : ""}` : "CELDAS EN REPOSO: SIN LECTURAS TODAVIA"}</div>`;
    const html = vigila + (p4hecho ? `<div class="fila hecho"><span class="t">✓ ${p4esc(p4hecho.texto)}</span><button data-deshacer="1">DESHACER</button></div>` : "")
      + (!p4av ? `<div class="fila">SIN DATOS DE GUARDIAN</div>` : lista.length ? lista.map(fila).join("") : `<div class="fila">SIN AVISOS PENDIENTES</div>`) + celdas
      + (p4rodando && lista.length ? `<div class="pie">PARA EL COCHE PARA MARCARLOS</div>` : "")
      + `<div class="pie">${p4av && p4av.antiguas ? `${p4av.antiguas} DE HACE MAS DE UN AÑO, EN GUARDIAN` : "HISTORIAL EN GUARDIAN"} <button data-guardian="1">ABRIR ›</button></div>`;
    if (html !== p4avHtml) { p4avHtml = html; caja.innerHTML = html; }   // only when it changes: a tap must not lose its button
  }
  function p4averias(d) {
    if (d.termico) { p4datos = d.termico;
      Object.entries(p4datos).forEach(([k, [txt, nivel]]) => { const e = $("p4x-" + k), c = $("p4d-" + k); if (!e) return;
        const t = txt == null ? "--" : txt; if (e.textContent !== t) e.textContent = t;
        const cls = "p4-dato" + (txt == null ? "" : " " + nivel); if (c.className !== cls) c.className = cls; }); }
    if (d.averias !== undefined) p4av = d.averias && Array.isArray(d.averias.lista) ? d.averias : null;
    if (d.speed != null) p4rodando = d.speed > 5;
    const niveles = [...Object.values(p4datos).filter(x => x[0] != null).map(x => x[1]), ...(p4av ? [...p4av.lista, ...(p4av.vigilancia || [])].map(a => a.nivel) : [])];
    p4peorAv = niveles.includes("crit") ? "crit" : niveles.includes("warn") ? "warn" : null;
    p4pintarAv(); p4marcar();
  }
  async function p4marcarAviso(codigo, resuelto) {
    const a = p4av && p4av.lista.find(x => x.codigo === codigo);
    try {
      const r = await fetch("/api/salpicadero/averias/" + encodeURIComponent(codigo), { method: "POST", credentials: "same-origin",
        headers: { "Content-Type": "application/json" }, body: JSON.stringify({ resuelto }) });
      const j = await r.json(); if (!r.ok || !j.ok) throw 0;
      p4av = j.averias || p4av;
      p4hecho = resuelto ? { codigo, texto: a ? a.texto : codigo } : null;
      if (p4hecho) setTimeout(() => { if (p4hecho && p4hecho.codigo === codigo) { p4hecho = null; p4pintarAv(); } }, 20000);
    } catch (_) { p4avHtml = ""; $("p4-av").insertAdjacentHTML("afterbegin", `<div class="fila warn">SIN CONEXION: NO SE HA GUARDADO</div>`); setTimeout(p4pintarAv, 4000); return; }
    p4pintarAv();
  }
  $("p4-av")?.addEventListener("click", e => {
    const b = e.target.closest("button"); if (!b) return;
    if (!p4panel.classList.contains("kp-grande")) return;   // small: the tap only enlarges the panel
    e.stopPropagation();
    if (b.dataset.guardian) { location.href = "/guardian/"; return; }
    if (b.dataset.deshacer) { const c = p4hecho && p4hecho.codigo; if (c) p4marcarAviso(c, false); return; }
    const c = b.dataset.av;
    if (p4seguro === c) { p4seguro = null; p4marcarAviso(c, true); return; }
    p4seguro = c; p4pintarAv(); setTimeout(() => { if (p4seguro === c) { p4seguro = null; p4pintarAv(); } }, 4000);
  });
  const base4 = window.kpUpdate;
  window.kpUpdate = function (d) {
    base4(d);
    if (d.termico || d.averias !== undefined) p4averias(d);
    if (d.guardian !== undefined) p4incidencias(Array.isArray(d.guardian) ? d.guardian : []);
  };
  // A tap on the drawing enlarges the panel over the voicebox; another tap, or 45 s, puts it back. The tabs keep working.
  const p4panel = $("kp-right2");
  let p4cierre = 0;
  function p4grande(on) {
    p4panel.classList.toggle("kp-grande", on);
    if (!on && p4panel.querySelector(".p4d")) p4lista();   // closing leaves the list, not an old explanation
    clearTimeout(p4cierre);
    if (on) p4cierre = setTimeout(() => p4grande(false), 60000);
  }
  document.querySelectorAll("#kp-right2 .vista").forEach(v => v.addEventListener("click", e => {
    if (e.target.closest(".p4d-volver")) { p4lista(); return; }
    const z = e.target.closest("[data-inc]");
    if (z) { p4detalle(+z.getAttribute("data-inc")); return; }
    if (e.target.closest(".p4d")) return;   // reading an explanation: a stray tap does not close it
    p4grande(!p4panel.classList.contains("kp-grande"));
  }));
  // A visible close button, and a tap outside the panel also closes it.
  const p4x = document.createElement("button");
  p4x.className = "p4-cerrar"; p4x.textContent = "✕ CERRAR";
  p4x.onclick = e => { e.stopPropagation(); p4grande(false); };
  p4panel.appendChild(p4x);
  document.addEventListener("click", e => {
    if (p4panel.classList.contains("kp-grande") && !p4panel.contains(e.target)) {
      e.stopPropagation(); e.preventDefault();   // that tap only closes: it must not press a voicebox button underneath
      p4grande(false);
    }
  }, true);
})();

// ---- On the real page. /api/salpicadero gives every field already merged by the server: the CAN (panda),
// Scan My Tesla's OBDLink and Tessie, any subset; for each field the fastest source with a fresh value. A field that
// is missing or too old is not sent, and here it goes to dashes: never an old value shown as current.
// Polled every second while a live source (CAN or OBDLink) is sending, every 30 s with only Tessie.
// The song comes from PREX's own music player; date and time from the car's clock (CAN) or this screen's.
(function () {
  const $ = id => document.getElementById(id);
  const two = n => String(n).padStart(2, "0");
  const fmt = d => `${two(d.getDate())}-${two(d.getMonth() + 1)}-${d.getFullYear()} ${two(d.getHours())}:${two(d.getMinutes())}`;
  const dashes = () => {
    ["kp-spd", "kp-rpm", "kp-set"].forEach(id => { const e = $(id); if (e) e.textContent = "---"; });
    // also what comes with them: the last temperatures and power stayed on screen as if current.
    window.kpUpdate({ torque: null, power: null, gear: null, motorTemp: null, invTemp: null, battTemp: null });
  };
  dashes();
  window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", batt: null, cell: null, time: fmt(new Date()), km: null, odo: null, range: null, kwh: null, kwhLeft: null, counter: 2 });   // RANGE: no trip yet
  let carClock = null, kwhStart = null, live = false, timer = null, busy = false, lastOk = Date.now(), lastFast = 0;
  setInterval(() => window.kpUpdate({ time: carClock || fmt(new Date()) }), 15000);

  // One status line, most important first (as the prototype's replay). [text, important, level].
  const pilotoVivo = () => !!(local.motorFuente && local.motorFuente.v === "panda" && Date.now() - local.motorFuente.t < 3000) || !!(F.can && F.can.ok);
  function status(g, fast) {
    if (g("low12v")) return ["BATERIA 12V BAJA", true, "crit"];
    if (g("door") && g("speed") > 3) return ["PUERTA ABIERTA", true, "crit"];
    if (g("visionFrozen")) return ["CAMARA CONGELADA", true, g("steerAuto") ? "crit" : "warn"];
    if (g("calStatus") === 1 && g("calPct") >= 100 && g("planValid") === false) return ["PREXPILOT SIN PLAN", true, g("steerAuto") ? "crit" : "warn"];
    if (g("tpmsMin") != null && g("tpmsMin") < 2.6) return ["PRESION DE RUEDA BAJA", true, "warn"];
    if (g("calStatus") != null && (g("calStatus") !== 1 || g("calPct") < 100)) return ["PREXPILOT CALIBRANDO " + Math.round(g("calPct") || 0) + "%", true, "info"];
    if (g("steerAuto")) return ["MODO AUTO ACTIVADO", true, "info"];
    if (g("cruise")) return ["CRUCERO A " + g("cruiseSet"), false, "info"];
    if (!fast) return null;
    // nobody sends calStatus from the P30 any more. The panda's frames come from PrexPilot itself, so they mean it is on.
    if (g("calStatus") == null) return pilotoVivo() ? ["PREXPILOT ENCENDIDO - DOBLE PALANCA PARA ACTIVAR", false, "info"] : ["PREXPILOT APAGADO", false, "info"];
    if (!(g("speed") >= 29)) return ["PREXPILOT ACTIVABLE DESDE 29 KM/H", false, "info"];
    return ["PREXPILOT DISPONIBLE - DOBLE PALANCA PARA ACTIVAR", false, "info"];
  }

  // Bad coverage in the car: one request at a time with a 4 s limit, so they never pile up and an old
  // answer never overwrites a newer one; while there is no answer the panels say so instead of showing old numbers.
  function noLink() {
    const s = Math.round((Date.now() - lastOk) / 1000);
    if (!live || s < 3) return;   // only Tessie: nothing fast to lose
    if (localFresh()) { render(); return; }   // the app's OBD still feeds the panels
    if (s >= 10) dashes();
    window.kpUpdate({ msg: `SIN CONEXION CON ${(window.PREX_NOMBRE || "PREX").toUpperCase()} - HACE ${s} S`, important: true, level: "warn" });
  }

  async function poll() {
    if (busy) return;
    busy = true;
    let r = null;
    const ctl = new AbortController(), limit = setTimeout(() => ctl.abort(), 4000);
    try {
      const res = await fetch("/api/salpicadero?ligero=1", { cache: "no-store", credentials: "same-origin", signal: ctl.signal });
      if (res.ok) r = await res.json();
    } catch (_) { r = null; } finally { clearTimeout(limit); busy = false; }
    if (!r) { noLink(); return; }
    lastOk = Date.now();
    C = r.campos || {}; F = r.fuentes || {}; R = r;
    render();
  }

  // The app sends local CAN/OBD updates up to 20 times a second. Update the driving
  // instruments on the next animation frame and keep the full dashboard at 5 Hz.
  const viajeInfo = () => { const v = Array.isArray(R.viaje) ? R.viaje : [], k = Math.floor(Date.now() / 5000) % 4; return k < v.length ? v[k] : null; };
  let local = {}, C = {}, F = {}, R = {}, lastRender = 0, pending = null, drivingFrame = null, napTimer = null;
  const localFresh = () => Object.keys(local).some(k => Date.now() - local[k].t < 3000);
  const fastKeys = ["speedShown", "speed", "rpm", "gear", "power", "cruiseSet", "napPedido", "accEstado", "accPedida", "accDist"];
  // PrexPilot's adaptive cruise (accEstado…, every 0.5 s from the P30); hidden if older than 2 s.
  const accOf = now => {
    if (!local.accEstado || now - local.accEstado.t > 2000) return null;
    const v = k => local[k] ? local[k].v : null;
    return { estado: v("accEstado"), actua: !!v("accActua"), bloqueado: !!v("accBloqueado"), marcada: v("accMarcada"),
             pedida: v("accPedida"), dist: v("accDist"), delante: v("accDelante"), distancia: v("accDistancia") };
  };
  // «Sigue a NAP»: NAP in shadow on the P30 (PrexPilot NapSombra → PandaMotorReceiver → LocalCarData). Shown only
  // while fresh (0.5 s), at 30 km/h or more and with no indicator on, as NAP would only steer then.
  const napOf = now => {
    const ok = k => local[k] && now - local[k].t < 500;
    if (!ok("napPedido") || !ok("napVolante") || local.napBlink?.v) return null;
    const v = (local.speed && now - local.speed.t < 1000) ? local.speed.v : null;
    if (v == null || v < 30) return null;
    return { pedido: local.napPedido.v, volante: local.napVolante.v, tope: !!local.napTope?.v };
  };

  function renderDriving() {
    drivingFrame = null;
    const now = Date.now();
    const fresh = k => local[k] && now - local[k].t < 3000;
    const data = {};
    const speed = (fresh("speedShown") ? local.speedShown.v : null) ?? (fresh("speed") ? local.speed.v : null);
    if (speed != null) {
      data.speed = speed;
      data.cruiseSet = fresh("cruiseSet") ? local.cruiseSet.v : C.cruiseSet?.v;
    }
    for (const k of ["rpm", "gear", "power"]) if (fresh(k)) data[k] = local[k].v;
    if (local.napPedido) {
      data.steer = fresh("steer") ? local.steer.v : C.steer?.v; data.nap = napOf(now);
      // if the P30 stops sending, nothing else would redraw: hide NAP's request once it goes stale.
      clearTimeout(napTimer);
      if (data.nap) napTimer = setTimeout(() => { if (drivingFrame === null) drivingFrame = requestAnimationFrame(renderDriving); }, 520);
    }
    if (local.accEstado) data.acc = accOf(now);
    if (Object.keys(data).length) window.kpUpdate(data);
  }

  window.prexLocalPanels = f => {
    if (!f) return;
    const t = Date.now();
    const changed = fastKeys.some(k => Object.prototype.hasOwnProperty.call(f, k) &&
      (!local[k] || local[k].v !== f[k] || t - local[k].t >= 3000));
    for (const k in f) if (k[0] !== "_") local[k] = { v: f[k], t };
    if (changed && drivingFrame === null) drivingFrame = requestAnimationFrame(renderDriving);
    if (pending === null) pending = setTimeout(() => { pending = null; render(); }, Math.max(0, 200 - (t - lastRender)));
  };

  const SLOW = { motorTemp: 120000, invTemp: 120000, modMin: 120000, modMax: 120000, cells: 120000, cellVMin: 120000, cellVMax: 120000,
    cellsV: 120000, batt: 120000, range: 120000, odo: 600000, packV: 10000, gear: 8000 };

  // TRIP: the app counts km since it started and never went back to zero. Here the trip's own: it starts again
  // after 15 min without data (as the server's trip) and survives a page reload; the server's figure if it is larger.
  let viaje = null;
  try { viaje = JSON.parse(localStorage.getItem("prexViaje")); } catch (_) {}
  function kmViaje(fresco) {
    const t = Date.now();
    if (fresco) {
      const x = local.km.v;
      if (!viaje || !(t - viaje.t < 900000) || !(viaje.km >= 0)) { viaje = { km: 0, x, t }; kwhStart = null; }
      const d = x - viaje.x;
      if (d > 0 && d < 300) viaje.km += d; else if (d < 0 && x < 5) viaje.km += x;   // the app started again: its count is from zero
      const guarda = !viaje.g || t - viaje.g > 10000;
      viaje.x = x; viaje.t = t;
      if (guarda) { viaje.g = t; try { localStorage.setItem("prexViaje", JSON.stringify(viaje)); } catch (_) {} }
    }
    const s = C.km && t - lastOk < 10000 ? C.km.v : null, m = viaje && t - viaje.t < 900000 ? viaje.km : null;
    return s == null ? m : m == null ? s : Math.max(s, m);
  }

  // panel AVERIAS. [text, "ok" | "warn" | "crit"]. Limits are ours and provisional, except the modules' (the ones of the
  // cells view). Cells are only judged at rest: under load or charge the difference is normal, so it is shown without colour.
  function diagnostico(g) {
    const n = (v, a, r) => v >= r ? "crit" : v >= a ? "warn" : "ok", hay = v => v != null && Number.isFinite(Number(v));
    const c = (v, a, r) => hay(v) ? [`${Math.round(v)}°C`, n(v, a, r)] : [null, "ok"];
    const ts = (Array.isArray(g("cells")) ? g("cells") : []).filter(hay);
    const lo = ts.length ? Math.min(...ts) : g("modMin"), hi = ts.length ? Math.max(...ts) : g("modMax");
    const dm = hay(lo) && hay(hi) ? hi - lo : null, dv = hay(g("cellVMin")) && hay(g("cellVMax")) ? Math.round((g("cellVMax") - g("cellVMin")) * 1000) : null;
    const enUso = !!g("charging") || Math.abs(g("power") || 0) > 1 || (g("speed") ?? g("speedShown") ?? 0) > 1;
    const floja = g("batt") != null && g("batt") < 25;   // Guardian's limits (cells.py): twice as wide on a low battery
    const v12 = g("v12"), baja = g("low12v");
    return { motor: c(g("motorTemp"), 110, 130), inversor: c(g("invTemp"), 75, 90), bateria: c(hi, 50, 55),
      dmod: dm == null ? [null, "ok"] : [`${dm.toFixed(1)}°C`, n(dm, 2.5, 4)],
      dcel: dv == null ? [null, "ok"] : [`${dv} mV`, enUso ? "uso" : n(dv, floja ? 60 : 30, floja ? 100 : 50)],
      v12: baja ? ["BAJA", "crit"] : hay(v12) ? [`${Number(v12).toFixed(1)} V`, "ok"] : baja === false ? ["OK", "ok"] : [null, "ok"] };
  }

  function render() {
    lastRender = Date.now();
    // the app's own OBD values (window.prexLocal) win while fresh: no round trip to the server for them.
    const fresh = k => local[k] && Date.now() - local[k].t < 3000;
    // the OBD comes round every ~7 s, so without the server
    // these went to dashes after 3 s. Slow values keep for as long as in the server's merge (CADUCIDAD_CAMPO).
    const slow = k => SLOW[k] && local[k] && Date.now() - local[k].t < SLOW[k];
    const g = k => (fresh(k) ? local[k].v : C[k] ? C[k].v : slow(k) ? local[k].v : null), has = k => fresh(k) || !!C[k];
    const mine = localFresh();
    const fast = mine || !!((F.can && F.can.ok) || (F.smt && F.smt.ok));
    if (fast) lastFast = Date.now();
    // Keep asking every second for 5 min after the last live data, so a sender back from a coverage gap shows at once.
    const want = Date.now() - lastFast < 300000;
    if (want !== live) { live = want; clearInterval(timer); timer = setInterval(poll, live ? 1000 : 30000); }
    if (!Object.keys(C).length && !mine) { dashes(); window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", lights: {} }); return; }
    if (!has("speed") && !has("speedShown")) $("kp-spd").textContent = "---";
    if (!has("rpm") && !(window.prexV8 && Date.now() - window.prexV8.t < 500)) $("kp-rpm").textContent = "---";   // the V8's tachometer keeps its digits
    kmViaje(fresh("km"));   // first: a new trip also starts its kWh
    // Trip energy: pack energy (Tessie) when the panels first saw it, minus now.
    if (g("kwhLeft") != null && kwhStart == null) kwhStart = g("kwhLeft");
    carClock = g("clock") ? fmt(new Date(g("clock") * 1000)) : null;
    const d = {
      speed: (fresh("speedShown") ? local.speedShown.v : null) ??
             (fresh("speed") ? local.speed.v : null) ?? g("speedShown") ?? g("speed"), rpm: g("rpm"), torque: g("torque"), power: g("power"),
      gear: g("gear"), steer: g("steer"), steerAuto: !!g("steerAuto"), steerPlan: g("steerPlan"), cruiseSet: g("cruiseSet"),
      nap: napOf(Date.now()), acc: accOf(Date.now()),
      lights: { lo: !!g("lo"), hi: !!g("hi"), left: !!g("left"), right: !!g("right"), brake: !!g("brake"), regen: !!g("regen") || g("power") < -2, cruise: !!g("cruise") },
      cell: g("bars"), motorTemp: g("motorTemp"), invTemp: g("invTemp"), cabin: g("cabin"), outside: g("outside"),
      batt: g("batt"), range: g("range"), odo: g("odo"), km: kmViaje(fresh("km")), autoKm: g("autoKm"),
      kwh: kwhStart != null && g("kwhLeft") != null ? Math.max(0, kwhStart - g("kwhLeft")) : null,
      // The fuel gauge: energy left and the full pack it implies (Tessie gives both kWh left and %).
      kwhLeft: g("kwhLeft"), kwhFull: g("kwhLeft") != null && g("batt") > 5 ? g("kwhLeft") / (g("batt") / 100) : null,
      battTemp: g("modMax"), cells: Array.isArray(g("cells")) ? g("cells") : [], modMin: g("modMin"), modMax: g("modMax"),
      // Cell voltages (OBD): the spread is only meaningful at rest, not charging or driving.
      cellVMin: g("cellVMin"), cellVMax: g("cellVMax"), cellsV: Array.isArray(g("cellsV")) ? g("cellsV") : [], vEnUso: !!g("charging") || Math.abs(g("power") || 0) > 1 || (g("speed") ?? g("speedShown") ?? 0) > 1,
      // Charging: the window alternates, 6 s the charge and 4 s the date and time .
      // without charging, the last PrexPilot trip takes 10 s of every 20 (viajeInfo).
      info: g("charging") ? (Math.floor(Date.now() / 1000) % 10 < 6 ? `CARGA ${Math.round(g("chargeKw") || 0)}KW BAT ${Math.round(g("batt") || 0)}` : null) : viajeInfo(),
      status: { locked: !!g("locked"), sentry: !!g("sentry"), charging: !!g("charging"), door: !!g("door"),
                low12v: !!g("low12v"), tpms: g("tpmsMin") != null && g("tpmsMin") < 2.6 },
      time: carClock || fmt(new Date()),
      ctx: g("charging") ? "CARGANDO" : g("precond") ? "PREPARANDO" : null,
      // Panel 4: Guardian's findings drawn on the car, and the thermal view's figures that some source gives.
      guardian: Array.isArray(R.guardian) ? R.guardian : [],
      averias: R.averias,
      termico: diagnostico(g),
    };
    // The voicebox turbine follows the motor: script.js reads this while FUEL is on.
    if (!fresh("rpm")) window.prexMotor = { rpm: g("rpm"), power: g("power"), pedal: g("pedal"), gear: g("gear"), t: Date.now() };   // the app's own: script.js
    // TRIP once the CAN measures the trip; only the first time, so a tap (KM, RANGE, AUTO) stays (it went back every second).
    if (has("km") && !window.kpTripPuesto) { d.counter = 1; window.kpTripPuesto = true; }
    const st = mine && live && Date.now() - lastOk > 4000 ? [`SIN CONEXION CON ${(window.PREX_NOMBRE || "PREX").toUpperCase()} - DATOS DEL OBD`, false, "warn"] : status(g, fast);
    if (st) Object.assign(d, { msg: st[0], important: st[1], level: st[2] });
    else {   // only Tessie: say how old its data is, as before
      const at = C.batt ? new Date((R.now - C.batt.age) * 1000) : null, when = at ? ` DE LAS ${two(at.getHours())}:${two(at.getMinutes())}` : "";
      Object.assign(d, { msg: (g("online") === false ? "COCHE DORMIDO - " : "") + "DATOS DE TESSIE" + when, important: false, level: "info" });
    }
    // where the motor's rpm
    // come from (the app's LocalCarData: PrexPilot's panda over Wi-Fi, or the OBD) and how many a second, 4 s of
    // every 12, over the song; never over a warning.
    const mf = fresh("motorFuente") ? local.motorFuente.v : null, mhz = fresh("motorHz") ? local.motorHz.v : null;
    if (mf && !(st && st[1]) && Math.floor(Date.now() / 1000) % 12 < 4) {
      const rate = mhz == null ? "" : mhz < 0.5 ? " MENOS DE 1 POR SEG" : ` ${Math.round(mhz)} POR SEG`;   // no «/» or «.»: the 14-segment font may lack them
      Object.assign(d, { msg: (mf === "panda" ? "MOTOR: PANDA" : "MOTOR: OBD") + rate, important: true, level: "info" });
    }
    window.kpUpdate(d);
  }
  poll();
  timer = setInterval(poll, 30000);

  // The last trip's two texts (server: prex_ultimo_viaje, ≤ 36 h old), 5 s each, then 10 s of date and time. Parked, the
  // poll is every 30 s, so this keeps them turning; charging keeps its own message.
  setInterval(() => { if (!(C.charging && C.charging.v)) window.kpUpdate({ info: viajeInfo() }); }, 5000);

  let lastSong;
  setInterval(() => {
    let song = null;
    try { const now = window.PrexMusic?.nowPlaying?.(); song = now && now.playing ? now.title : null; } catch (_) {}
    if (song !== lastSong) { lastSong = song; window.kpUpdate({ song }); }
  }, 2000);
})();
