const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const source = fs.readFileSync(new URL("../app/static/prex-mirror.js", "file://" + __filename), "utf8");

function sender(compact) {
    let observe;
    const ticks = [], messages = [];
    const led = {
        nodeType: 1, dataset: {}, style: {opacity: "0.5"}, isConnected: true,
        getClientRects: () => [1], classList: {contains: name => name === "on"},
        getAttribute: key => key === "style" ? "opacity: 0.5;" : "led on",
        querySelectorAll: () => [],
    };
    const gauge = {id: "kp-spd", dataset: {}, childElementCount: 0, textContent: "039", isConnected: true,
        nodeType: 1, querySelectorAll: () => [], cloneNode: () => ({querySelectorAll: () => [], innerHTML: "039"})};
    const root = {
        nodeType: 1, dataset: {}, querySelectorAll: () => [led, gauge],
        cloneNode: () => ({querySelectorAll: () => [], querySelector: () => null, outerHTML: "<html />"}),
    };
    const sandbox = {
        window: { PrexMirrorBridge: {send: raw => messages.push(JSON.parse(raw))}, addEventListener() {} },
        document: {currentScript: {src: 'https://prex.test/prex-mirror.js?compact=' + Number(compact)},
            documentElement: root, readyState: "complete", querySelectorAll: () => [led]},
        URL, btoa, getComputedStyle: () => ({visibility: "visible"}), setTimeout: fn => ticks.push(fn),
        MutationObserver: class { constructor(fn) { observe = fn; } observe() {} },
    };
    vm.runInNewContext(source, sandbox);
    return {
        update(extra = []) {
            observe([
                {type: "attributes", target: led, attributeName: "style", oldValue: "opacity: 0.4;"},
                {type: "attributes", target: led, attributeName: "class", oldValue: "led"},
                {type: "childList", target: gauge},
                ...extra,
            ]);
            ticks.shift()();
            return messages.at(-1);
        },
        led,
    };
}

test("motion is one encoded byte per LED and gauges carry only the display value", () => {
    const delta = sender(true).update();
    assert.deepEqual(delta.a, []);
    assert.deepEqual(delta.h, []);
    assert.equal(Buffer.from(delta.l, "base64")[0], 64 | 15);
    assert.deepEqual(delta.g, {"kp-spd": "039"});
});

test("other style changes remain DOM deltas and old viewers keep the legacy format", () => {
    const modern = sender(true);
    assert.equal(modern.update([{type: "attributes", target: modern.led, attributeName: "style",
        oldValue: "opacity: 0.4; color: red;"}]).a.length, 1);
    const legacy = sender(false).update();
    assert.equal(legacy.a.length, 1);
    assert.equal(legacy.h.length, 1);
    assert.equal(legacy.l, undefined);
    assert.equal(legacy.g, undefined);
});
