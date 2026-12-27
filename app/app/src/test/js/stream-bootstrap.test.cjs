const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../../main/assets/web/js/main.js'), 'utf8');
const functionSource = (name, indent = '    ') => {
  const match = source.match(new RegExp(`^${indent}(?:async )?function ${name}\\([^]*?^${indent}\\}`, 'm'));
  assert.ok(match, `${name} exists`);
  return match[0];
};

class FakeSocket extends EventTarget {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSING = 2;
  static CLOSED = 3;
  constructor(state = FakeSocket.CONNECTING) {
    super();
    this.readyState = state;
    this.sent = [];
  }
  send(data) { this.sent.push(JSON.parse(data)); }
  open() { this.readyState = FakeSocket.OPEN; this.dispatchEvent(new Event('open')); }
  message(data) {
    const event = new Event('message');
    event.data = JSON.stringify(data);
    this.dispatchEvent(event);
  }
  close() { this.readyState = FakeSocket.CLOSED; this.dispatchEvent(new Event('close')); }
}

function handshake() {
  const timers = new Map();
  let timerId = 0;
  const sandbox = {
    WebSocket: FakeSocket,
    setTimeout(callback) { timers.set(++timerId, callback); return timerId; },
    clearTimeout(id) { timers.delete(id); }
  };
  vm.runInNewContext(functionSource('waitForCodecSelection', ''), sandbox);
  return { wait: sandbox.waitForCodecSelection, timers, expire: () => [...timers.values()].forEach(callback => callback()) };
}

for (const initiallyOpen of [false, true]) {
  test(`MJPEG waits for server acknowledgement (${initiallyOpen ? 'open' : 'connecting'} control)`, async () => {
    const gate = handshake();
    const socket = new FakeSocket(initiallyOpen ? FakeSocket.OPEN : FakeSocket.CONNECTING);
    let settled = false;
    const result = gate.wait(socket, 'mjpeg', 10000).then(value => { settled = true; return value; });
    if (!initiallyOpen) {
      assert.equal(socket.sent.length, 0);
      socket.open();
    }
    assert.deepEqual(socket.sent, [{ type: 'codec', mode: 'mjpeg' }]);
    await Promise.resolve();
    assert.equal(settled, false, 'WebSocket open alone must not permit video');
    socket.message({ type: 'codecAccepted', mode: 'h264' });
    await Promise.resolve();
    assert.equal(settled, false, 'wrong codec cannot permit video');
    socket.message({ type: 'codecAccepted', mode: 'mjpeg' });
    assert.equal(await result, true);
    assert.equal(gate.timers.size, 0);
  });
}

test('timeout cannot permit video or send on a late control open', async () => {
  const gate = handshake();
  const socket = new FakeSocket();
  const result = gate.wait(socket, 'mjpeg', 10000);
  gate.expire();
  assert.equal(await result, false);
  socket.open();
  socket.message({ type: 'codecAccepted', mode: 'mjpeg' });
  assert.equal(socket.sent.length, 0);
  assert.equal(gate.timers.size, 0);
});

test('control close and send failure reject the codec handshake', async () => {
  for (const sendFails of [false, true]) {
    const gate = handshake();
    const socket = new FakeSocket();
    if (sendFails) socket.send = () => { throw new Error('network unavailable'); };
    const result = gate.wait(socket, 'mjpeg', 10000);
    socket.open();
    if (!sendFails) socket.close();
    assert.equal(await result, false);
    assert.equal(gate.timers.size, 0);
  }
});

for (const secondary of [false, true]) {
  test(`${secondary ? 'secondary' : 'primary'} video is gated and concurrent attempts create only one socket`, async () => {
    const created = [];
    let resolveControl;
    const readiness = new Promise(resolve => { resolveControl = resolve; });
    class VideoSocket extends FakeSocket {
      constructor(url) { super(); this.url = url; created.push(this); }
    }
    const sandbox = {
      WebSocket: VideoSocket, videoSocket: null, secondaryVideoSocket: null,
      browserSplitState: { active: true }, secondaryDecoder: {},
      wsProtocol: 'wss', host: 'example.test', codecMode: 'mjpeg', isLauncherMode: true,
      prepareVideoControl: () => readiness,
      clearFrameWatchdog() {}, setStatus() {}, console,
    };
    const name = secondary ? 'connectSecondaryVideo' : 'connectVideo';
    vm.runInNewContext(functionSource(name), sandbox);
    const first = sandbox[name]();
    const concurrent = sandbox[name]();
    assert.equal(created.length, 0);
    resolveControl(true);
    await Promise.all([first, concurrent]);
    assert.equal(created.length, 1);
    assert.equal(created[0].url, `wss://example.test/ws/video${secondary ? '?channel=secondary' : ''}`);
  });

  test(`${secondary ? 'secondary' : 'primary'} video never opens after control timeout`, async () => {
    let created = 0;
    class VideoSocket extends FakeSocket { constructor() { super(); created++; } }
    const sandbox = {
      WebSocket: VideoSocket, videoSocket: null, secondaryVideoSocket: null,
      browserSplitState: { active: true }, secondaryDecoder: {},
      wsProtocol: 'wss', host: 'example.test', isLauncherMode: true,
      prepareVideoControl: async () => false, clearFrameWatchdog() {},
    };
    const name = secondary ? 'connectSecondaryVideo' : 'connectVideo';
    vm.runInNewContext(functionSource(name), sandbox);
    await sandbox[name]();
    assert.equal(created, 0);
  });
}

