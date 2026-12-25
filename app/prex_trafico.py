"""Traffic for PREX.

Two free sources, no new data leaving home:
1. The car's own navigation, through Tessie's cached state (never wakes the car): with a route set, Tessie gives
   the minutes to arrival, the delay due to traffic (the car's Google traffic), the distance and the battery
   on arrival. PREX answers «¿cómo está el tráfico?» and says on its own when the delay jumps.
2. The Servei Català de Trànsit's real-time incidents (DATEX II, DGT access point nap.dgt.es, every 5 min,
   validated by CIVICAT): queues, accidents, broken-down vehicles and closures ahead of the car are said once.
   Plain road works are left out: hundreds of them, almost none closing the road.
"""
import logging
import os
import re
import time
import xml.etree.ElementTree as ET

import requests

from app.prex_mapas import propio
from app import prex_zona

logger = logging.getLogger("app.main")
SCT_INCIDENTS = "https://nap.dgt.es/datex2/sct/SituationPublication/all/content.xml"
_NS = "{http://datex2.eu/schema/1_0/1_0}"
_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"
MI_KM = 1.609344
# Direction of travel affected. Trànsit gives it as tpegDirection/directionBound; the order of the from/to
# points does not follow it (31 vs 25's feed), so only this nominal bearing is used. bothWays/unknown: either
# direction.
_BOUND = {"northBound": 0.0, "eastBound": 90.0, "southBound": 180.0, "westBound": 270.0}
SAME_WAY_DEG = 90.0

_KINDS = {"AbnormalTraffic": "Retención", "Accident": "Accidente", "VehicleObstruction": "Vehículo detenido",
          "AnimalPresenceObstruction": "Animales en la vía", "GeneralObstruction": "Obstáculo",
          "EnvironmentalObstruction": "Obstáculo", "PoorEnvironmentConditions": "Mal tiempo"}
_CLOSING = {"NetworkManagement": "Corte", "Activities": "Corte", "MaintenanceWorks": "Obras con corte",
            "RoadworksManagement": "Corte"}


def parse_incidents(xml_text):
    """Active incidents worth saying: [{"id", "tipo", "carretera", "pueblo", "puntos": [(lat, lon), ...]}]."""
    out = []
    root = ET.fromstring(xml_text)
    for rec in root.iter(_NS + "situationRecord"):
        kind = (rec.get(_TYPE) or "").split(":")[-1]
        status = rec.findtext(f".//{_NS}validityStatus")
        if status and status != "active":
            continue
        impact = rec.findtext(f".//{_NS}impactOnTraffic")
        tipo = _KINDS.get(kind) or (_CLOSING.get(kind) if impact == "impossible" else None)
        if not tipo:
            continue
        pts = []
        for c in rec.iter(_NS + "pointCoordinates"):
            try:
                pts.append((float(c.findtext(_NS + "latitude")), float(c.findtext(_NS + "longitude"))))
            except (TypeError, ValueError):
                pass
        if not pts:
            continue
        names = {}
        for n in rec.iter(_NS + "name"):
            k, v = n.findtext(_NS + "tpegDescriptorType"), n.findtext(f"{_NS}descriptor/{_NS}value")
            if k and v:
                names.setdefault(k, v)
        road = rec.findtext(f".//{_NS}roadNumber") or names.get("linkName") or ""
        bound = rec.findtext(f".//{_NS}tpegDirection") or rec.findtext(f".//{_NS}directionBound")
        towards = rec.findtext(f".//{_NS}directionNamed") if bound in _BOUND else None
        out.append({"id": rec.get("id"), "tipo": tipo, "carretera": road,
                    "pueblo": (names.get("townName") or "").title(), "puntos": pts,
                    "sentido": _BOUND.get(bound), "hacia": (towards or "").strip().title()})
    return out


_cache = {"at": 0.0, "rows": []}


def incidents(now=None):
    """The SCT incidents, downloaded at most every 5 minutes; the previous ones if the download fails."""
    if not prex_zona.CATALUNA:
        return []   # no open source for this area: the callers say so
    now = time.time() if now is None else now
    if now - _cache["at"] >= 300:
        _cache["at"] = now
        try:
            _cache["rows"] = parse_incidents(requests.get(SCT_INCIDENTS, timeout=20).text)
        except (requests.RequestException, ET.ParseError) as exc:
            logger.info("Tráfico: incidencias del SCT no disponibles (%s)", type(exc).__name__)
    return _cache["rows"]


