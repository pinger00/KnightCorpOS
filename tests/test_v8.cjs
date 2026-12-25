// The FUEL V8 (app/static/audio/v8-worklet.js): sane output and a believable gearbox.
const test = require("node:test");
const assert = require("node:assert");
const path = require("node:path");
const { V8Motor } = require(path.join(__dirname, "..", "app", "static", "audio", "v8-worklet.js"));

function drive(steps) {   // steps: [[seconds, kmh, kW], ...] held for each duration
    const m = new V8Motor(48000), b = new Float32Array(128);
    let peak = 0, finite = true;
    m.start();
    const seen = [];
    for (const [secs, kmh, kw] of steps) {
        m.set({ motorRpm: kmh * 74.6, power: kw });
        for (let i = 0; i < secs * 48000 / 128; i++) {
            m.render(b, 128);
            for (const v of b) { if (!Number.isFinite(v)) finite = false; peak = Math.max(peak, Math.abs(v)); }
        }
        seen.push({ gear: m.gear, rpm: Math.round(m.rpm) });
    }
    return { m, peak, finite, seen };
}

test("starts, idles near 880 rpm and stays inside [-1, 1]", () => {
    const r = drive([[4, 0, 0]]);
    assert.ok(r.finite);
    assert.ok(r.peak > 0.05 && r.peak < 1, `peak ${r.peak}`);
    assert.ok(Math.abs(r.seen[0].rpm - 880) < 80, `idle ${r.seen[0].rpm}`);
});

test("cruising at 110 km/h it is in top gear (5th), under 2500 rpm", () => {
    const r = drive([[2, 0, 0], [6, 110, 20]]);   // 6 s: one gear at a time from 1st
    assert.strictEqual(r.seen[1].gear, 5);   // 5-speed T-5
    assert.ok(r.seen[1].rpm < 2500, `rpm ${r.seen[1].rpm}`);
});

test("asking for power at 80 km/h in top gear kicks down", () => {
    // at 65 km/h light it now holds 3rd (4th would be ~1200 rpm, labouring), as a driver would.
    const r = drive([[2, 0, 0], [6, 80, 12], [2, 80, 120]]);
    assert.strictEqual(r.seen[1].gear, 5);
    assert.ok(r.seen[2].gear <= 4, `gear ${r.seen[2].gear}`);
    assert.ok(r.seen[2].rpm > r.seen[1].rpm + 500);
});

test("no hunting: a curvy road and a village do not shift up and back within seconds (25/11)", () => {
    const { V8Motor } = require(path.join(__dirname, "..", "app", "static", "audio", "v8-worklet.js"));
    const roads = {
        curvy: t => { const v = 42 + 12 * Math.sin(t / 4) + 4 * Math.sin(t * 1.3), p = Math.max(0, 22 + 14 * Math.sin(t * 2.1) + 8 * Math.sin(t * 0.7)); return [v, Math.max(0, p * 0.9 - 3), p]; },
        village: t => { const v = 28 + 10 * Math.sin(t / 3), p = v > 28 ? 18 + 10 * Math.sin(t * 1.9) : 6; return [v, p * 0.7, p]; },
    };
    for (const [name, road] of Object.entries(roads)) {
        const m = new V8Motor(48000), b = new Float32Array(128), shifts = [];
        m.start();
        let prev = null;
        for (let s = 0; s < 60 * 48000; s += 128) {
            const t = s / 48000;
            if (s % 2400 < 128) { const [v, kw, p] = road(t); m.set({ motorRpm: v * 74.6, power: kw, pedal: p, gear: "D" }); }
            m.render(b, 128);
            if (t > 3) { if (prev !== null && m.gear !== prev) shifts.push([t, prev, m.gear]); prev = m.gear; }
        }
        assert.ok(shifts.length <= 8, `${name}: ${shifts.length} shifts in a minute`);
        for (let i = 1; i < shifts.length; i++)
            assert.ok(!(shifts[i][2] === shifts[i - 1][1] && shifts[i][0] - shifts[i - 1][0] < 3), `${name}: undone at ${shifts[i][0].toFixed(1)} s`);
    }
});

test("stop winds down to silence", () => {
    const r = drive([[3, 0, 0]]);
    r.m.stop();
    const b = new Float32Array(128);
    for (let i = 0; i < 2 * 48000 / 128; i++) r.m.render(b, 128);
    assert.strictEqual(r.m.state, "off");
    assert.ok(b.every(v => v === 0));
});

test("script.js asks for the V8 where the server really serves it (a wrong path left FUEL silent)", () => {
    const fs = require("node:fs");
    const src = fs.readFileSync(path.join(__dirname, "..", "app", "static", "script.js"), "utf8");
    const urls = [...src.matchAll(/['"](\/static\/audio\/v8-worklet\.js)\?v=[^'"]*['"]/g)].map(m => m[1]);
    assert.strictEqual(urls.length, 2, "addModule and the fallback script");
    for (const u of urls) assert.ok(fs.existsSync(path.join(__dirname, "..", "app", u.slice(1))), u);
    assert.ok(!/['"]\.\.\/audio\/v8-worklet/.test(src), "never the /audio/ route: that is app/audio, not static");
});

test("in neutral it revs with the accelerator, bounces on the limiter and drops back to idle", () => {
    const m = new V8Motor(48000), b = new Float32Array(128);
    m.start();
    const run = (secs, pedal) => { m.set({ motorRpm: 0, power: 0, pedal, gear: "N" }); let max = 0, cuts = 0, was = false;
        for (let i = 0; i < secs * 375; i++) { m.render(b, 128); max = Math.max(max, m.rpm); if (m.cut && !was) cuts++; was = m.cut; }
        return { rpm: m.rpm, max, cuts }; };
    run(3, 0);
    const half = run(1.5, 40);
    assert.ok(half.rpm > 2200 && half.rpm < 4000, `40 %: ${Math.round(half.rpm)}`);
    const full = run(2, 100);
    assert.ok(full.cuts >= 2, `limiter bounces: ${full.cuts}`);
    assert.ok(full.max < 5300, `never far past the red line: ${Math.round(full.max)}`);
    const off = run(2, 0);
    assert.ok(off.rpm < 1100, `back to idle: ${Math.round(off.rpm)}`);
});

test("in drive the pedal alone (no power yet) does not rev a car standing still", () => {
    const m = new V8Motor(48000), b = new Float32Array(128);
    m.start(); m.set({ motorRpm: 0, power: 0, pedal: 0, gear: "D" });
    for (let i = 0; i < 3 * 375; i++) m.render(b, 128);
    m.set({ pedal: 100 });
    for (let i = 0; i < 1 * 375; i++) m.render(b, 128);
    assert.ok(m.rpm < 2600, `stall speed at most: ${Math.round(m.rpm)}`);
});
