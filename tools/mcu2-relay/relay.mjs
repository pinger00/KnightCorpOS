import http from 'node:http';
import { pathToFileURL } from 'node:url';

const HOP_HEADERS = new Set(['connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization',
  'te', 'trailer', 'transfer-encoding', 'upgrade']);
const WS_PATHS = new Set(['/ws/video', '/ws/control', '/ws/audio']);
const MAX_BODY = 4096;

function cleanHeaders(input, { upgrade = false } = {}) {
  const connectionHeaders = new Set(String(input.connection || '').toLowerCase().split(',').map(x => x.trim()));
  return Object.fromEntries(Object.entries(input).filter(([key]) =>
    (!HOP_HEADERS.has(key) && !connectionHeaders.has(key)) || (upgrade && (key === 'connection' || key === 'upgrade'))));
}

function requestHeaders(req, publicHost, upgrade = false) {
  const headers = cleanHeaders(req.headers, { upgrade });
  for (const key of Object.keys(headers)) {
    if (key.startsWith('x-forwarded-') || key.startsWith('cf-') ||
        ['forwarded', 'true-client-ip', 'authorization'].includes(key)) delete headers[key];
  }
  // Browsers share cookies across ports: never pass a private PREX cookie to Castla.
  const cookie = String(headers.cookie || '').split(';').map(s => s.trim()).filter(s => s.startsWith('castla_session='));
  if (cookie.length === 1) headers.cookie = cookie[0]; else delete headers.cookie;
  headers.host = publicHost;
  headers['x-forwarded-proto'] = 'https';
  if (upgrade) { headers.connection = 'Upgrade'; headers.upgrade = 'websocket'; }
  return headers;
}