def same_way(inc, heading):
    """False only when Trànsit says the incident is on the other direction of travel."""
    from app.prex_avisos_ruta import angle_diff
    return inc.get("sentido") is None or heading is None or angle_diff(inc["sentido"], heading) <= SAME_WAY_DEG


def ahead(rows, lat, lon, heading, reach_m):
    """Incidents in front of the car (±25°) and on its direction of travel, within reach:
    [(distance_m, incident)], nearest first."""
    from app.prex_avisos_ruta import angle_diff, bearing, distance_m
    found = []
    for inc in rows:
        if not same_way(inc, heading):
            continue
        best = None
        for p in inc["puntos"]:
            d = distance_m(lat, lon, *p)
            if d <= reach_m and angle_diff(bearing(lat, lon, *p), heading) <= 25 and (best is None or d < best):
                best = d
        if best is not None:
            found.append((best, inc))
    return sorted(found, key=lambda x: x[0])


def near(rows, lat, lon, radius_m=25000):
    from app.prex_avisos_ruta import distance_m
    return sorted(((min(distance_m(lat, lon, *p) for p in i["puntos"]), i) for i in rows
                   if min(distance_m(lat, lon, *p) for p in i["puntos"]) <= radius_m), key=lambda x: x[0])


def said(inc, dist_m=None):
    where = f" en la {inc['carretera']}" if inc["carretera"] else ""
    if inc.get("hacia"):
        where += f" sentido {inc['hacia']}"
    town = f", {inc['pueblo']}" if inc["pueblo"] else ""
    far = f" a {max(1, round(dist_m / 1000))} kilómetros" if dist_m is not None else ""
    return f"{inc['tipo']}{where}{town}{far}"


# ---------- the car's own route (Tessie) ----------
def route_from_state(st):
    """{"minutos", "retraso", "km", "bateria", "destino"} if the car has a route set, else None."""
    ds = (st or {}).get("drive_state") or {}
    if ds.get("active_route_minutes_to_arrival") is None:
        return None
    miles = ds.get("active_route_miles_to_arrival")
    lat, lon = ds.get("active_route_latitude"), ds.get("active_route_longitude")
    return {"minutos": round(float(ds["active_route_minutes_to_arrival"])),
            "destino_pos": (float(lat), float(lon)) if lat is not None and lon is not None else None,
            "retraso": round(float(ds.get("active_route_traffic_minutes_delay") or 0)),
            "km": round(float(miles) * MI_KM, 1) if miles is not None else None,
            "bateria": ds.get("active_route_energy_at_arrival"),
            "destino": ds.get("active_route_destination") or ""}


def route_said(r):
    parts = [f"Llegas a {r['destino']} en {r['minutos']} minutos" if r["destino"] else f"Llegas en {r['minutos']} minutos"]
    parts.append(f"con {r['retraso']} de retraso por tráfico" if r["retraso"] >= 1 else "sin retraso por tráfico")
    return " ".join(parts) + "."


_route = {"at": 0.0, "value": None, "pos": None}


def car_route(now=None, max_age=60):
    """Route and position from Tessie's cache, asked at most once a minute."""
    now = time.time() if now is None else now
    if now - _route["at"] >= max_age:
        _route["at"] = now
        try:
            from app.prex_commands import _request
            st = _request("GET", "/state", params={"use_cache": "true"})
            _route["value"] = route_from_state(st)
            ds = st.get("drive_state") or {}
            if ds.get("latitude") is not None:
                _route["pos"] = (float(ds["latitude"]), float(ds["longitude"]), float(ds.get("heading") or 0))
        except Exception as exc:
            logger.info("Tráfico: ruta del coche no disponible (%s)", type(exc).__name__)
    return _route["value"]


_ASK = re.compile(r"\b(?:(?:como|que tal) (?:esta |va )?el (?:trafico|transito)(?! de datos)|hay (?:retenciones|atascos|trafico|caravana|cola|accidentes?)|"
                  r"(?:retenciones|atascos)\b.*\b(?:hay|ruta|camino)|cuanto (?:me )?(?:falta|queda) para llegar|"
                  r"a que hora llego|cuando llego|retraso por (?:el )?trafico)")


