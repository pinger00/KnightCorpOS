"""Informe automático de un día de viajes de PrexPilot: que PREX lo cuente y que salga en el recuadro del salpicadero). Lee
lo que copiar-viaje.sh dejó en <día>/prexpilot y escribe <día>/informe.json, <día>/informe.txt y, con --prex, el último
viaje para PREX (server-data/ultimo_viaje.json).

Qué mide, por viaje (archivos CAN seguidos con menos de 15 min entre uno y otro):
  - km y km con la EPAS dirigiendo sola (EPAS_eacStatus == 2, el mismo criterio que el contador AUTO del salpicadero);
  - enganches y tomas de control (la EPAS deja de dirigir con el coche a más de 10 km/h). La causa sale del CAN:
    freno (driverBrakeStatus) o intermitente en los 1,5 s de alrededor; si no, «volante u otra»: el CAN de chasis no
    dice más (ni el par del conductor ni la palanca);
  - lo que avisó la propia app en nap-control/eventos.txt: fallos de USB, calor, sin manos, planes/s bajos;
  - tensión mínima de la panda y la batería del P30 (viajes/carga.csv: %, si carga, temperatura).
No interpreta nada más: es un resumen para ver el mismo día si algo fue raro, no un análisis a fondo.

  informe_viaje.py <dir del día> [--prex <ruta de ultimo_viaje.json>]
"""
import bisect
import datetime as dt
import glob
import json
import os
import re
import sys

sys.path.insert(0, os.path.expanduser("~/Documents/KnightOS/prex/server"))
from app.prex_salpicadero_fuentes import Chasis  # noqa: E402  (mismo descodificador que el salpicadero)

IDS = {"155", "370", "20A", "318"}   # ESP_B (velocidad), EPAS_sysStatus, freno, GTW_carState (intermitentes)
HUECO_S = 15 * 60                    # más separación entre archivos CAN = otro viaje
MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre",
         "noviembre", "diciembre"]


def leer_can(path):
    """Una pasada por un CSV de PandaRecorder: (inicio, fin) en s de época, tensiones mín. y la serie de estados."""
    ch, wall0, t_ult, vmin, serie = Chasis(), None, None, None, []
    est = {"speed": 0.0, "auto": False, "brake": False, "left": False, "right": False}
    with open(path, errors="replace") as f:
        for linea in f:
            if linea[0] == "#":
                if linea.startswith("# reloj,") and wall0 is None and linea[8:9].isdigit():
                    p = linea[8:].split(",")
                    wall0 = int(p[2]) / 1000 - float(p[0])
                elif linea.startswith("# tension,"):
                    mv = int(linea.rsplit(",", 1)[1])
                    if mv > 1000:
                        vmin = mv if vmin is None else min(vmin, mv)
                continue
            p = linea.split(",")
            if len(p) != 4 or p[2] not in IDS or p[1] != "0":
                continue
            try:
                t, data = float(p[0]), bytes.fromhex(p[3].strip())
            except ValueError:
                continue
            f_ = ch.feed(t, int(p[2], 16), data)
            t_ult = t
            cambio = False
            for k, kk in (("speed", "speed"), ("auto", "steerAuto"), ("brake", "brake"), ("left", "left"), ("right", "right")):
                if kk in f_ and f_[kk] != est[k]:
                    est[k] = f_[kk]
                    cambio = cambio or k != "speed"
                elif kk in f_:
                    est[k] = f_[kk]
            if cambio:
                serie.append((t, dict(est)))
            elif f_.get("speed") is not None and (not serie or t - serie[-1][0] > 1):
                serie.append((t, dict(est)))
    if wall0 is None or t_ult is None:
        return None
    return {"inicio": wall0, "fin": wall0 + t_ult, "km": ch.km, "km_nap": ch.km_auto, "v_min": vmin,
            "serie": [(wall0 + t, e) for t, e in serie]}


