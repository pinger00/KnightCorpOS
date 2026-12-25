#!/usr/bin/env python3
"""One test session of Tessie's real-time stream (the feed behind its Profiler) for Guardian.

The driver agreed to spend ~10 minutes of his monthly profiling hours to learn which values a 2013 Model S (MCU2)
actually streams: above all whether there are cell (brick) voltages or only module temperatures.

Waits, without ever waking the car (Tessie's cached state only), until the car is awake; then listens to
wss://streaming.tessie.com/<VIN> for at most --minutos and writes every message to a JSONL file at home
(server-data/tessie-perfilador/), plus a summary of the fields seen. Read only: nothing is sent to the car.
Needs the car setting «Safety > Allow Third-Party App Data Streaming». Runs with any Python that has `websockets`
(PREX's .venv-tts has it). TESSIE_API_KEY and VIN come from PREX's .env and are never printed.
"""
import argparse, asyncio, json, pathlib, sys, time, urllib.parse, urllib.request

AQUI = pathlib.Path(__file__).resolve().parent
SERVER = AQUI.parent
SALIDA = SERVER.parent / "server-data" / "tessie-perfilador"


def env():
    vals = {}
    for line in (SERVER / ".env").read_text().splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            vals[k.strip()] = v.strip().strip('"').strip("'")
    return vals["TESSIE_API_KEY"], vals["VIN"]


def estado(key, vin):
    """Car state from Tessie's cache (use_cache=true never wakes the car)."""
    req = urllib.request.Request(f"https://api.tessie.com/{vin}/state?use_cache=true",
                                 headers={"Authorization": f"Bearer {key}", "accept": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r).get("state")


async def escuchar(key, vin, segundos, fichero):
    import websockets
    url = f"wss://streaming.tessie.com/{vin}"
    campos, n, fin = {}, 0, time.monotonic() + segundos
    async with websockets.connect(url, additional_headers={"Authorization": f"Bearer {key}"},
                                  open_timeout=30, max_size=2 ** 22) as ws:
        with open(fichero, "a") as out:
            while time.monotonic() < fin:
                try:
                    msg = await asyncio.wait_for(ws.recv(), timeout=max(1.0, fin - time.monotonic()))
                except asyncio.TimeoutError:
                    break
                n += 1
                out.write(json.dumps({"t": time.time(), "m": json.loads(msg)}) + "\n")
                try:
                    for d in json.loads(msg).get("data", []) or []:
                        k = d.get("key")
                        if k:
                            c = campos.setdefault(k, {"n": 0, "ejemplo": None})
                            c["n"] += 1
                            c["ejemplo"] = d.get("value")
                except (ValueError, AttributeError):
                    pass
    return n, campos


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--minutos", type=float, default=10.0)
    ap.add_argument("--esperar-horas", type=float, default=72.0, help="give up if the car stays asleep this long")
    ap.add_argument("--cada", type=float, default=120.0, help="seconds between cached-state checks")
    a = ap.parse_args()
    key, vin = env()
    SALIDA.mkdir(parents=True, exist_ok=True)
    limite = time.time() + a.esperar_horas * 3600
    while True:
        try:
            s = estado(key, vin)
        except Exception as exc:
            s = None
            print(f"{time.strftime('%H:%M')} Tessie no responde ({exc.__class__.__name__}); sigo esperando", flush=True)
        if s == "online":
            break
        if time.time() > limite:
            sys.exit(f"El coche no se ha despertado en {a.esperar_horas:.0f} h; no se ha usado ningún minuto")
        time.sleep(a.cada)
    sello = time.strftime("%Y-%m-%d_%H-%M")
    fichero = SALIDA / f"sesion-{sello}.jsonl"
    print(f"{time.strftime('%H:%M')} coche despierto: escucho {a.minutos:.0f} min en {fichero}", flush=True)
    n, campos = asyncio.run(escuchar(key, vin, a.minutos * 60, fichero))
    resumen = SALIDA / f"sesion-{sello}-campos.json"
    resumen.write_text(json.dumps({"mensajes": n, "campos": dict(sorted(campos.items()))}, indent=1, ensure_ascii=False))
    print(f"{time.strftime('%H:%M')} fin: {n} mensajes, {len(campos)} campos distintos -> {resumen}", flush=True)


if __name__ == "__main__":
    main()
