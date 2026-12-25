"""Ficha de un viaje: lo que hizo el coche (CAN de la panda) unido a DÓNDE lo hizo (mapas de casa).

El conductor, al ver a PREX, KITT y KARR opinar con cifras sueltas: «tanto corte me suena a urbano, no autopista…
estuvimos haciendo pruebas en la zona industrial cercana al SuC… les falta poder unir los datos con los mapas».

Del CAN: posición GPS del propio coche (0x3D8), velocidad, freno, dirección automática (EPAS en EAC_ACTIVE),
intermitentes. De los mapas de casa (portátil, PREX_OVERPASS_URL / PREX_NOMINATIM_URL; nunca los públicos): el tipo
de vía (autopista, carretera, calle), si es polígono industrial y el nombre del sitio. Solo lee; no envía nada al coche.

    .venv/bin/python tools/ficha_viaje.py viaje.csv [--json salida.json]
"""
import argparse
import json
import os
import sys
from pathlib import Path

import requests

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
env = ROOT / ".env"
if env.exists():
    for line in env.read_text().splitlines():
        k, _, v = line.partition("=")
        if k in ("PREX_OVERPASS_URL", "PREX_NOMINATIM_URL") and k not in os.environ:
            os.environ[k] = v.strip().strip("\"'")

from app.prex_salpicadero_fuentes import Chasis  # noqa: E402

OVERPASS = os.getenv("PREX_OVERPASS_URL", "").rstrip("/")
NOMINATIM = os.getenv("PREX_NOMINATIM_URL", "").rstrip("/")
MUESTRA_S = 15          # una consulta de mapa cada tanto (en marcha)
EN_MARCHA_KMH = 3

# Tipo de vía de OSM → categoría de la ficha (de más a menos importante).
CATEGORIAS = [
    ("autopista", {"motorway", "motorway_link", "trunk", "trunk_link"}),
    ("carretera", {"primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link"}),
    ("calle", {"residential", "unclassified", "service", "living_street", "road"}),
]


def leer(ruta):
    """Una muestra por segundo: t, lat, lon, velocidad, freno, dirección automática, intermitente."""
    c, s, out, sig = Chasis(), {}, [], None
    for linea in open(ruta):
        p = linea.strip().split(",")
        if len(p) < 4 or p[1] != "0":
            continue
        try:
            t, ident, data = float(p[0]), int(p[2], 16), bytes.fromhex(p[3])
        except ValueError:
            continue
        s.update(c.feed(t, ident, data))
        if sig is None or t >= sig:
            sig = t + 1.0
            out.append({"t": t, "lat": s.get("lat"), "lon": s.get("lon"), "v": s.get("speed", 0.0) or 0.0,
                        "freno": bool(s.get("brake")), "auto": bool(s.get("steerAuto")),
                        "inter": bool(s.get("left") or s.get("right"))})
    return out


def _overpass(q):
    r = requests.post(f"{OVERPASS}/api/interpreter", data={"data": q}, timeout=10)
    r.raise_for_status()
    return r.json().get("elements", [])


_cache = {}


def via(lat, lon):
    """(categoría, nombre de la vía, polígono industrial?) del punto, con los mapas de casa."""
    k = (round(lat, 4), round(lon, 4))
    if k in _cache:
        return _cache[k]
    tipos = "|".join(sorted(set().union(*(t for _, t in CATEGORIAS))))
    q = (f'[out:json][timeout:8];(way(around:15,{lat},{lon})[highway~"^({tipos})$"];)->.v;'
         f'.v out tags;nwr(around:150,{lat},{lon})[landuse~"^(industrial|commercial|retail)$"];out ids 1;')
    els = _overpass(q)
    vias = [e for e in els if e.get("tags", {}).get("highway")]
    industrial = any(not e.get("tags") for e in els)
    cat, nombre = "otra", ""
    for c, t in CATEGORIAS:
        sel = [e for e in vias if e["tags"]["highway"] in t]
        if sel:
            tags = sel[0]["tags"]
            cat, nombre = c, tags.get("ref") or tags.get("name") or ""
            break
    if cat == "calle" and industrial:
        cat = "polígono"     # industrial o comercial (Can Sant Joan, el del Supercargador de Sant Cugat, es «commercial»)
    _cache[k] = (cat, nombre, industrial)
    return _cache[k]


def sitio(lat, lon):
    try:
        r = requests.get(f"{NOMINATIM}/reverse", params={"format": "jsonv2", "lat": lat, "lon": lon, "zoom": 16,
                                                          "accept-language": "es"}, timeout=8)
        a = r.json().get("address", {})
        partes = [a.get(k) for k in ("industrial", "suburb", "neighbourhood") if a.get(k)][:1]
        pueblo = a.get("town") or a.get("city") or a.get("village") or a.get("municipality") or ""
        return ", ".join(partes + [pueblo]) if pueblo or partes else ""
    except (requests.RequestException, ValueError):
        return ""