def tomas(serie):
    """Enganches, tomas (EPAS deja de dirigir a >10 km/h) con su causa, y velocidad máxima."""
    eng, out, vmax = 0, [], 0.0
    ts = [t for t, _ in serie]
    prev = False
    for i, (t, e) in enumerate(serie):
        vmax = max(vmax, e["speed"])
        if e["auto"] and not prev:
            eng += 1
        if prev and not e["auto"] and e["speed"] > 10:
            a, b = bisect.bisect_left(ts, t - 1.5), bisect.bisect_right(ts, t + 1.5)
            cerca = [x for _, x in serie[a:b]]
            causa = ("freno" if any(x["brake"] for x in cerca)
                     else "intermitente" if any(x["left"] or x["right"] for x in cerca) else "volante u otra")
            out.append({"t": t, "kmh": round(e["speed"]), "causa": causa})
        prev = e["auto"]
    return eng, out, vmax


AVISOS = [("fallo", re.compile(r"FALLO")), ("calor", re.compile(r"CALOR|aviso de calor")),
          ("sin manos", re.compile(r"sin manos")), ("planes bajos", re.compile(r"aviso: planes/s"))]


def eventos_app(path, a, b):
    out = {}
    if not os.path.exists(path):
        return out
    for linea in open(path, errors="replace"):
        if not linea[:4].isdigit():
            continue
        try:
            t = dt.datetime.strptime(linea[:23], "%Y-%m-%d %H:%M:%S.%f").timestamp()
        except ValueError:
            continue
        if a <= t <= b:
            for nombre, rx in AVISOS:
                if rx.search(linea):
                    out[nombre] = out.get(nombre, 0) + 1
    return out


def bateria(path, a, b):
    filas = []
    if os.path.exists(path):
        for linea in open(path):
            p = linea.strip().split(",")
            try:
                t = dt.datetime.strptime(p[0], "%Y-%m-%d %H:%M:%S").timestamp()
                if a - 60 <= t <= b + 60:
                    filas.append((int(p[1]), p[2] == "1", float(p[3])))
            except (ValueError, IndexError):
                pass
    if not filas:
        return None
    return {"inicio": filas[0][0], "fin": filas[-1][0], "cargo": sum(f[1] for f in filas) > len(filas) / 2,   # la mayor parte del viaje (al arrancar suele salir 1 fila cargando)
            "temp_max": max(f[2] for f in filas)}


def _csv(path, a, b):
    """Filas (dict) de un CSV con columna ms dentro de [a, b] (s de época)."""
    if not os.path.exists(path):
        return []
    out, cab = [], None
    for linea in open(path, errors="replace"):
        p = linea.strip().split(",")
        if p and p[0] == "ms":
            cab = p
            continue
        if not cab or len(p) != len(cab):
            continue
        try:
            if a <= int(p[0]) / 1000 <= b:
                out.append(dict(zip(cab, p)))
        except ValueError:
            pass
    return out


def crucero(base, a, b):
    """Crucero adaptativo: toques que mandó o habría mandado, si se bloqueó y avisos de frena tú."""
    filas = [f for f in _csv(os.path.join(base, "nap-control", "crucero.csv"), a, b) if "toque" in f]
    if not filas:
        return None
    toques = [f for f in filas if f["toque"] not in ("0", "")]
    actua = any(f.get("actua") == "1" for f in toques)
    r = {"min_activo": round(len(filas) / 2 / 60) if filas else 0,   # ~2 filas/s como mínimo
         "baja": sum(1 for f in toques if f["toque"].startswith("-")),
         "sube": sum(1 for f in toques if not f["toque"].startswith("-")),
         "actua": actua, "bloqueo": None, "frena_tu": 0}
    ev = os.path.join(base, "nap-control", "eventos.txt")
    if os.path.exists(ev):
        for linea in open(ev, errors="replace"):
            try:
                t = dt.datetime.strptime(linea[:23], "%Y-%m-%d %H:%M:%S.%f").timestamp()
            except ValueError:
                continue
            if a <= t <= b:
                if "deja de mover la velocidad" in linea:
                    r["bloqueo"] = linea.split("(", 1)[-1].rstrip(")\n ")
                elif "frena tú" in linea:
                    r["frena_tu"] += 1
    return r


