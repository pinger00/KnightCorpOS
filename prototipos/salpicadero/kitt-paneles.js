// KITT dash side panels (prototype) with Tesla values. kpUpdate() is what the real data will
// call; until there is a direct connection to the car the demo below moves them.
(function () {
    const $ = id => document.getElementById(id);
    const cells = (id, n) => Array.from({ length: n }, () => { const c = document.createElement("i"); $(id).appendChild(c); return c; });
    const sbar = cells("kp-sbar", 14), sig = cells("kp-sig", 14), tun = cells("kp-tun", 14);
    ["KM", "TRIP", "RANGE"].forEach((n, i) => {
        const w = document.createElement("div");
        w.style.cssText = "display:flex;flex-direction:column;align-items:center;gap:2px";
        w.innerHTML = `<span class="kp-lab kp-dim" style="font-size:10px">${n}</span><div style="width:38px;height:9px;border-radius:1px;background:${i === 0 ? "#f5b98a" : "#4a4a46"}"></div>`;
        $("kp-sel").appendChild(w);
    });
    // Car lights instead of radio bands: dipped, main beam, indicators, brake, regeneration, cruise.
    const lights = ["LO", "HI", "◄", "►", "BRAKE", "REGEN", "CRUISE"].map((n, i) => {
        const w = document.createElement("div");
        w.style.cssText = "flex:1;display:flex;flex-direction:column;align-items:center;gap:2px";
        w.innerHTML = `<div style="width:100%;height:8px;border-radius:1px;background:#4a4a46"></div>` +
            `<div style="width:100%;height:8px;border-radius:1px;background:#4a4a46"></div>` +
            `<span class="kp-lab kp-dim" style="font-size:8px">${n}</span>`;
        $("kp-band").appendChild(w);
        return [...w.children].slice(0, 2);
    });
    // RPM arc: 34 segments on a wide circle, like the photo (0 bottom left, 6000 top right).
    const NS = "http://www.w3.org/2000/svg", arc = [], N = 34, cx = 150, cy = 230, R = 200;
    for (let i = 0; i < N; i++) {
        const a0 = Math.PI * (1.245 + .30 * i / N), a1 = Math.PI * (1.245 + .30 * (i + .8) / N);
        const p = (a, r) => [cx + r * Math.cos(a), cy + r * Math.sin(a)];
        const [x1, y1] = p(a0, R), [x2, y2] = p(a1, R), [x3, y3] = p(a1, R - 9), [x4, y4] = p(a0, R - 9);
        const s = document.createElementNS(NS, "path");
        s.setAttribute("d", `M${x1} ${y1}L${x2} ${y2}L${x3} ${y3}L${x4} ${y4}Z`);
        $("kp-arc").appendChild(s); arc.push(s);
    }
    [["0", 4, 68], ["4000", 52, 40], ["8000", 92, 26], ["16000", 198, 20]].forEach(([tx, x, y]) => {
        const e = document.createElementNS(NS, "text");
        Object.entries({ x, y, "font-size": 8, fill: "#9a9a94", "font-family": "Arial", "text-anchor": tx === "16000" ? "end" : "start" })
            .forEach(([k, v]) => e.setAttribute(k, v));
        e.textContent = tx; $("kp-arc").appendChild(e);
    });
    // Each bar: label, colour, value range. Cabin and outside air, MCU (Tegra) temperature, motor torque and
    // battery come from the chassis bus or Tessie; battery temperature only if the BMS shows up on the bus.
    const rows = [["CABIN °C", "#f07a80", 0, 40], ["OUTSIDE °C", "#e3ef7a", -10, 40], ["MCU °C", "#e3ef7a", 30, 90],
                  ["TORQUE Nm", "#f07a80", 0, 400], ["BATT %", "#f07a80", 0, 100], ["BATT °C", "#f07a80", 0, 50]].map(([name, color, lo, hi], k) => {
        const w = document.createElement("div");
        w.innerHTML = `<div class="kp-row"><div class="kp-tab"></div><div class="kp-lab">${name}</div></div><div class="kp-cells">${"<i></i>".repeat(7)}</div>`;
        $("kp-rows").appendChild(w);
        return { color, lo, hi, cells: [...w.querySelectorAll("i")] };
    });
    const pad = (v, n) => String(Math.max(0, Math.round(v))).padStart(n, "0");
    const fill = (cs, n, on, off) => cs.forEach((c, i) => { c.style.background = i < n ? on : off; });

    const bar = (r, v) => fill(r.cells, v == null ? 0 : Math.max(1, Math.round((v - r.lo) / (r.hi - r.lo) * 7)), r.color, "#2a2a28");
    // d: speed km/h, rpm (motor), km (selected counter), cell (0-5 bars), batt (%), lights {lo, hi, left, right,
    // brake, regen, cruise}, cabin/outside/mcu °C, torque Nm (negative = regeneration), battTemp °C or null.
    window.kpUpdate = function (d) {
        if (d.speed != null) { $("kp-spd").textContent = pad(d.speed, 3); fill(sbar, Math.round(d.speed / 300 * 14), "#e8e2c8", "#3a3a36"); }
        if (d.rpm != null) { $("kp-rpm").textContent = pad(d.rpm / 100, 3); const n = Math.round(d.rpm / 16000 * N); arc.forEach((s, i) => s.setAttribute("fill", i < n ? "#d9d9cf" : "#262624")); }
        if (d.km != null) $("kp-km").textContent = d.km.toFixed(1).padStart(5, "0");
        if (d.cell != null) fill(sig, Math.round(d.cell / 5 * 14), "#ff4a5a", "#3a1c1e");
        if (d.batt != null) { fill(tun, Math.round(d.batt / 100 * 14), "#ff4a5a", "#3a1c1e"); bar(rows[4], d.batt); }
        if (d.lights) ["lo", "hi", "left", "right", "brake", "regen", "cruise"].forEach((k, i) => {
            const [top, bottom] = lights[i];
            top.style.background = d.lights[k] && i < 2 ? "#ff6a6a" : "#4a4a46";
            bottom.style.background = d.lights[k] && i >= 2 ? "#e3ef7a" : "#4a4a46";
        });
        if (d.cabin !== undefined) bar(rows[0], d.cabin);
        if (d.outside !== undefined) bar(rows[1], d.outside);
        if (d.mcu !== undefined) bar(rows[2], d.mcu);
        if (d.torque != null) { rows[3].color = d.torque < 0 ? "#5dd35d" : "#f07a80"; bar(rows[3], Math.abs(d.torque)); }
        if (d.battTemp !== undefined) bar(rows[5], d.battTemp);
    };
    window.kpUpdate({ speed: 0, rpm: 0, km: 0, cell: 0, batt: null, cabin: null, outside: null, mcu: null, torque: 0, battTemp: null });
})();