def ficha(muestras):
    if not muestras:
        return {}
    km, ult_cat = 0.0, None
    tramos, cats = [], {}
    prev = None
    for m in muestras:
        en_marcha = m["v"] > EN_MARCHA_KMH
        if prev:
            dt = m["t"] - prev["t"]
            km += prev["v"] * dt / 3600
        if en_marcha and m["lat"] is not None and (ult_cat is None or m["t"] - ult_cat[0] >= MUESTRA_S):
            ult_cat = (m["t"], via(m["lat"], m["lon"]))
        cat, nombre, _ = ult_cat[1] if ult_cat else ("sin GPS", "", False)
        if en_marcha:
            c = cats.setdefault(cat, {"min": 0.0, "km": 0.0, "auto_min": 0.0, "frenadas": 0, "max": 0.0, "inter": 0})
            c["min"] += 1 / 60
            c["km"] += m["v"] / 3600
            c["auto_min"] += (1 / 60) if m["auto"] else 0
            c["max"] = max(c["max"], m["v"])
            if not tramos or tramos[-1]["cat"] != cat or (nombre and tramos[-1]["via"] and tramos[-1]["via"] != nombre):
                tramos.append({"cat": cat, "via": nombre, "t0": m["t"], "t1": m["t"], "km": 0.0, "auto_s": 0,
                               "frenadas": 0, "lat": m["lat"], "lon": m["lon"]})
            tr = tramos[-1]
            tr["t1"], tr["km"] = m["t"], tr["km"] + m["v"] / 3600
            tr["auto_s"] += m["auto"]
            if not tr["via"] and nombre:
                tr["via"] = nombre
        if prev and m["freno"] and not prev["freno"]:
            if cat in cats:
                cats[cat]["frenadas"] += 1
            if tramos:
                tramos[-1]["frenadas"] += 1
        if prev and m["inter"] and not prev["inter"] and cat in cats:
            cats[cat]["inter"] += 1
        prev = m
    # Tramos de menos de un minuto se funden con el anterior (un cruce, un puente).
    juntos = []
    for tr in tramos:
        if juntos and (tr["t1"] - tr["t0"] < 60 or (juntos[-1]["cat"], juntos[-1]["via"]) == (tr["cat"], tr["via"])):
            j = juntos[-1]
            j["t1"], j["km"], j["auto_s"], j["frenadas"] = tr["t1"], j["km"] + tr["km"], j["auto_s"] + tr["auto_s"], \
                j["frenadas"] + tr["frenadas"]
        else:
            juntos.append(dict(tr))
    for tr in juntos:
        tr["sitio"] = sitio(tr["lat"], tr["lon"]) if tr["lat"] is not None else ""
    con_gps = [m for m in muestras if m["lat"] is not None]
    return {"duracion_min": round((muestras[-1]["t"] - muestras[0]["t"]) / 60), "km": round(km, 1),
            "inicio": sitio(con_gps[0]["lat"], con_gps[0]["lon"]) if con_gps else "",
            "fin": sitio(con_gps[-1]["lat"], con_gps[-1]["lon"]) if con_gps else "",
            "por_tipo": {k: {kk: round(vv, 1) if isinstance(vv, float) else vv for kk, vv in v.items()}
                         for k, v in sorted(cats.items(), key=lambda x: -x[1]["min"])},
            "tramos": [{"tipo": t["cat"], "via": t["via"], "sitio": t["sitio"],
                        "min": round((t["t1"] - t["t0"]) / 60, 1), "km": round(t["km"], 1),
                        "auto_pct": round(100 * t["auto_s"] / max(t["t1"] - t["t0"], 1)), "frenadas": t["frenadas"]}
                       for t in juntos]}


def texto(f, corta=False):
    """La ficha en frases cortas, para dársela a PREX, KITT o KARR. corta: solo los tramos que dicen algo (3 min o
    3 frenadas o más), para que quepa en el contexto del modelo de voz."""
    if not f:
        return "Sin datos."
    l = [f"De {f['inicio'] or '?'} a {f['fin'] or '?'}: {f['km']} km en {f['duracion_min']} min."]
    for k, v in f["por_tipo"].items():
        l.append(f"- {k}: {v['min']:.0f} min, {v['km']} km, dirección automática {v['auto_min']:.0f} min, "
                 f"{v['frenadas']} frenada{'' if v['frenadas'] == 1 else 's'}, máximo {v['max']:.0f} km/h.")
    tramos = f["tramos"]
    if corta:
        tramos = [t for t in tramos if t["min"] >= 3 or t["frenadas"] >= 3]
    l.append("Tramos principales:" if corta else "Tramos:")
    for t in tramos:
        nom = " ".join(x for x in (t["via"], f"({t['sitio']})" if t["sitio"] else "") if x)
        l.append(f"- {t['tipo']} {nom}: {t['min']:.0f} min, {t['km']} km, automática {t['auto_pct']} %, "
                 f"{t['frenadas']} frenada{'' if t['frenadas'] == 1 else 's'}.")
    return "\n".join(l)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("csv")
    ap.add_argument("--json")
    ap.add_argument("--corta", action="store_true", help="solo los tramos que dicen algo")
    a = ap.parse_args()
    if not OVERPASS or not NOMINATIM:
        sys.exit("Faltan PREX_OVERPASS_URL / PREX_NOMINATIM_URL (mapas de casa); no se usan los públicos.")
    f = ficha(leer(a.csv))
    if a.json:
        Path(a.json).write_text(json.dumps(f, ensure_ascii=False, indent=1))
    print(texto(f, a.corta))


if __name__ == "__main__":
    main()
