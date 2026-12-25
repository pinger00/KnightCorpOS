#!/usr/bin/env python3
"""Revisar la trampa de PREX (app/prex_trampa.py).

  tools/trampa.py                 resumen: IPs bloqueadas y últimos intentos
  tools/trampa.py --desde HORAS   solo los intentos de las últimas HORAS (sale con código 3 si hay alguno)
  tools/trampa.py --desbloquear IP
Desbloquear en el fichero no llega al servidor en marcha hasta reiniciarlo (guarda las IPs en memoria).
"""
import argparse
import collections
import json
import sys
import time
from pathlib import Path

DIR = Path(__file__).resolve().parents[2] / "server-data" / "seguridad"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--desde", type=float, help="horas hacia atrás")
    ap.add_argument("--desbloquear")
    a = ap.parse_args()

    ruta_b = DIR / "bloqueadas.json"
    bloq = json.loads(ruta_b.read_text()) if ruta_b.exists() else {}
    if a.desbloquear:
        if bloq.pop(a.desbloquear, None) is None:
            print("no estaba bloqueada")
            return 1
        ruta_b.write_text(json.dumps(bloq, indent=1, sort_keys=True))
        print("desbloqueada; reinicia PREX para que lo note: systemctl --user restart prex")
        return 0

    filas = []
    ruta_t = DIR / "trampa.jsonl"
    if ruta_t.exists():
        filas = [json.loads(l) for l in ruta_t.read_text().splitlines() if l.strip()]
    if a.desde is not None:
        filas = [f for f in filas if f["t"] >= time.time() - a.desde * 3600]

    ahora = time.time()
    activas = {ip: h for ip, h in bloq.items() if h > ahora}
    print(f"IPs bloqueadas ahora: {len(activas)}")
    print(f"Intentos{'' if a.desde is None else f' en las últimas {a.desde:g} h'}: {len(filas)}")
    por_ip = collections.defaultdict(list)
    for f in filas:
        por_ip[f["ip"]].append(f)
    for ip, fs in sorted(por_ip.items(), key=lambda kv: -kv[1][-1]["t"]):
        ultimo = time.strftime("%d/%m %H:%M", time.localtime(fs[-1]["t"]))
        rutas = ", ".join(sorted({f["ruta"] for f in fs}))[:120]
        print(f"  {ip:<20} {fs[-1].get('pais') or '??':<3} {len(fs):>3}×  último {ultimo}  {rutas}")
    return 3 if (a.desde is not None and filas) else 0


if __name__ == "__main__":
    sys.exit(main())