function preparationHarness() {
  const sockets = [];
  const acknowledgements = [];
  let retries = 0;
  const sandbox = {
    WebSocket: FakeSocket, codecMode: 'mjpeg', controlSocket: null,
    preparedControlSocket: null, controlPreparation: null,
    qualityReportInterval: null, isLauncherMode: true,
    clearInterval() {}, scheduleReconnect() { retries++; },
    connectControl() {
      if (sandbox.controlSocket && sandbox.controlSocket.readyState <= FakeSocket.OPEN) return;
      const socket = new FakeSocket();
      socket.onopen = socket.onmessage = socket.onclose = () => {};
      sandbox.controlSocket = socket;
      sockets.push(socket);
    },
    waitForCodecSelection() {
      return new Promise(resolve => acknowledgements.push(resolve));
    }
  };
  vm.runInNewContext(functionSource('prepareVideoControl'), sandbox);
  return { sandbox, sockets, acknowledgements, retries: () => retries };
}

test('failed preparation retires the socket and retries with a fresh handshake', async () => {
  const harness = preparationHarness();
  const { sandbox, sockets, acknowledgements } = harness;
  const first = sandbox.prepareVideoControl();
  const concurrent = sandbox.prepareVideoControl();
  assert.equal(acknowledgements.length, 1);
  acknowledgements[0](false);
  assert.deepEqual(await Promise.all([first, concurrent]), [false, false]);
  assert.equal(sockets[0].readyState, FakeSocket.CLOSED);
  assert.equal(sockets[0].onopen, null);
  assert.equal(sockets[0].onmessage, null);
  assert.equal(sockets[0].onclose, null);
  assert.equal(sandbox.controlSocket, null);
  assert.equal(harness.retries(), 1);

  const retry = sandbox.prepareVideoControl();
  sockets[1].open();
  acknowledgements[1](true);
  assert.equal(await retry, true);
  assert.equal(await sandbox.prepareVideoControl(), true);
  assert.equal(acknowledgements.length, 2, 'reuse a successful handshake on the same socket');
});

test('acknowledgement from a replaced control socket cannot release video', async () => {
  const { sandbox, sockets, acknowledgements } = preparationHarness();
  const first = sandbox.prepareVideoControl();
  sockets[0].close();
  const next = sandbox.prepareVideoControl();
  sockets[1].open();
  acknowledgements[0](true);
  assert.equal(await first, false);
  assert.equal(sandbox.preparedControlSocket, null);
  acknowledgements[1](true);
  assert.equal(await next, true);
  assert.equal(sandbox.preparedControlSocket, sockets[1]);
});

test('H264 connections keep their existing path without MJPEG negotiation', async () => {
  const { sandbox, sockets } = preparationHarness();
  sandbox.codecMode = 'h264';
  assert.equal(await sandbox.prepareVideoControl(), true);
  assert.equal(sockets.length, 0);
});

for (const accepted of [false, true]) {
  for (const audioStarted of [false, true]) {
    test(`reconnect gates both videos and respects audio gesture (accepted=${accepted}, audioStarted=${audioStarted})`, async () => {
      const calls = [];
      let retry;
      const sandbox = {
        WebSocket: FakeSocket, reconnectTimer: null, isReconnecting: false,
        videoSocket: null, secondaryVideoSocket: null,
        SPLIT_STRATEGY: 'dual_stream', browserSplitState: { active: true },
        audioPlayer: { audioCtx: audioStarted ? {} : null, socket: null, startFromUserGesture() { calls.push('audio'); } },
        wsProtocol: 'wss', host: 'example.test',
        setTimeout(callback) { retry = callback; return 1; }, clearTimeout() {},
        connectControl() { calls.push('control'); },
        async prepareVideoControl() { return accepted; },
        async connectVideo() { calls.push('primary'); },
        connectSecondaryVideo() { calls.push('secondary'); }
      };
      vm.runInNewContext(functionSource('scheduleReconnect'), sandbox);
      sandbox.scheduleReconnect();
      await retry();
      assert.deepEqual(calls, accepted
        ? ['control', 'primary', 'secondary', ...(audioStarted ? ['audio'] : [])]
        : ['control']);
    });
  }
}

test('split decoder follows MJPEG even when the browser exposes WebCodecs', async () => {
  let fallbackInitializations = 0;
  class SupportedH264 {
    static isSupported() { return true; }
    constructor() { throw new Error('MJPEG must not use H264'); }
  }
  class Fallback {
    async init() { fallbackInitializations++; }
  }
  const sandbox = {
    codecMode: 'mjpeg', H264Decoder: SupportedH264, FallbackDecoder: Fallback,
    secondaryCanvas: {}, secondaryDecoder: null, secondaryFramePacer: null,
    createImageBitmap() {}, getEffectiveSecondaryFitMode: () => 'contain', console
  };
  vm.runInNewContext(functionSource('initSecondaryDecoder'), sandbox);
  await sandbox.initSecondaryDecoder();
  assert.equal(fallbackInitializations, 1);
});
