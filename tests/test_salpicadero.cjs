// The dashboard panels must not touch the voicebox page unless they were turned on in that browser.
// Runs static/salpicadero/cargador.js in a bare sandbox and checks what it reaches for.
const test = require("node:test");
const assert = require("node:assert");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const SRC = fs.readFileSync(path.join(__dirname, "..", "app", "static", "salpicadero", "cargador.js"), "utf8");

function run(search, stored) {
    const store = new Map(stored == null ? [] : [["prex_paneles", stored]]);
    const calls = { fetch: 0, query: 0 };
    const sandbox = {
        URLSearchParams,
        location: { search },
        localStorage: {
            getItem: k => (store.has(k) ? store.get(k) : null),
            setItem: (k, v) => store.set(k, String(v)),
            removeItem: k => store.delete(k),
        },
        document: {
            currentScript: { src: "http://x/static/salpicadero/cargador.js?v=1" },
            querySelector: () => { calls.query++; return { parentNode: { insertBefore() {} } }; },
            documentElement: { classList: { add() { calls.layout = true; } } },
        },
        fetch: () => { calls.fetch++; return new Promise(() => {}); },
        console,
    };
    vm.runInNewContext(SRC, sandbox);
    return { calls, stored: store.get("prex_paneles") ?? null };
}

test("off by default: no request, no DOM lookup, nothing stored", () => {
    const r = run("", null);
    assert.deepStrictEqual(r.calls, { fetch: 0, query: 0 });
    assert.strictEqual(r.stored, null);
});

test("?paneles=1 turns them on for this browser and loads the panels", () => {
    const r = run("?paneles=1", null);
    assert.strictEqual(r.stored, "todos");
    assert.strictEqual(r.calls.fetch, 1);
});

test("?paneles=0 turns them off again without loading anything", () => {
    const r = run("?paneles=0", "todos");
    assert.strictEqual(r.stored, null);
    assert.deepStrictEqual(r.calls, { fetch: 0, query: 0 });
});

test("a list keeps only those panels", () => {
    assert.strictEqual(run("?paneles=vel,aut", null).stored, "vel,aut");
});

test("the template loads the loader after the voicebox scripts", () => {
    const html = fs.readFileSync(path.join(__dirname, "..", "app", "templates", "index.html"), "utf8");
    const loader = html.indexOf("static/salpicadero/cargador.js");
    assert.ok(loader > html.indexOf("static/startup.js"), "after startup.js");
    assert.ok(loader > html.indexOf("static/voicebox-prex.js"), "after voicebox-prex.js");
});

const PANELS = fs.readFileSync(path.join(__dirname, "..", "app", "static", "salpicadero", "salpicadero.js"), "utf8");

test("local driving data reaches the next frame without waiting for the full dashboard", () => {
    const partial = PANELS.slice(PANELS.indexOf("  let local = {},"), PANELS.indexOf("  function render() {"));
    const frames = [], full = [], updates = [];
    const ctx = {
        window: { kpUpdate: data => updates.push(JSON.stringify(data)) },
        requestAnimationFrame: callback => frames.push(callback),
        setTimeout: callback => full.push(callback),
    };
    vm.runInNewContext(partial, ctx);
    ctx.window.prexLocalPanels({ speed: 38, rpm: 1280, gear: "D", batt: 46 });
    ctx.window.prexLocalPanels({ speed: 39, rpm: 1370, gear: "D", batt: 46 });
    assert.strictEqual(frames.length, 1);
    assert.strictEqual(full.length, 1);
    assert.strictEqual(updates.length, 0);
    frames.shift()();
    assert.deepStrictEqual(updates.map(JSON.parse), [{ speed: 39, rpm: 1370, gear: "D" }]);
    ctx.window.prexLocalPanels({ speed: 39, rpm: 1370, gear: "D", batt: 47 });
    assert.strictEqual(frames.length, 0);
});
