#!/usr/bin/env python3
"""Puente local del simulador V8 en vivo.

Sirve v8_simulador_vivo.html en http://127.0.0.1:8766/ y conecta la página con engine-sim en modo --prex-live:
  GET  /        la página
  GET  /v8-enginesim/v8-worklet.js   la caja de cambios virtual (V8Motor), solo para calcular rpm y carga
  GET  /audio   PCM s16le mono 44,1 kHz en directo (arranca engine-sim; al cerrar la conexión lo para)
  POST /ctl     una línea «rpm carga retención estado» que se pasa a engine-sim por stdin
Solo escucha en 127.0.0.1: no sale nada de este PC.
"""
import http.server
import os
from urllib.parse import urlsplit, parse_qs
import subprocess
import threading
from pathlib import Path

TOOLS = Path(__file__).resolve().parent
ARBOL = TOOLS.parents[1] / "engine-sim-headless" / "arbol"
RENDER = ARBOL / "build-claude" / "prex-render"
SCRIPT = "assets/prex-v8-neutral.mr"     # el motor de M1
PORT = 8766

engine = {"proc": None}
lock = threading.Lock()


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def _file(self, path, kind):
        data = path.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        url = urlsplit(self.path)
        if url.path in ("/", "/index.html"):
            return self._file(TOOLS / "v8_simulador_vivo.html", "text/html; charset=utf-8")
        if url.path == "/v8-enginesim/v8-worklet.js":
            return self._file(TOOLS / "v8-enginesim" / "v8-worklet.js", "text/javascript")
        if url.path != "/audio":
            self.send_error(404)
            return
        # ?carga=fuerte: conducción normal con más acelerador en el motor (carga percibida = carga^0,5,
        # alimentación 0,8). Sin parámetro, M1 tal cual.
        env = dict(os.environ)
        if parse_qs(url.query).get("carga") == ["fuerte"]:
            env.update(PREX_LOAD_EXP="0.5", PREX_FF_GAIN="0.8")
        with lock:
            if engine["proc"]:
                engine["proc"].kill()
            proc = subprocess.Popen([str(RENDER), "--prex-live", SCRIPT], cwd=ARBOL,
                                    stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env)
            engine["proc"] = proc
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            while True:
                chunk = proc.stdout.read1(4410)
                if not chunk:
                    break
                self.wfile.write(chunk)
                self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass
        finally:
            with lock:
                if engine["proc"] is proc:
                    engine["proc"] = None
            proc.kill()

    def do_POST(self):
        if self.path != "/ctl":
            self.send_error(404)
            return
        line = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode("ascii", "ignore").strip()
        parts = line.split()
        ok = len(parts) == 4 and parts[3] in ("off", "cranking", "running", "stopping")
        if ok:
            try:
                [float(p) for p in parts[:3]]
            except ValueError:
                ok = False
        with lock:
            proc = engine["proc"]
        if ok and proc and proc.poll() is None:
            try:
                proc.stdin.write((line + "\n").encode())
                proc.stdin.flush()
            except BrokenPipeError:
                pass
        self.send_response(204 if ok else 400)
        self.end_headers()


if __name__ == "__main__":
    print(f"Simulador V8 en vivo: http://127.0.0.1:{PORT}/", flush=True)
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