def asks_traffic(plain):
    return bool(_ASK.search(plain))


def _plural(tipo, n):
    return tipo if n == 1 else {"Retención": "Retenciones", "Accidente": "Accidentes", "Corte": "Cortes",
                                 "Vehículo detenido": "Vehículos detenidos", "Obstáculo": "Obstáculos"}.get(tipo, tipo)


def grouped(close, max_roads=3):
    """The nearby incidents grouped by road and direction, nearest road first, at most max_roads, then how many
    more. close: [(distance_m, incident)], nearest first."""
    roads = {}
    for d, inc in close:
        key = (inc["carretera"] or "otra vía", inc.get("hacia") or "")
        g = roads.setdefault(key, {"d": d, "items": []})
        g["items"].append(inc)
    out = []
    order = lambda kv: kv[1]["d"] if kv[1]["d"] is not None else 0
    for (road, towards), g in sorted(roads.items(), key=order)[:max_roads]:
        # per town, the kinds of incident there; towns with the same kinds go together
        by_town = {}
        for inc in g["items"]:
            by_town.setdefault(inc["pueblo"] or "la zona", []).append(inc["tipo"])
        groups = {}
        for town, kinds in by_town.items():
            groups.setdefault(tuple(dict.fromkeys(kinds)), []).append(town)
        def join(xs):
            return xs[0] if len(xs) == 1 else ", ".join(xs[:-1]) + " y " + xs[-1]
        what = "; ".join(join([_plural(k, len(ts)).lower() for k in kinds]) + " en " + join(ts) for kinds, ts in groups.items())
        far = f", a {max(1, round(g['d'] / 1000))} km" if g["d"] is not None else ""
        out.append(f"en la {road}{' sentido ' + towards if towards else ''}{far}: "
                   + what)
    rest = sum(len(g["items"]) for _, g in sorted(roads.items(), key=order)[max_roads:])
    text = "; ".join(out)
    if rest:
        text += f"; y {rest} incidencia{'s' if rest > 1 else ''} más algo más lejos"
    return text[0].upper() + text[1:] + "."


def answer(position=None):
    """Spoken answer to «¿cómo está el tráfico?»: the route first (with the incidents on it, in your direction, in
    minutes), then the rest near the car grouped by road."""
    parts = []
    r = car_route(max_age=20)
    pos = position or _route.get("pos")
    rows = incidents()
    on_way = []
    if r:
        parts.append(route_said(r))
        if pos and r.get("destino_pos"):
            geo = route_geometry(pos, r["destino_pos"])
            if geo:
                on_way = [x for x in on_route(rows, geo, r["minutos"]) if x[2]["tipo"] != "Obras con corte" or x[1] <= 15][:3]
                for metres, minutes, inc in on_way:
                    parts.append(f"{said(inc)} en tu ruta, en unos {max(1, round(minutes))} minutos.")
    if pos:
        seen = {x[2]["id"] for x in on_way}
        close = [x for x in near(rows, pos[0], pos[1]) if x[1]["tipo"] != "Obras con corte" and x[1]["id"] not in seen]
        if close:
            parts.append(("Fuera de tu ruta: " if on_way else "Cerca: ") + grouped(close))
        elif rows and not on_way:
            parts.append("No hay retenciones ni incidencias cerca según Trànsit.")
    if not parts:
        return "No tengo la ruta del coche ni datos de tráfico ahora mismo." if prex_zona.CATALUNA else prex_zona.SIN_TRAFICO
    return " ".join(parts)


# ---------- incidents ON the route ----------
NEAR_ROUTE_M = 120


def route_geometry(start, dest):
    """Our OSRM route start -> dest: (points [(lat, lon)], cumulative metres, cumulative seconds), or None."""
    base = propio("OSRM")
    if not base:
        return None
    url = (f"{base}/route/v1/driving/{start[1]},{start[0]};{dest[1]},{dest[0]}"
           "?overview=full&geometries=geojson&annotations=distance,duration")
    try:
        r = requests.get(url, timeout=5).json()["routes"][0]
    except (requests.RequestException, ValueError, KeyError, IndexError):
        return None
    pts = [(c[1], c[0]) for c in r["geometry"]["coordinates"]]
    ann = r["legs"][0]["annotation"]
    dist, secs = [0.0], [0.0]
    for d, t in zip(ann["distance"], ann["duration"]):
        dist.append(dist[-1] + d)
        secs.append(secs[-1] + t)
    return pts, dist, secs


