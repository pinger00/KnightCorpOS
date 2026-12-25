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
    const sel = ["KM", "TRIP", "RANGE"].map(n => {
        const w = document.createElement("div");
        w.style.cssText = "display:flex;flex-direction:column;align-items:center;gap:2px;cursor:pointer";
        w.innerHTML = `<span class="kp-lab kp-dim" style="font-size:10px">${n}</span><div style="width:38px;height:9px;border-radius:1px;background:#4a4a46"></div>`;
        $("kp-sel").appendChild(w); return w.lastChild;
    });
    function counter() {
        sel.forEach((b, i) => { b.style.background = i === mode ? "#f5b98a" : "#4a4a46"; });
        const v = [last.odo, last.km, last.range][mode], g = $("kp-km").previousElementSibling;
        g.textContent = mode === 0 ? "888888" : "888.8";
        $("kp-km").textContent = v == null ? (mode === 0 ? "------" : "---.-") : mode === 0 ? pad(v, 6) : v.toFixed(1).padStart(5, "0");
        // TRIP: energy used on the trip. KM and RANGE: energy left in the pack, the «fuel».
        const e = mode === 1 ? last.kwh : last.kwhLeft;
        $("kp-kwh").textContent = e == null ? "--.--" : e >= 100 ? e.toFixed(1) : e.toFixed(2).padStart(5, "0");
    }
    $("kp-sel").onclick = () => { mode = (mode + 1) % 3; counter(); };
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
    // Each bar: label, colour, value range. Cabin and outside air, MCU (Tegra) temperature, motor torque and
    // battery come from the chassis bus or Tessie; battery temperature only if the BMS shows up on the bus.
    const rows = [["CABIN °C", "#f07a80", 0, 40], ["OUTSIDE °C", "#e3ef7a", -10, 40], ["MCU °C", "#e3ef7a", 30, 90],
                  ["TORQUE Nm", "#f07a80", 0, 400], ["12V V", "#e3ef7a", 11, 15], ["BATT °C", "#f07a80", 0, 50]].map(([name, color, lo, hi], k) => {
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
    // d: speed km/h, rpm (motor), km (selected counter), cell (0-5 bars), batt (%), lights {lo, hi, left, right,
    // brake, regen, cruise}, cabin/outside/mcu °C, torque Nm (negative = regeneration), battTemp °C or null.
    window.kpUpdate = function (d) {
        if (d.speed != null) {
            $("kp-spd").textContent = pad(d.speed, 3);
            const n = Math.round(d.speed / 10), set = d.cruiseSet ? Math.round(d.cruiseSet / 10) - 1 : -1;
            sbar.forEach((c, i) => { c.style.background = i === set ? "#ffffff" : i < n ? zone(i * 10 * RPM_PER_KMH) : "#3a3a36"; });
        }
        if (d.rpm != null) { $("kp-rpm").textContent = pad(d.rpm / 100, 3); const n = Math.round(Math.min(d.rpm, RPM_MAX) / RPM_MAX * N);
            arc.forEach((s, i) => s.setAttribute("fill", zone((i + .5) / N * RPM_MAX, i >= n))); }
        ["odo", "km", "range", "kwh", "kwhLeft"].forEach(k => { if (d[k] !== undefined) last[k] = d[k]; });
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
        // kW bar (was 4G): motor shaft power = torque × rpm, 0-150 kW full scale; green while regenerating.
        if (d.power !== undefined) fill(sig, d.power == null ? 0 : Math.min(14, Math.round(Math.abs(d.power) / 150 * 14)),
                                        d.power < 0 ? "#5dd35d" : "#ff4a5a", "#3a1c1e");
        if (d.gear !== undefined) document.querySelectorAll("#kp-gear span").forEach(e => e.classList.toggle("on", e.textContent === d.gear));
        // Date and time, unless there is something to say: charging (kW and %) or a Guardian report.
        if (d.time !== undefined) last.time = d.time;
        if (d.info !== undefined) last.info = d.info;
        if (d.time !== undefined || d.info !== undefined)
            $("kp-search").textContent = seg(last.info || last.time || "-- -- ---- --:--").replace(/ /g, "!").slice(0, 18);
        if (d.v12 !== undefined) bar(rows[4], d.v12);   // 12 V supply the panda measures (grabar.py logs it since)
        if (d.lights) LAMPS.forEach(([k, , color], i) => {
            // The car reports an indicator as on while it is set; blink it here like the real lamp (~1.5 Hz).
            const on = d.lights[k] && (k !== "left" && k !== "right" || Date.now() % 660 < 380);
            lights[i].classList.toggle("on", !!on); lights[i].style.background = on ? color : "";
        });
        if (d.cabin !== undefined) bar(rows[0], d.cabin);
        if (d.outside !== undefined) bar(rows[1], d.outside);
        if (d.mcu !== undefined) bar(rows[2], d.mcu);
        if (d.torque !== undefined) { rows[3].color = d.torque < 0 ? "#5dd35d" : "#f07a80"; bar(rows[3], d.torque == null ? null : Math.abs(d.torque), d.torque); }
        if (d.battTemp !== undefined) bar(rows[5], d.battTemp);
    };
    window.kpUpdate({ msg: "NO DATA", speed: 0, rpm: 0, km: 0, cell: 0, batt: null, cabin: null, outside: null, mcu: null, torque: null, battTemp: null });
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
  const P4 = { celdas: "MODULE °C", coche: "GUARDIAN", termico: "TERMICO" };
  let p4vista = "celdas", p4peor = {}, p4tocado = 0, p4firma = "";
  // An amber/red tab says «something in that other view»: never on the one being looked at.
  const p4marcar = () => Object.keys(P4).forEach(v => {
    const t = $("p4t-" + v), m = !!p4peor[v] && v !== p4vista;
    if (t) { t.classList.toggle("alert", m); t.classList.toggle("crit", m && p4peor[v] === "crit"); }
  });
  function p4ver(v) {
    p4vista = v;
    Object.keys(P4).forEach(k => { $("p4v-" + k)?.classList.toggle("on", k === v); $("p4t-" + k)?.classList.toggle("on", k === v); });
    $("p4-titulo").textContent = P4[v];
    const ctx = $("kp2-ctx"); if (ctx) ctx.style.visibility = v === "celdas" ? "" : "hidden";   // «CARGANDO» is about the modules
    p4marcar();
  }
  Object.keys(P4).forEach(k => { const t = $("p4t-" + k); if (t) t.onclick = () => { p4tocado = Date.now(); p4ver(k); }; });
  const zonas = z => z === "pack" ? [...Array.from({ length: 16 }, (_, i) => "mod" + (i + 1)), "pack_t"] : [z];   // modules first: the car view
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
  const base4 = window.kpUpdate;
  window.kpUpdate = function (d) {
    base4(d);
    if (d.termico) Object.entries(d.termico).forEach(([k, v]) => { const e = $("p4x-" + k); if (e) e.textContent = v == null ? "--" : v; });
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

// ---- On the real page. /api/salpicadero gives every field already merged by the server: the CAN (panda), Scan My
// Tesla's OBDLink and Tessie, any subset; for each field the fastest source with a fresh value. A field that is
// missing or too old is not sent, and here it goes to dashes: never an old value shown as current. Polled every
// second while a live source (CAN or OBDLink) is sending, every 30 s with only Tessie. The song comes from PREX's
// own music player; date and time from the car's clock (CAN) or this screen's.
(function () {
  const $ = id => document.getElementById(id);
  const two = n => String(n).padStart(2, "0");
  const fmt = d => `${two(d.getDate())}-${two(d.getMonth() + 1)}-${d.getFullYear()} ${two(d.getHours())}:${two(d.getMinutes())}`;
  const dashes = () => ["kp-spd", "kp-rpm", "kp-set"].forEach(id => { const e = $(id); if (e) e.textContent = "---"; });
  dashes();
  window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", batt: null, cell: null, time: fmt(new Date()), km: null, odo: null, range: null, kwh: null, kwhLeft: null, counter: 2 });   // RANGE: no trip yet
  let carClock = null, kwhStart = null, live = false, timer = null, busy = false, lastOk = Date.now(), lastFast = 0;
  setInterval(() => window.kpUpdate({ time: carClock || fmt(new Date()) }), 15000);

  // One status line, most important first (as the prototype's replay). [text, important, level].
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
    if (g("calStatus") == null) return ["PREXPILOT APAGADO", false, "info"];
    if (!(g("speed") >= 29)) return ["PREXPILOT ACTIVABLE DESDE 29 KM/H", false, "info"];
    return ["PREXPILOT DISPONIBLE - DOBLE PALANCA PARA ACTIVAR", false, "info"];
  }

  // Bad coverage in the car: one request at a time with a 4 s limit, so they never pile up and an old answer never
  // overwrites a newer one; while there is no answer the panels say so instead of showing old numbers.
  function noLink() {
    const s = Math.round((Date.now() - lastOk) / 1000);
    if (!live || s < 3) return;   // only Tessie: nothing fast to lose
    if (s >= 10) dashes();
    window.kpUpdate({ msg: `SIN CONEXION CON PREX - HACE ${s} S`, important: true, level: "warn" });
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
    const C = r.campos || {}, F = r.fuentes || {};
    const g = k => (C[k] ? C[k].v : null), has = k => !!C[k];
    const fast = !!((F.can && F.can.ok) || (F.smt && F.smt.ok));
    if (fast) lastFast = Date.now();
    // Keep asking every second for 5 min after the last live data, so a sender back from a coverage gap shows at once.
    const want = Date.now() - lastFast < 300000;
    if (want !== live) { live = want; clearInterval(timer); timer = setInterval(poll, live ? 1000 : 30000); }
    if (!Object.keys(C).length) { dashes(); window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", lights: {} }); return; }
    if (!has("speed") && !has("speedShown")) $("kp-spd").textContent = "---";
    if (!has("rpm")) $("kp-rpm").textContent = "---";
    // Trip energy: pack energy (Tessie) when the panels first saw it, minus now.
    if (g("kwhLeft") != null && kwhStart == null) kwhStart = g("kwhLeft");
    carClock = g("clock") ? fmt(new Date(g("clock") * 1000)) : null;
    const d = {
      speed: g("speedShown") ?? g("speed"), rpm: g("rpm"), torque: g("torque"), power: g("power"),
      gear: g("gear"), steer: g("steer"), steerAuto: !!g("steerAuto"), steerPlan: g("steerPlan"), cruiseSet: g("cruiseSet"),
      lights: { lo: !!g("lo"), hi: !!g("hi"), left: !!g("left"), right: !!g("right"), brake: !!g("brake"), regen: !!g("regen"), cruise: !!g("cruise") },
      cell: g("bars"), mcu: g("mcu"), cabin: g("cabin"), outside: g("outside"), v12: g("v12"),
      batt: g("batt"), range: g("range"), odo: g("odo"), km: g("km"),
      kwh: kwhStart != null && g("kwhLeft") != null ? Math.max(0, kwhStart - g("kwhLeft")) : null,
      // The fuel gauge: energy left and the full pack it implies (Tessie gives both kWh left and %).
      kwhLeft: g("kwhLeft"), kwhFull: g("kwhLeft") != null && g("batt") > 5 ? g("kwhLeft") / (g("batt") / 100) : null,
      battTemp: g("modMax"), cells: Array.isArray(g("cells")) ? g("cells") : [], modMin: g("modMin"), modMax: g("modMax"),
      // Cell voltages (OBD): the spread is only meaningful at rest, not charging or driving.
      cellVMin: g("cellVMin"), cellVMax: g("cellVMax"), cellsV: Array.isArray(g("cellsV")) ? g("cellsV") : [], vEnUso: !!g("charging") || Math.abs(g("power") || 0) > 1 || (g("speed") ?? g("speedShown") ?? 0) > 1,
      // Charging: the window alternates, 6 s the charge and 4 s the date and time (the driver liked it).
      info: g("charging") && Math.floor(Date.now() / 1000) % 10 < 6 ? `CARGA ${Math.round(g("chargeKw") || 0)}KW BAT ${Math.round(g("batt") || 0)}` : null,
      status: { locked: !!g("locked"), sentry: !!g("sentry"), charging: !!g("charging"), door: !!g("door"),
                low12v: !!g("low12v"), tpms: g("tpmsMin") != null && g("tpmsMin") < 2.6 },
      time: carClock || fmt(new Date()),
      ctx: g("charging") ? "CARGANDO" : g("precond") ? "PREPARANDO" : null,
      // Panel 4: Guardian's findings drawn on the car, and the thermal view's figures that some source gives.
      guardian: Array.isArray(r.guardian) ? r.guardian : [],
      termico: { pack_t: g("modMax") != null ? `${Math.round(g("modMax"))}°C` : null,
                 motor_t: g("motorTemp") != null ? `${Math.round(g("motorTemp"))}°C` : null,
                 hvac: g("cabin") != null ? `${Math.round(g("cabin"))}°C` : null,
                 dcdc: g("v12") != null ? `${Number(g("v12")).toFixed(1)} V` : null,
                 calentador_bat: g("precond") ? "ON" : null,
                 radiador: null, bomba_motor: null, chiller: null, bomba_bat: null, compresor: null },
    };
    // The voicebox turbine follows the motor: script.js reads this while FUEL is on.
    window.prexMotor = { rpm: g("rpm"), t: Date.now() };
    if (has("km")) d.counter = 1;   // TRIP once the CAN measures the trip
    const st = status(g, fast);
    if (st) Object.assign(d, { msg: st[0], important: st[1], level: st[2] });
    else {   // only Tessie: say how old its data is, as before
      const at = C.batt ? new Date((r.now - C.batt.age) * 1000) : null, when = at ? ` DE LAS ${two(at.getHours())}:${two(at.getMinutes())}` : "";
      Object.assign(d, { msg: (g("online") === false ? "COCHE DORMIDO - " : "") + "DATOS DE TESSIE" + when, important: false, level: "info" });
    }
    window.kpUpdate(d);
  }
  poll();
  timer = setInterval(poll, 30000);

  let lastSong;
  setInterval(() => {
    let song = null;
    try { const now = window.PrexMusic?.nowPlaying?.(); song = now && now.playing ? now.title : null; } catch (_) {}
    if (song !== lastSong) { lastSong = song; window.kpUpdate({ song }); }
  }, 2000);
})();