function errorPage(status) {
  const message = status === 503
    ? 'Abre PREX en el teléfono, conecta Tailscale y configura la frase de acceso. Se necesita la versión con acceso remoto seguro.'
    : 'No se puede completar esta solicitud.';
  return `<!doctype html><html lang="es"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>PREX</title><style>body{background:#101018;color:#fff;font:22px system-ui;max-width:750px;margin:12vh auto;padding:24px}a{color:#89c8ff}</style><h1>PREX ${status === 503 ? 'no está disponible' : ''}</h1><p>${message}</p><p><a href="/?profile=tesla-mcu2">Volver a intentar</a></p></html>`;
}
function deny(res, status) {
  res.writeHead(status, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', Connection: 'close' });
  res.end(errorPage(status));
}
function denySocket(socket, status) {
  socket.end(`HTTP/1.1 ${status} ${http.STATUS_CODES[status]}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n`);
}
function readBody(req) {
  return new Promise((resolve, reject) => {
    if (Number(req.headers['content-length'] || 0) > MAX_BODY) return reject(new Error('body-too-large'));
    const chunks = []; let size = 0;
    req.on('data', chunk => {
      size += chunk.length;
      if (size > MAX_BODY) { req.pause(); reject(new Error('body-too-large')); }
      else chunks.push(chunk);
    });
    req.once('end', () => resolve(Buffer.concat(chunks)));
    req.once('error', reject);
    req.once('aborted', () => reject(new Error('aborted')));
  });
}

/** Fixed upstream, loopback-only HTTP/WS relay. The phone remains the auth authority. */
export function createRelay({ upstreamHost, upstreamPort = 9090, publicHost,
  upstreamTimeoutMs = 5000, healthIntervalMs = 5000 }) {
  if (!upstreamHost || !publicHost || /[\s/\\]/.test(publicHost)) throw new Error('Invalid relay configuration');
  const agent = new http.Agent({ keepAlive: true, maxSockets: 32 });
  const tunnels = new Set();
  let probe = null, monitor = null;
  const closeTunnels = () => { for (const pair of tunnels) { pair.client.destroy(); pair.upstream.destroy(); } tunnels.clear(); };

  function backendSafe() {
    if (probe) return probe;
    probe = new Promise(resolve => {
      const req = http.get({ host: upstreamHost, port: upstreamPort, path: '/api/auth/status', agent,
        headers: { Host: publicHost, 'X-Forwarded-Proto': 'https' } }, res => {
        let size = 0; const chunks = [];
        res.on('data', chunk => { size += chunk.length; if (size > MAX_BODY) req.destroy(); else chunks.push(chunk); });
        res.on('end', () => {
          try {
            const status = JSON.parse(Buffer.concat(chunks).toString());
            resolve(res.statusCode === 200 && status.required === true &&
              status.authenticated === false && Number(status.authVersion) >= 2);
          } catch { resolve(false); }
        });
        res.on('error', () => resolve(false));
      });
      req.setTimeout(upstreamTimeoutMs, () => req.destroy());
      req.once('error', () => resolve(false));
    }).then(safe => { if (!safe) closeTunnels(); return safe; }).finally(() => { probe = null; });
    return probe;
  }
  function validate(req) {
    if (String(req.headers.host || '').toLowerCase() !== publicHost.toLowerCase()) return 421;
    if (!req.url?.startsWith('/') || req.url.startsWith('//') || req.url.includes('\\')) return 400;
    return null;
  }
  const server = http.createServer(async (req, res) => {
    const invalid = validate(req);
    if (invalid) return deny(res, invalid);
    if (!['GET', 'HEAD', 'POST'].includes(req.method)) return deny(res, 405);
    let body;
    try { body = await readBody(req); } catch { return deny(res, 413); }
    if (!(await backendSafe())) return deny(res, 503);
    if (res.destroyed) return;
    const headers = requestHeaders(req, publicHost);
    if (body.length || req.method === 'POST') headers['content-length'] = String(body.length);
    const upstream = http.request({ host: upstreamHost, port: upstreamPort, path: req.url,
      method: req.method, headers, agent }, response => {
      const responseHeaders = cleanHeaders(response.headers);
      responseHeaders['referrer-policy'] = 'no-referrer';
      responseHeaders['x-content-type-options'] = 'nosniff';
      res.writeHead(response.statusCode, responseHeaders);
      response.on('error', () => res.destroy());
      response.pipe(res);
    });
    upstream.setTimeout(upstreamTimeoutMs, () => upstream.destroy());
    upstream.on('error', () => { if (!res.headersSent) deny(res, 503); else res.destroy(); });
    res.on('close', () => upstream.destroy());
    upstream.end(body);
  });
  server.headersTimeout = 10000;
  server.requestTimeout = 15000;
  server.maxConnections = 64;
  server.on('upgrade', async (req, socket, head) => {
    // No socket error may escape while the asynchronous auth-health probe runs.
    socket.on('error', () => socket.destroy());
    const invalid = validate(req);
    if (invalid) return denySocket(socket, invalid);
    if (req.method !== 'GET' || req.headers.upgrade?.toLowerCase() !== 'websocket' ||
        !WS_PATHS.has(req.url.split('?')[0])) return denySocket(socket, 404);
    if (!(await backendSafe())) return denySocket(socket, 503);
    if (socket.destroyed) return;
    const upstream = http.request({ host: upstreamHost, port: upstreamPort, path: req.url,
      headers: requestHeaders(req, publicHost, true), agent: false });
    upstream.setTimeout(upstreamTimeoutMs, () => upstream.destroy());
    upstream.on('error', () => { if (!socket.destroyed) denySocket(socket, 503); });
    upstream.on('response', response => {
      const headers = cleanHeaders(response.headers);
      headers.connection = 'close';
      socket.write(`HTTP/1.1 ${response.statusCode} ${response.statusMessage}\r\n` +
        Object.entries(headers).map(([k, v]) => `${k}: ${v}\r\n`).join('') + '\r\n');
      response.on('error', () => socket.destroy());
      response.pipe(socket);
    });
    upstream.on('upgrade', (response, upstreamSocket, upstreamHead) => {
      if (socket.destroyed) { upstreamSocket.destroy(); return; }
      const headers = cleanHeaders(response.headers, { upgrade: true });
      socket.write('HTTP/1.1 101 Switching Protocols\r\n' +
        Object.entries(headers).map(([k, v]) => `${k}: ${v}\r\n`).join('') + '\r\n');
      upstreamSocket.setTimeout(0);
      const pair = { client: socket, upstream: upstreamSocket };
      tunnels.add(pair);
      const end = () => { tunnels.delete(pair); socket.destroy(); upstreamSocket.destroy(); };
      socket.once('close', end); upstreamSocket.once('close', end); upstreamSocket.on('error', end);
      if (head.length) upstreamSocket.write(head);
      if (upstreamHead.length) socket.write(upstreamHead);
      socket.pipe(upstreamSocket); upstreamSocket.pipe(socket);
    });
    socket.once('close', () => upstream.destroy());
    upstream.end();
  });
  server.once('listening', () => { monitor = setInterval(() => { if (tunnels.size) void backendSafe(); }, healthIntervalMs); monitor.unref(); });
  return { server, backendSafe, close: async () => {
    clearInterval(monitor); closeTunnels(); agent.destroy();
    server.closeAllConnections();
    await new Promise(resolve => server.close(resolve));
  } };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const upstreamHost = process.env.CASTLA_PHONE_IP || '';
  const octets = upstreamHost.split('.').map(Number);
  if (octets.length !== 4 || octets.some(n => !Number.isInteger(n) || n < 0 || n > 255) ||
      octets[0] !== 100 || octets[1] < 64 || octets[1] > 127) throw new Error('CASTLA_PHONE_IP must be a Tailscale IPv4 address');
  const publicHost = process.env.CASTLA_PUBLIC_HOST || '';
  if (!/^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?\.ts\.net:10000$/i.test(publicHost)) {
    throw new Error('CASTLA_PUBLIC_HOST must be the configured PC Tailscale hostname with :10000');
  }
  const relay = createRelay({ upstreamHost, publicHost });
  const port = Number(process.env.CASTLA_RELAY_PORT || 19090);
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('Invalid relay port');
  relay.server.listen(port, '127.0.0.1', () => console.log(`PREX relay listening on 127.0.0.1:${port}; required authVersion >= 2`));
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, async () => { await relay.close(); process.exit(0); });
}
