#!/usr/bin/env python3
"""Sends the car's values to PREX for the dashboard panels (POST /api/salpicadero/fuente/<can|smt>).

Reads lines "t,bus,id,data" (grabar.py's CSV: seconds, bus, hex id, hex payload) from a file or from standard input,
decodes them HERE with the same decoder PREX uses (prex_salpicadero_fuentes.py) and posts only the values.

Made for bad mobile coverage:
- Values, not frames: trip 4 needs 0.7 KB/s instead of the 15.8 KB/s (58 MB/h) of raw frames.
- Four times a second only what changed, and every second everything (so no value expires in PREX while it is
  still true, e.g. standing still).
- One request at a time with a short limit; if the network stalls, newer values replace the waiting ones. Nothing
  old is ever queued and sent late.

  live, while grabar.py records:  tail -n0 -f viaje.csv | PREX_TOKEN=... enviar_salpicadero.py --fuente can
  replay of a recording:          enviar_salpicadero.py --fuente can --grabacion viaje-04.csv --velocidad 1
  OBDLink / Scan My Tesla:        same with --fuente smt and the powertrain frames (--bus selects which bus to keep)
  Scan My Tesla's own log export: enviar_salpicadero.py --fuente smt --smt-csv All_2026-08-16_20-18-12.csv

PREX_URL (where PREX answers, required) and PREX_TOKEN (a paired device token, as the app uses).
On the laptop it needs prex_salpicadero_fuentes.py next to it (or PREX's server folder); standard library only.
Nothing is sent to the car: this only reads lines and posts them to PREX.
"""
import argparse, json, os, sys, threading, time, urllib.request

_aqui = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [_aqui, os.path.join(_aqui, "..")]   # never app/ itself: its module names could shadow others
try:
    from prex_salpicadero_fuentes import Chasis, SmtCsv, Traccion
except ImportError:
    from app.prex_salpicadero_fuentes import Chasis, SmtCsv, Traccion

DECOD = {"can": Chasis, "smt": Traccion}
CAMBIOS_S = 0.25     # what changed, four times a second
COMPLETO_S = 1.0     # everything, every second (PREX drops CAN values older than 3 s)
LIMITE_S = 2.0       # a request that takes longer is abandoned; the next one carries newer values


def _post(url, token, body, limite=LIMITE_S):
    req = urllib.request.Request(url, data=json.dumps(body, separators=(",", ":")).encode(), method="POST", headers={
        "Content-Type": "application/json", "Authorization": f"Bearer {token}", "User-Agent": "prex-salpicadero"})
    with urllib.request.urlopen(req, timeout=limite) as r:
        return json.load(r)


class Enviador:
    """Keeps the latest value of every field and posts them from its own thread, never more than one at a time."""

    def __init__(self, url, token, post=_post, reloj=time.monotonic):
        self.url, self.token, self.post, self.reloj = url, token, post, reloj
        self.lock = threading.Lock()
        self.ultimo, self.cambiado, self.t = {}, {}, None
        self.tc = {}   # Each field's own measurement time (one t for all would make a stale rpm look new)
        self.completo_ok = None
        self.lotes = self.errores = self.bytes = 0
        self.fin = threading.Event()

    def poner(self, campos, t):
        with self.lock:
            for k, v in campos.items():
                if self.ultimo.get(k, object()) != v:
                    self.cambiado[k] = v
                self.ultimo[k] = v
                self.tc[k] = t
            self.t = t

    def una_vez(self):
        """One post if there is something to say. Returns the body sent (None if nothing)."""
        with self.lock:
            completo = self.completo_ok is None or self.reloj() - self.completo_ok >= COMPLETO_S
            campos = dict(self.ultimo) if completo else dict(self.cambiado)
            t = self.t
            tiempos = {k: self.tc[k] for k in campos if k in self.tc}
            self.cambiado = {}
        if not campos:
            return None
        body = {"ahora": time.time(), "t": t, "campos": campos, "tiempos": tiempos}
        try:
            self.post(self.url, self.token, body)
            self.lotes += 1
            self.bytes += len(json.dumps(body, separators=(",", ":")))
            if completo:
                self.completo_ok = self.reloj()
        except Exception as exc:   # no network: these values are dropped; the next full send carries the newest
            self.errores += 1
            self.completo_ok = None
            if self.errores % 20 == 1:
                print(f"\nerror enviando ({exc}); sigo", file=sys.stderr)
        return body

    def bucle(self):
        while not self.fin.is_set():
            t0 = self.reloj()
            self.una_vez()
            self.fin.wait(max(0.0, CAMBIOS_S - (self.reloj() - t0)))


