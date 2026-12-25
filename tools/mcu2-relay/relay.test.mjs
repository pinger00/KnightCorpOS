import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import net from 'node:net';
import { once } from 'node:events';
import { createRelay } from './relay.mjs';

const publicHost = 'castla.test:10000';
async function fixture(t, overrides = {}) {
  const state = { required: true, authVersion: 2, requests: [], ...overrides };
  const backend = http.createServer((req, res) => {
    if (req.url === '/api/auth/status') {
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify({ required: state.required, authenticated: false, authVersion: state.authVersion }));
      return;
    }
    state.requests.push({ path: req.url, headers: req.headers });
    res.setHeader('Set-Cookie', 'castla_session=test-session; HttpOnly; SameSite=Strict; Secure; Path=/');
    res.end('castla-only');
  });
  const sockets = new Set();
  backend.on('connection', socket => { sockets.add(socket); socket.on('close', () => sockets.delete(socket)); });
  backend.on('upgrade', (req, socket) => {
    state.requests.push({ path: req.url, headers: req.headers });
    if (req.headers.cookie !== 'castla_session=allowed') {
      socket.end('HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n');
    } else {
      socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: fixture\r\n\r\n');
      socket.write(Buffer.from([0x82, 3, 1, 2, 3]));
    }
  });
  backend.listen(0, '127.0.0.1');
  await once(backend, 'listening');
  const relay = createRelay({ upstreamHost: '127.0.0.1', upstreamPort: backend.address().port,
    publicHost, healthIntervalMs: 30, upstreamTimeoutMs: 500 });
  relay.server.listen(0, '127.0.0.1');
  await once(relay.server, 'listening');
  t.after(async () => { await relay.close(); for (const s of sockets) s.destroy(); await new Promise(r => backend.close(r)); });
  return { state, relay, port: relay.server.address().port };
}
async function request(port, { path = '/', headers = {}, body, method = 'GET' } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request({ host: '127.0.0.1', port, path, method, headers: { Host: publicHost, ...headers } }, res => {
      const parts = []; res.on('data', d => parts.push(d));
      res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body: Buffer.concat(parts).toString() }));
    });
    req.on('error', reject); req.end(body);
  });
}
async function upgrade(port, cookie = '') {
  const socket = net.connect(port, '127.0.0.1');
  await once(socket, 'connect');
  const chunks = [];
  socket.on('data', d => chunks.push(d));
  socket.write(`GET /ws/video?channel=secondary HTTP/1.1\r\nHost: ${publicHost}\r\nOrigin: https://${publicHost}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nCookie: ${cookie}\r\n\r\n`);
  for (let n = 0; n < 100 && !Buffer.concat(chunks).includes('\r\n\r\n'); n++) await new Promise(r => setTimeout(r, 5));
  return { socket, chunks };
}

test('refuses an old app or disabled authentication before proxying data', async t => {
  const { state, port } = await fixture(t, { authVersion: 1 });
  assert.equal((await request(port)).status, 503);
  state.authVersion = 2; state.required = false;
  assert.equal((await request(port)).status, 503);
  assert.equal(state.requests.length, 0);
});
test('preserves public Host and Origin and removes untrusted proxy headers and PREX cookies', async t => {
  const { state, port } = await fixture(t);
  const result = await request(port, { path: '/?profile=tesla-mcu2', headers: {
    Origin: `https://${publicHost}`, 'CF-Connecting-IP': 'spoofed', 'X-Forwarded-For': 'spoofed',
    'X-Forwarded-Proto': 'http', Cookie: 'session=prex-private; castla_session=allowed; unrelated=x' } });
  assert.equal(result.status, 200); assert.equal(result.body, 'castla-only');
  const headers = state.requests[0].headers;
  assert.equal(headers.host, publicHost); assert.equal(headers.origin, `https://${publicHost}`);
  assert.equal(headers['x-forwarded-proto'], 'https');
  assert.equal(headers['cf-connecting-ip'], undefined); assert.equal(headers['x-forwarded-for'], undefined);
  assert.equal(headers.cookie, 'castla_session=allowed');
  assert.match(result.headers['set-cookie'][0], /Secure/);
});
test('rejects unknown public hosts and absolute proxy targets', async t => {
  const { state, port } = await fixture(t);
  assert.equal((await request(port, { headers: { Host: 'elsewhere.test' } })).status, 421);
  assert.equal((await request(port, { path: 'http://elsewhere.test/private' })).status, 400);
  assert.equal(state.requests.length, 0);
});
test('limits authentication body size, including chunked requests', async t => {
  const { state, port } = await fixture(t);
  const result = await request(port, { method: 'POST', path: '/api/auth/verify',
    headers: { 'Transfer-Encoding': 'chunked' }, body: 'x'.repeat(5000) });
  assert.equal(result.status, 413); assert.equal(state.requests.length, 0);
});
test('preserves backend WebSocket authentication rejection', async t => {
  const { port } = await fixture(t);
  const { socket, chunks } = await upgrade(port);
  t.after(() => socket.destroy());
  assert.match(Buffer.concat(chunks).toString(), /^HTTP\/1\.1 403/);
});
test('upgrades authenticated secondary video and passes binary bytes without modification', async t => {
  const { state, port } = await fixture(t);
  const { socket, chunks } = await upgrade(port, 'castla_session=allowed');
  t.after(() => socket.destroy());
  for (let n = 0; n < 100 && !Buffer.concat(chunks).includes(Buffer.from([0x82, 3, 1, 2, 3])); n++) await new Promise(r => setTimeout(r, 5));
  assert.match(Buffer.concat(chunks).toString(), /^HTTP\/1\.1 101/);
  assert.ok(Buffer.concat(chunks).includes(Buffer.from([0x82, 3, 1, 2, 3])));
  assert.equal(state.requests[0].path, '/ws/video?channel=secondary');
  const closed = once(socket, 'close'); state.required = false;
  await Promise.race([closed, new Promise((_, reject) => setTimeout(() => reject(new Error('Unauthenticated backend left tunnel open')), 1200))]);
});
