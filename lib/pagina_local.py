"""Una página en este ordenador y solo para quien la abre: 127.0.0.1, clave aleatoria en la dirección y una sola a la vez."""
import contextlib, json, os, secrets, sys, threading, time, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import textos
from navegador import abrir_navegador


class Fallo(Exception):
    """Un aviso para quien usa la página, con sus palabras."""


def servir(html, parte, leer, hacer, ficha, imagenes=None, ver_navegador=True, abrir=None, horas=12, generico='Error'):
    """leer/hacer: {ruta: función(datos)} para GET y POST. ficha: dónde se apunta la dirección mientras está abierta."""
    clave = secrets.token_urlsafe(24); imagenes = imagenes or {}

    class Pagina(BaseHTTPRequestHandler):
        def log_message(self, *a): pass

        def _manda(self, b, tipo, code=200, **mas):
            self.send_response(code)
            for c, v in {'Content-Type': tipo, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', 'Content-Length': str(len(b)), **mas}.items(): self.send_header(c, v)
            self.end_headers(); self.wfile.write(b)

        def _json(self, o, code=200): self._manda(json.dumps(o, ensure_ascii=False).encode(), 'application/json; charset=utf-8', code)

        def _pasa(self):
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            return secrets.compare_digest(q.get('t', [''])[0].encode(), clave.encode()) and self.headers.get('Host', '').split(':')[0] in ('127.0.0.1', 'localhost')

        def _hacer(self, f, datos):
            self.server.visto = time.time()
            try: self._json(f(datos))
            except Fallo as e: self._json({'error': str(e)[:1500]}, 400)
            except Exception as e:
                print(f'{parte}: {type(e).__name__}', file=sys.stderr, flush=True); self._json({'error': generico}, 500)

        def do_GET(self):
            if not self._pasa(): return self._json({'error': 'no autorizado'}, 403)
            u = urllib.parse.urlparse(self.path)
            if u.path == '/':
                return self._manda(textos.pagina(html, parte), 'text/html; charset=utf-8', **{'Content-Security-Policy': "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; frame-ancestors 'none'"})
            if u.path in imagenes:
                with open(imagenes[u.path], 'rb') as f: return self._manda(f.read(), 'image/jpeg')
            if u.path in leer: return self._hacer(leer[u.path], {c: v[0] for c, v in urllib.parse.parse_qs(u.query).items()})
            self._json({'error': 'no existe'}, 404)

        def do_POST(self):
            if not self._pasa() or self.headers.get('Content-Type', '').split(';')[0] != 'application/json': return self._json({'error': 'no autorizado'}, 403)
            try: p = json.loads(self.rfile.read(min(int(self.headers.get('Content-Length') or 0), 65536)) or b'{}')
            except ValueError: p = None
            f = hacer.get(urllib.parse.urlparse(self.path).path)
            if not isinstance(p, dict) or not f: return self._json({'error': 'no existe'}, 404)
            self._hacer(f, p)

    try:      # abrirla dos veces no deja dos
        url = open(ficha, encoding='utf-8').read().strip()
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url, timeout=3) as r: abierta = r.status == 200
    except (OSError, ValueError): abierta = False
    if not abierta:
        srv = ThreadingHTTPServer(('127.0.0.1', 0), Pagina); srv.daemon_threads = True; srv.visto = time.time()
        url = f'http://127.0.0.1:{srv.server_address[1]}/?t={clave}'
        os.makedirs(os.path.dirname(ficha), mode=0o700, exist_ok=True)
        with os.fdopen(os.open(ficha, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600), 'w') as f: f.write(url)
    print(url, flush=True)
    if ver_navegador: (abrir or abrir_navegador)(url)
    if abierta: return 0

    def cierra():
        while time.time() - srv.visto < horas * 3600: time.sleep(60)
        srv.shutdown()
    threading.Thread(target=cierra, daemon=True).start()
    try: srv.serve_forever()
    except KeyboardInterrupt: pass
    finally:
        with contextlib.suppress(OSError):
            if open(ficha, encoding='utf-8').read() == url: os.unlink(ficha)
    return 0