def lineas(grabacion, velocidad, desde=0.0):
    """(t, line fields) in order; with a recording, paced like the real drive (velocidad x), from desde s in."""
    f = open(grabacion) if grabacion else sys.stdin
    inicio = t0 = w0 = None
    for line in f:
        if not line[:1].isdigit():
            continue
        p = line.strip().split(",")
        if len(p) != 4:
            continue
        try:
            t = float(p[0])
        except ValueError:
            continue
        if grabacion:
            if inicio is None:
                inicio = t
            if t - inicio < desde:
                continue
            if w0 is None:
                t0, w0 = t, time.monotonic()
            espera = (t - t0) / velocidad - (time.monotonic() - w0)
            if espera > 0:
                time.sleep(espera)
        yield t, p


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--fuente", choices=sorted(DECOD), required=True)
    ap.add_argument("--grabacion")
    ap.add_argument("--velocidad", type=float, default=1.0)
    ap.add_argument("--desde", type=float, default=0.0, help="with --grabacion: start this many seconds in")
    ap.add_argument("--bus", default="0", help="bus number to keep in the CSV (the panda's chassis bus is 0)")
    ap.add_argument("--smt-csv", help="Scan My Tesla log export: its decoded values are sent as they are")
    a = ap.parse_args()
    if not os.environ.get("PREX_URL"):
        sys.exit("Falta PREX_URL (dirección de PREX)")
    token = os.environ.get("PREX_TOKEN", "")
    if not token:
        sys.exit("Falta PREX_TOKEN (token de un dispositivo emparejado con PREX)")
    url = os.environ["PREX_URL"].rstrip("/") + f"/api/salpicadero/fuente/{a.fuente}"
    env = Enviador(url, token)
    hilo = threading.Thread(target=env.bucle, daemon=True)
    hilo.start()
    t0 = w0 = None   # recording time -> wall time (scaled by --velocidad), so PREX sees the values as happening now
    leidas, inicio = 0, time.monotonic()
    try:
        if a.smt_csv:
            import csv
            rd = csv.reader(open(a.smt_csv, encoding="utf-8-sig"))
            smt = SmtCsv(next(rd))
            for row in rd:
                t, f = smt.fila(row)
                if t is None:
                    continue
                if t0 is None:
                    t0, w0 = t, time.time()
                espera = (t - t0) / a.velocidad - (time.time() - w0)
                if espera > 0:
                    time.sleep(espera)
                if f:
                    env.poner(f, w0 + (t - t0) / a.velocidad)
        else:
            dec = DECOD[a.fuente]()
            for t, p in lineas(a.grabacion, a.velocidad, a.desde):
                if p[1] != a.bus:
                    continue
                try:
                    ident = int(p[2], 16)
                    data = bytes.fromhex(p[3])
                except ValueError:
                    continue
                if ident not in dec.ids or len(data) > 8:
                    continue
                if t0 is None:
                    t0, w0 = t, time.time()
                tw = w0 + (t - t0) / a.velocidad
                campos = dec.feed(tw, ident, data)
                if campos:
                    env.poner(campos, tw)
                leidas += 1
                if leidas % 5000 == 0:
                    s = max(1e-6, time.monotonic() - inicio)
                    print(f"\r{leidas} tramas leídas, {env.lotes} envíos, {env.errores} errores, "
                          f"{env.bytes / s / 1024:.1f} KB/s ", end="", flush=True)
        time.sleep(COMPLETO_S + 0.1)   # let the last values go out
    finally:
        env.fin.set()
        hilo.join(timeout=LIMITE_S + 1)
        print(f"\nfin: {env.lotes} envíos, {env.errores} errores, {env.bytes / 1024:.0f} KB")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print()