def curvas(base, a, b):
    """Curvas en sombra: veces que se entró por encima del límite de 2 m/s² (más de 5 km/h, ≥ 1 s)."""
    filas = _csv(os.path.join(base, "nap-control", "curvas.csv"), a, b)
    if not filas:
        return None
    n, exceso_max, dentro, seg = 0, 0.0, False, 0
    for f in filas:
        try:
            ex = float(f["v_kmh"]) - float(f["limite_curva_kmh"])
        except (KeyError, ValueError):
            continue
        if ex > 5 and float(f["v_kmh"]) > 20:
            seg += 1
            exceso_max = max(exceso_max, ex)
            if seg == 5 and not dentro:   # 5 filas ≈ 1 s
                n += 1; dentro = True
        else:
            seg, dentro = 0, False
    return {"filas": len(filas), "curvas_rapido": n, "exceso_max": round(exceso_max)}


def analizar(dia):
    base = os.path.join(dia, "prexpilot")
    leidos = [r for r in (leer_can(p) for p in sorted(glob.glob(os.path.join(base, "can", "*.csv")))) if r]
    viajes = []
    for r in sorted(leidos, key=lambda r: r["inicio"]):
        if viajes and r["inicio"] - viajes[-1][-1]["fin"] < HUECO_S:
            viajes[-1].append(r)
        else:
            viajes.append([r])
    out = []
    for grupo in viajes:
        a, b = grupo[0]["inicio"], max(r["fin"] for r in grupo)
        serie = [x for r in grupo for x in r["serie"]]
        eng, tm, vmax = tomas(serie)
        km = sum(r["km"] for r in grupo)
        if km < 0.5:      # parado (pruebas, aparcar): no es un viaje
            continue
        vs = [r["v_min"] for r in grupo if r["v_min"]]
        causas = {}
        for x in tm:
            causas[x["causa"]] = causas.get(x["causa"], 0) + 1
        out.append({
            "inicio": dt.datetime.fromtimestamp(a).isoformat(timespec="seconds"),
            "fin": dt.datetime.fromtimestamp(b).isoformat(timespec="seconds"),
            "min": round((b - a) / 60), "km": round(km, 1), "km_nap": round(sum(r["km_nap"] for r in grupo), 1),
            "vmax": round(vmax), "enganches": eng, "tomas": len(tm), "causas": causas,
            "avisos_app": eventos_app(os.path.join(base, "nap-control", "eventos.txt"), a, b),
            "panda_v_min": round(min(vs) / 1000, 1) if vs else None,
            "p30": bateria(os.path.join(base, "viajes", "carga.csv"), a, b),
            "crucero": crucero(base, a, b), "curvas": curvas(base, a, b),
        })
    return out


def _n(x):
    return f"{x:.1f}".replace(".", ",").replace(",0", "")


