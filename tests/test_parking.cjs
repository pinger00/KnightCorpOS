const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

function setup() {
    const source = fs.readFileSync(new URL('../app/static/script.js', 'file://' + __filename), 'utf8');
    const script = source.slice(source.indexOf('    const PARK_NEAR'), source.indexOf('    let turbineRate'));
    const calls = [];
    const sandbox = { window: {}, Date, fetch: () => new Promise(() => {}), calls };
    vm.runInNewContext(script + '\nparkSay = (moment) => calls.push(moment);', sandbox);
    const feed = values => sandbox.window.prexParkingTest({speed: 2, gear: 'D', ...values});
    const front = (right) => feed({parkFrontOn: true, parkFL: null, parkFR: right});
    front(45);
    front(15);
    assert.deepEqual(calls, ['cerca']);
    return { calls, feed, front };
}

test('disabled sensor or absent distances cannot report that the car moved away', () => {
    for (const gap of [
        {},
        {parkFrontOn: true, parkFL: null},
        {parkFrontOn: false, parkFL: null, parkFR: null},
        {parkRearOn: true, parkRL: null, parkRR: null},
    ]) {
        const { calls, feed, front } = setup();
        feed(gap);
        front(45);
        assert.deepEqual(calls, ['cerca']);
    }
});

test('two explicit clear readings from the active sensors can report moving away', () => {
    const { calls, front } = setup();
    front(null);
    assert.deepEqual(calls, ['cerca', 'susto']);
});

test('in reverse the warning comes earlier the faster the car moves; forwards it stays at 30 cm', () => {
    const run = (gear, speed, gaps) => {
        const { feed, calls } = setup();
        calls.length = 0;
        const rear = (cm) => feed({gear, speed, parkRearOn: true, parkRL: cm, parkRR: null});
        const realNow = Date.now;
        try {
            let now = realNow();
            Date.now = () => now;
            return gaps.map((cm) => { rear(cm); now += 250; return calls.length; });
        } finally { Date.now = realNow; }
    };
    const clear = Array(20).fill(90);
    const at = (gear, speed) => run(gear, speed, [...clear, 60, 52, 44, 36, 28]).slice(-5);
    assert.deepEqual(at('R', 1), [0, 0, 1, 1, 1]);      // 48 cm
    assert.deepEqual(at('R', 5), [0, 0, 1, 1, 1]);      // never over 50
    assert.deepEqual(at('R', 0.4), [0, 0, 0, 0, 1]);    // 30 cm when almost stopped
    assert.deepEqual(at('D', 1), [0, 0, 0, 0, 1]);      // forwards, as before
});