def on_route(rows, geometry, minutes_total=None):
    """Incidents within ~120 m of the route: [(metres ahead, minutes ahead, incident)], nearest first.
    OSRM's times are without traffic: when the car's navigation gives the total with traffic, they are scaled
    to it, so «en 12 minutos» follows the car's own estimate."""
    from app.prex_avisos_ruta import distance_m
    pts, dist, secs = geometry
    scale = (minutes_total * 60 / secs[-1]) if minutes_total and secs[-1] > 0 else 1.0
    found = []
    for inc in rows:
        best = None
        for p in inc["puntos"]:
            # nearest route vertex; the route has a point every few tens of metres
            i = min(range(len(pts)), key=lambda k: abs(pts[k][0] - p[0]) + abs(pts[k][1] - p[1]))
            if distance_m(*pts[i], *p) <= NEAR_ROUTE_M and (best is None or i < best):
                best = i
        if best is not None and best > 0:
            from app.prex_avisos_ruta import bearing
            i = min(best, len(pts) - 2)          # the route's own direction at the incident
            if not same_way(inc, bearing(*pts[i], *pts[i + 1])):
                continue
            found.append((dist[best], secs[best] * scale / 60, inc))
    return sorted(found, key=lambda x: x[0])


class RouteWatch:
    """Said when an incident first shows up on the route, and again ~3 min before reaching it («ve reduciendo»)."""

    def __init__(self, say):
        self.say, self.told = say, {}

    def check(self, found, now):
        for metres, minutes, inc in found:
            if inc["tipo"] == "Obras con corte" and minutes > 15:
                continue
            first = ("ruta", inc["id"])
            near = ("cerca", inc["id"])
            if first not in self.told:
                self.told[first] = now
                if minutes > 4:
                    km = max(1, round(metres / 1000))
                    self.say(f"{said(inc)} en tu ruta: llegarás en unos {max(1, round(minutes))} minutos, a {km} kilómetros.")
                    continue
            if minutes <= 3.5 and near not in self.told:
                self.told[near] = now
                self.say(f"{said(inc)} en unos {max(1, round(minutes))} minutos. Ve reduciendo.")


# ---------- the model's tool («¿vamos a pillar retención yendo del Supercharger a casa?») ----------
_home = {"at": 0.0, "pos": None}


def home_position(now=None):
    """The driver's home: the saved place where most of the drives in the last 30 days end (Tessie). Cached a day."""
    now = time.time() if now is None else now
    if _home["pos"] and now - _home["at"] < 86400:
        return _home["pos"]
    from collections import Counter
    from app.prex_commands import _request
    t = int(now)
    drives = _request("GET", "/drives", params={"from": t - 30 * 86400, "to": t}).get("results", [])
    named = [d for d in drives if d.get("ending_saved_location") and d.get("ending_latitude") is not None]
    if not named:
        return None
    top = Counter(d["ending_saved_location"] for d in named).most_common(1)[0][0]
    d = next(d for d in reversed(named) if d["ending_saved_location"] == top)
    _home.update(at=now, pos=(float(d["ending_latitude"]), float(d["ending_longitude"])))
    return _home["pos"]


def resolve_place(name, near=None):
    """(lat, lon) of a place said by name: «casa» is home; anything else through our Nominatim."""
    import unicodedata
    plain = unicodedata.normalize("NFKD", str(name).lower()).encode("ascii", "ignore").decode()
    if re.search(r"\b(?:casa|home)\b", plain):
        return home_position()
    from app.prex_places import _nominatim_get
    params = {"q": name, "format": "json", "limit": 1, "countrycodes": prex_zona.paises()}
    if near:
        params.update(viewbox=f"{near[1] - 1},{near[0] + 1},{near[1] + 1},{near[0] - 1}", bounded=0)
    try:
        rows = _nominatim_get(params).json()
    except (requests.RequestException, ValueError):
        return None
    return (float(rows[0]["lat"]), float(rows[0]["lon"])) if rows else None