def frase(v, total=None, ultimo=True):
    i, f = dt.datetime.fromisoformat(v["inicio"]), dt.datetime.fromisoformat(v["fin"])
    pct = round(100 * v["km_nap"] / v["km"]) if v["km"] else 0
    s = (f"{'Último viaje' if ultimo else 'Viaje'}, el {i.day} de {MESES[i.month - 1]} de {i:%H:%M} a {f:%H:%M}: {_n(v['km'])} km, "
         f"{_n(v['km_nap'])} con NAP dirigiendo ({pct} %). ")
    if v["tomas"]:
        orden = ["volante u otra", "freno", "intermitente"]
        partes = [f"{v['causas'][c]} con el {c}" for c in orden if v["causas"].get(c)]
        s += f"{v['enganches']} enganches y {v['tomas']} tomas de control: " + ", ".join(partes) + ". "
    elif v["enganches"]:
        s += f"{v['enganches']} enganches, sin tomas de control en marcha. "
    av = v["avisos_app"]
    if av:
        s += "La app avisó de: " + ", ".join(f"{k} ({n})" for k, n in av.items()) + ". "
    else:
        s += "Sin fallos ni avisos de la app. "
    p = v["p30"]
    if p:
        s += (f"El P30 fue del {p['inicio']} al {p['fin']} % " + ("cargando" if p["cargo"] else "sin cargar")
              + f", con {round(p['temp_max'])} °C de máxima. ")
    if v["panda_v_min"] is not None and v["panda_v_min"] < 11.5:
        s += f"Ojo: la panda bajó a {_n(v['panda_v_min'])} V. "
    c = v.get("crucero")
    if c and (c["baja"] or c["sube"] or c["bloqueo"]):
        s += (f"Crucero adaptativo {'tocó' if c['actua'] else 'habría tocado'} la palanca {c['baja']} veces para bajar y "
              f"{c['sube']} para subir. ")
        if c["bloqueo"]:
            s += f"Dejó de tocarla: {c['bloqueo']}. "
        if c["frena_tu"]:
            s += (f"Avisó {c['frena_tu']} veces de que frenaras tú. " if c['frena_tu'] > 1 else "Avisó una vez de que frenaras tú. ")
    k = v.get("curvas")
    if k:
        s += (f"Curvas en sombra: entraste {k['curvas_rapido'] if k['curvas_rapido'] != 1 else 'una'} {'vez' if k['curvas_rapido'] == 1 else 'veces'} por encima del límite"
              + (f", como mucho {k['exceso_max']} km/h de más. " if k["curvas_rapido"] else ". "))
    if total and total["viajes"] > 1:
        s += f"Ese día, {total['viajes']} viajes: {_n(total['km'])} km, {_n(total['km_nap'])} con NAP."
    return s.strip()


def salpicadero(v):
    """Dos textos de ≤ 18 caracteres para el recuadro (fuente de 14 segmentos: sin «/» ni «.»)."""
    fallos = sum(v["avisos_app"].values())
    return [f"NAP {round(v['km_nap'])} DE {round(v['km'])} KM", f"{v['tomas']} TOMAS {fallos} AVISOS"[:18]]


def main():
    dia = sys.argv[1]
    viajes = analizar(dia)
    with open(os.path.join(dia, "informe.json"), "w") as f:
        json.dump(viajes, f, ensure_ascii=False, indent=1)
    total = {"viajes": len(viajes), "km": sum(v["km"] for v in viajes), "km_nap": sum(v["km_nap"] for v in viajes)}
    texto = [frase(v, ultimo=(n == len(viajes) - 1)) for n, v in enumerate(viajes)] or ["Ningún viaje con el coche en marcha ese día."]
    with open(os.path.join(dia, "informe.txt"), "w") as f:
        f.write("\n".join(texto) + "\n")
    print("\n".join(texto))
    if "--prex" in sys.argv and viajes:
        destino = sys.argv[sys.argv.index("--prex") + 1]
        ult = viajes[-1]
        datos = {"generado": dt.datetime.now().isoformat(timespec="seconds"), "viaje": ult, "dia": total,
                 "frase": frase(ult, total), "salpicadero": salpicadero(ult)}
        # Los km en auto de cada día (los que PREX no recibió en directo se recuperan de aquí, prex_salpicadero).
        try:
            with open(destino) as f:
                dias = dict(json.load(f).get("dias_nap") or {})
        except (OSError, ValueError, AttributeError):
            dias = {}
        dias[ult["inicio"][:10]] = round(total["km_nap"], 1)
        datos["dias_nap"] = dict(sorted(dias.items())[-60:])
        tmp = destino + ".tmp"
        with open(tmp, "w") as f:
            json.dump(datos, f, ensure_ascii=False, indent=1)
        os.replace(tmp, destino)


if __name__ == "__main__":
    main()
