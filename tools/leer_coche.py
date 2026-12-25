"""Read-only access to the car's data for the Claude session PREX delegates to. It is the only command that session
may run besides reading files, so it cannot change anything: Tessie only with GET on a fixed list of history
endpoints, Guardian's database opened read-only and only SELECT. Nothing here wakes the car (state with use_cache).

    leer_coche.py tessie <ruta> [clave=valor ...] rutas: state idles drives charges states battery_health path
    leer_coche.py guardian "<SELECT ...>" tablas: snapshots, alert_events, alert_resolutions leer_coche.py
    lugar "<nombre>" coordenadas de un sitio («casa» = casa del conductor); Nominatim de casa leer_coche.py
    ruta "<desde>" "<hasta>" ruta por carretera (OSRM de casa, toda España): km, minutos,
                                                      carreteras, y las incidencias de Trànsit en su sentido
    leer_coche.py trafico [carretera]                 incidencias de Trànsit ahora (Cataluña), todas o de una vía
    leer_coche.py osm "<consulta Overpass QL>"        OpenStreetMap de casa (Cataluña + Madrid): límites, radares...
    leer_coche.py ayuda
"desde" can be «coche» (where the car is now, from Tessie). Places and routes use the servers at home.
Dates can be given as YYYY-MM-DD[THH:MM] in from= / to= (local time); output is JSON (truncated to 60 kB).
"""
import datetime
import json
import os
import re
import sqlite3
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
TESSIE_PATHS = {"state", "idles", "drives", "charges", "states", "battery_health", "path"}
LIMIT = 60_000


def _ts(v):
    if re.fullmatch(r"\d{9,11}", v):
        return v
    return str(int(datetime.datetime.fromisoformat(v).timestamp()))


def tessie(path, args):
    if path not in TESSIE_PATHS:
        raise SystemExit(f"ruta no permitida: {path} (permitidas: {', '.join(sorted(TESSIE_PATHS))})")
    from dotenv import load_dotenv
    load_dotenv(ROOT / ".env")
    from app.prex_commands import _request
    params = {}
    for a in args:
        k, _, v = a.partition("=")
        params[k] = _ts(v) if k in ("from", "to") else v
    if path == "state":
        params["use_cache"] = "true"
    params.setdefault("distance_format", "km")
    return _request("GET", "/" + path, params=params)


def guardian(sql):
    if not re.match(r"(?is)^\s*select\b", sql) or ";" in sql.strip().rstrip(";"):
        raise SystemExit("solo una consulta SELECT")
    db = Path(os.getenv("TESSIE_DB_PATH") or ROOT.parent / "server-data" / "guardian.sqlite3")
    con = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
    con.row_factory = sqlite3.Row
    rows = [dict(r) for r in con.execute(sql.strip().rstrip(";")).fetchmany(500)]
    con.close()
    return rows


def _place(name):
    from app import prex_trafico as t
    if str(name).strip().lower() in ("coche", "el coche", "aqui", "aquí"):
        st = tessie("state", [])
        ds = st.get("drive_state") or {}
        return (ds["latitude"], ds["longitude"]) if ds.get("latitude") is not None else None
    return t.resolve_place(name)


def lugar(name):
    p = _place(name)
    return {"lugar": name, "lat": p[0], "lon": p[1]} if p else {"lugar": name, "error": "no encontrado"}


def ruta(desde, hasta):
    import requests
    from app import prex_trafico as t
    a, b = _place(desde), _place(hasta)
    if not a or not b:
        return {"error": f"no encuentro {'el origen' if not a else 'el destino'}"}
    base = os.getenv("PREX_OSRM_URL", "").rstrip("/")
    r = requests.get(f"{base}/route/v1/driving/{a[1]},{a[0]};{b[1]},{b[0]}?overview=false&steps=true", timeout=30).json()
    route = r["routes"][0]
    roads, last = [], None
    for st in route["legs"][0]["steps"]:
        name = st.get("ref") or st.get("name")
        if name and name != last and st["distance"] > 2000:
            roads.append({"via": name, "km": round(st["distance"] / 1000, 1)})
            last = name
    geo = t.route_geometry(a, b)
    on = [{"tipo": i["tipo"], "carretera": i["carretera"], "pueblo": i["pueblo"], "sentido": i.get("hacia"),
           "km_desde_origen": round(m / 1000, 1), "minutos_desde_origen": round(mn)}
          for m, mn, i in (t.on_route(t.incidents(), geo) if geo else [])]
    return {"desde": desde, "hasta": hasta, "km": round(route["distance"] / 1000, 1),
            "minutos_sin_trafico": round(route["duration"] / 60), "carreteras": roads, "incidencias_en_su_sentido": on,
            "nota": "incidencias solo de Cataluña (Trànsit)"}


def trafico(road=None):
    from app import prex_trafico as t
    rows = t.incidents()
    if road:
        k = t._road_key(road)
        rows = [r for r in rows if t._road_key(r["carretera"]) == k]
    return [{k: r.get(k) for k in ("tipo", "carretera", "pueblo", "hacia", "puntos")} for r in rows]


def osm(query):
    from app.prex_places import _overpass
    return _overpass(query, 25, mirrors=False)


def main(argv):
    if len(argv) < 2 or argv[1] in ("ayuda", "-h", "--help"):
        print(__doc__)
        return
    if argv[1] == "tessie" and len(argv) >= 3:
        out = tessie(argv[2], argv[3:])
    elif argv[1] == "guardian" and len(argv) == 3:
        out = guardian(argv[2])
    elif argv[1] in ("lugar", "ruta", "trafico", "osm"):
        from dotenv import load_dotenv
        load_dotenv(ROOT / ".env")
        if argv[1] == "lugar" and len(argv) == 3:
            out = lugar(argv[2])
        elif argv[1] == "ruta" and len(argv) == 4:
            out = ruta(argv[2], argv[3])
        elif argv[1] == "trafico" and len(argv) in (2, 3):
            out = trafico(argv[2] if len(argv) == 3 else None)
        elif argv[1] == "osm" and len(argv) == 3:
            out = osm(argv[2])
        else:
            raise SystemExit(__doc__)
    else:
        raise SystemExit(__doc__)
    text = json.dumps(out, ensure_ascii=False, default=str)
    print(text[:LIMIT] + ("\n…(recortado)" if len(text) > LIMIT else ""))


if __name__ == "__main__":
    main(sys.argv)