def car_position():
    try:
        from app.prex_salpicadero import FUSION
        c = FUSION.foto().get("campos", {})
        if c.get("lat") and c["lat"].get("age", 1e9) < 120 and c.get("lon"):
            return (c["lat"]["v"], c["lon"]["v"])
    except Exception:
        logger.debug("Tráfico: sin posición del OBD", exc_info=True)   # opcional: sigue sin ello
    pos = _route.get("pos")
    if pos:
        return tuple(pos[:2])
    try:   # Without the OBD data, the car's last position from Tessie (cached state, does not wake it)
        from app.prex_commands import _request
        ds = _request("GET", "/state", params={"use_cache": "true"}).get("drive_state") or {}
        if ds.get("latitude") is not None:
            return (float(ds["latitude"]), float(ds["longitude"]))
    except Exception:
        logger.debug("Tráfico: sin posición de Tessie", exc_info=True)   # opcional: sigue sin ello
    return None


def _road_key(x):
    return re.sub(r"[^a-z0-9]", "", str(x or "").lower())


def road_sentence(rows, road, pos=None):
    """Everything Trànsit has on one road («¿hay atasco en la AP-7?»), grouped by direction and town."""
    from app.prex_avisos_ruta import distance_m
    want = _road_key(road)
    on = [x for x in rows if _road_key(x["carretera"]) == want and x["tipo"] != "Obras con corte"]
    if not on:
        return f"Trànsit no da retenciones ni incidencias en la {road.upper()} ahora mismo."
    if not pos:
        return grouped([(None, inc) for inc in on], max_roads=4)
    d = lambda inc: min(distance_m(*pos, *p) for p in inc["puntos"])
    return grouped(sorted(((d(inc), inc) for inc in on), key=lambda x: x[0]), max_roads=4)


def get_traffic(hasta=None, desde=None, carretera=None):
    """Read only. Without a destination: the route set in the car and what is near. With one: the incidents on the way
    from desde (or the car) to hasta, in your direction, with the minutes to reach them. carretera: one road."""
    if carretera and not prex_zona.CATALUNA:
        return {"frase": prex_zona.SIN_TRAFICO}
    if carretera:
        return {"frase": road_sentence(incidents(), carretera, car_position())}
    if not hasta:
        return {"frase": answer(car_position())}
    start = resolve_place(desde, car_position()) if desde else car_position()
    if not start:
        return {"frase": f"No sé dónde está {desde}." if desde else "No sé dónde está el coche ahora mismo."}
    dest = resolve_place(hasta, start)
    if not dest:
        return {"frase": f"No encuentro {hasta} en el mapa."}
    geo = route_geometry(start, dest)
    if not geo:
        return {"frase": "No he podido calcular la ruta ahora mismo."}
    km, mins = geo[1][-1] / 1000, geo[2][-1] / 60
    found = [x for x in on_route(incidents(), geo) if x[2]["tipo"] != "Obras con corte" or x[1] <= 15][:4]
    head = f"El camino son {round(km)} kilómetros, unos {max(1, round(mins))} minutos sin tráfico"
    if not found and not prex_zona.CATALUNA:
        return {"frase": f"{head}. {prex_zona.SIN_TRAFICO}"}
    if not found:
        return {"frase": head + ", y Trànsit no da retenciones ni incidencias en tu sentido."}
    spots = {}   # several incidents at the same place: one mention («retención y vehículo detenido en la AP-7…»)
    for _, m, inc in found:
        g = spots.setdefault((inc["carretera"], inc.get("hacia"), inc["pueblo"]), {"m": m, "kinds": [], "inc": inc})
        g["kinds"].append(inc["tipo"])
    def one(g):
        kinds = list(dict.fromkeys(g["kinds"]))
        what = kinds[0] if len(kinds) == 1 else ", ".join(kinds[:-1]) + " y " + kinds[-1].lower()
        return f"{what[0].upper()}{what[1:]}{said(dict(g['inc'], tipo=''))[0:]}, a unos {max(1, round(g['m']))} minutos"
    said_ = "; ".join(one(g) for g in spots.values())
    return {"frase": head + ". En tu sentido: " + said_ + "."}
