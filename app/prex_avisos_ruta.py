"""Road warnings (and Guardian's serious findings) spoken by the voicebox.

Legal in Spain: no radar *detector* is involved, only known positions (like Ooono or Waze).
- Fixed radars: the Servei Català de Trànsit's official list (transit.gencat.cat radars.txt: road, km, limit,
  UTM ETRS89 31N), downloaded once a week.
- Average-speed sections: OpenStreetMap relations enforcement=average_speed, from our own Overpass.
- The road's limit: maxspeed of the way the car is on, from our own Overpass.
The car's position comes from the dashboard fusion (the car's own GPS on the chassis CAN, 0x3D8/0x2F8, via the
panda; any later source with the same field names works too). Without a fresh position nothing is said.

Few and useful (no alerts that add nothing): one warning per radar per 15 min; speeding only when clearly over (>8 % + 2 km/h) for
4 s, at most every 90 s. The voicebox fetches the queue (GET /api/avisos) and says each warning in a gap of the conversation.
"""
import json
import logging
import math
import os
import re
import threading
import time
from pathlib import Path

import requests

from app.prex_mapas import propio
from app import prex_zona

logger = logging.getLogger("app.main")
DATA = Path(__file__).resolve().parents[2] / "server-data" / "radares"
SCT_URL = "https://transit.gencat.cat/web/.content/documents/seguretat_viaria/radars.txt"
REFRESH_S = 7 * 86400
FRESH_S = 5.0            # a position older than this says nothing
RADAR_REPEAT_S = 900
SPEED_REPEAT_S = 90
SPEED_HOLD_S = 4.0

_lock = threading.Lock()
_queue = []              # [(id, t, text or {perfil: text}, oferta or None)]
_next_id = 1
_last_poll = {"at": 0.0}   # when a voicebox last asked: someone is there to hear a warning


# ---------- warning queue (read by the voicebox) ----------
def announce(text, now=None, oferta=None):
    """Text: one sentence, or {"prex": …, "kitt": …, "karr": …} said in the voicebox's profile. oferta: a question
    PREX asks (prex_ofertas); it becomes pending only for the profile that hears it."""
    global _next_id
    now = time.time() if now is None else now
    with _lock:
        _queue.append((_next_id, now, text, oferta))
        _next_id += 1
        del _queue[:-20]
    logger.info("Aviso de ruta: %s", text if isinstance(text, str) else text.get("prex"))


def listener_present(now=None, within=10.0):
    now = time.time() if now is None else now
    return now - _last_poll["at"] <= within


def pending(since_id, now=None, max_age=60.0, perfil="prex"):
    """Warnings after `since_id` that are still worth saying (a minute old at most), worded for `perfil`. A question
    (oferta) is registered as pending for that profile only."""
    now = time.time() if now is None else now
    _last_poll["at"] = now
    out = []
    with _lock:
        items = [(i, x, o) for i, t, x, o in _queue if i > since_id and now - t <= max_age]
    for i, x, o in items:
        texto = x if isinstance(x, str) else (x.get(perfil) or x.get("prex"))
        item = {"id": i, "texto": texto}
        from app import prex_reciente
        prex_reciente.anotar_aviso(perfil, texto, i, now)
        if o:
            from app import prex_ofertas
            prex_ofertas.ofrecer(perfil, o, now)
            item["pregunta"] = True
        out.append(item)
    return out


# ---------- geometry ----------
def utm31_to_latlon(x, y):
    """ETRS89/UTM zone 31N to latitude, longitude (degrees). ETRS89 equals WGS84 within centimetres here."""
    a, f, k0 = 6378137.0, 1 / 298.257222101, 0.9996
    e2 = f * (2 - f)
    ep2 = e2 / (1 - e2)
    x, m = x - 500000.0, y / k0
    mu = m / (a * (1 - e2 / 4 - 3 * e2 ** 2 / 64 - 5 * e2 ** 3 / 256))
    e1 = (1 - math.sqrt(1 - e2)) / (1 + math.sqrt(1 - e2))
    p = (mu + (3 * e1 / 2 - 27 * e1 ** 3 / 32) * math.sin(2 * mu) + (21 * e1 ** 2 / 16 - 55 * e1 ** 4 / 32) * math.sin(4 * mu)
         + (151 * e1 ** 3 / 96) * math.sin(6 * mu) + (1097 * e1 ** 4 / 512) * math.sin(8 * mu))
    n = a / math.sqrt(1 - e2 * math.sin(p) ** 2)
    t, c = math.tan(p) ** 2, ep2 * math.cos(p) ** 2
    r = a * (1 - e2) / (1 - e2 * math.sin(p) ** 2) ** 1.5
    d = x / (n * k0)
    lat = p - (n * math.tan(p) / r) * (d ** 2 / 2 - (5 + 3 * t + 10 * c - 4 * c ** 2 - 9 * ep2) * d ** 4 / 24
                                       + (61 + 90 * t + 298 * c + 45 * t ** 2 - 252 * ep2 - 3 * c ** 2) * d ** 6 / 720)
    lon = (d - (1 + 2 * t + c) * d ** 3 / 6 + (5 - 2 * c + 28 * t - 3 * c ** 2 + 8 * ep2 + 24 * t ** 2) * d ** 5 / 120) / math.cos(p)
    return math.degrees(lat), 3.0 + math.degrees(lon)


def distance_m(lat1, lon1, lat2, lon2):
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


def bearing(lat1, lon1, lat2, lon2):
    p1, p2, dl = math.radians(lat1), math.radians(lat2), math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def seg_distance_m(lat, lon, a, b):
    """Distance from the car to the segment a-b (local flat approximation, fine for tens of metres)."""
    k = math.cos(math.radians(lat)) * 111320.0
    ax, ay = (a["lon"] - lon) * k, (a["lat"] - lat) * 110540.0
    bx, by = (b["lon"] - lon) * k, (b["lat"] - lat) * 110540.0
    dx, dy = bx - ax, by - ay
    t = 0.0 if dx == dy == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / (dx * dx + dy * dy)))
    return math.hypot(ax + t * dx, ay + t * dy)


def angle_diff(a, b):
    return abs((a - b + 180) % 360 - 180)


# ---------- radar list ----------
def parse_sct(text):
    """Rows of the SCT file: «Via PK Velocitat X Y» (decimal comma in PK)."""
    out = []
    for line in text.splitlines():
        parts = line.split()
        if len(parts) < 5 or not re.fullmatch(r"\d{2,3}", parts[-3]):
            continue
        try:
            x, y = float(parts[-2].replace(",", ".")), float(parts[-1].replace(",", "."))
        except ValueError:
            continue
        lat, lon = utm31_to_latlon(x, y)
        out.append({"via": " ".join(parts[:-4]), "pk": parts[-4].replace(",", "."), "limite": int(parts[-3]),
                    "lat": round(lat, 6), "lon": round(lon, 6), "tipo": "fijo"})
    return out


def _cached(name, fetch):
    """JSON list kept in server-data/radares and refreshed weekly; the old copy is used if the refresh fails."""
    path = DATA / name
    try:
        fresh = time.time() - path.stat().st_mtime < REFRESH_S
        if fresh:
            return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        pass
    try:
        rows = fetch()
        if rows:
            DATA.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(rows, ensure_ascii=False), encoding="utf-8")
            return rows
    except Exception as exc:
        logger.warning("Radares: no se pudo actualizar %s (%s)", name, exc)
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return []


_sct_check = {"at": 0.0}


def fixed_radars():
    """The SCT list, checked once a day: a HEAD request compares the file's Last-Modified with the one kept
    (there is none) and only a change downloads it again."""
    if not prex_zona.CATALUNA:
        return osm_radars()
    path, stamp = DATA / "sct-fijos.json", DATA / "sct-last-modified.txt"
    if time.time() - _sct_check["at"] > 86400 and path.exists():
        _sct_check["at"] = time.time()
        try:
            remote = requests.head(SCT_URL, timeout=10, allow_redirects=True).headers.get("Last-Modified", "")
            local = stamp.read_text().strip() if stamp.exists() else ""
            if remote and remote != local:
                rows = parse_sct(requests.get(SCT_URL, timeout=20).text)
                if rows:
                    path.write_text(json.dumps(rows, ensure_ascii=False), encoding="utf-8")
                    stamp.write_text(remote)
                    logger.info("Radares: lista del SCT nueva (%s), %d radares", remote, len(rows))
        except requests.RequestException as exc:
            logger.info("Radares: no se pudo comprobar la lista del SCT (%s)", type(exc).__name__)
    return _cached("sct-fijos.json", lambda: parse_sct(requests.get(SCT_URL, timeout=20).text))


def osm_radars():
    """Fixed radars of the home's area from OpenStreetMap, refreshed weekly (areas without an official open list)."""
    areas = prex_zona.areas_overpass()
    if not areas:
        return []

    def fetch():
        from app.prex_places import _overpass
        out = []
        for e in _overpass(f"[out:json][timeout:60];{areas}node(area.c)[highway=speed_camera];out body qt;", 60, mirrors=False):
            tags = e.get("tags", {})
            lim = re.match(r"\d+", tags.get("maxspeed", ""))
            out.append({"via": tags.get("ref") or tags.get("name") or "", "limite": int(lim[0]) if lim else None,
                        "lat": e["lat"], "lon": e["lon"], "tipo": "fijo"})
        return out
    return _cached(f"osm-fijos-{re.sub('[^a-z0-9-]', '', prex_zona.ZONA['id'])}.json", fetch)


def section_starts():
    """Start device of every average-speed section of the home's area (OSM enforcement=average_speed)."""
    areas = 'area["name"="Catalunya"]["admin_level"="4"]->.c;' if prex_zona.CATALUNA else prex_zona.areas_overpass()
    if not areas:
        return []

    def fetch():
        from app.prex_places import _overpass
        q = (f'[out:json][timeout:60];{areas}'
             'relation(area.c)["enforcement"="average_speed"];out body;>;out skel qt;')
        els = _overpass(q, 60, mirrors=False)
        nodes = {e["id"]: e for e in els if e.get("type") == "node"}
        out = []
        for rel in (e for e in els if e.get("type") == "relation"):
            start = next((m["ref"] for m in rel.get("members", []) if m.get("type") == "node"
                          and m.get("role") in ("from", "device")), None)
            if start in nodes:
                tags = rel.get("tags", {})
                lim = re.match(r"\d+", tags.get("maxspeed", ""))
                out.append({"via": tags.get("name") or tags.get("ref") or "", "limite": int(lim[0]) if lim else None,
                            "lat": nodes[start]["lat"], "lon": nodes[start]["lon"], "tipo": "tramo"})
        return out
    return _cached("osm-tramos.json" if prex_zona.CATALUNA
                   else f"osm-tramos-{re.sub('[^a-z0-9-]', '', prex_zona.ZONA['id'])}.json", fetch)


# ---------- the road's limit ----------
_limit_cache = {"at": 0.0, "pos": None, "value": None}


def road_limit(lat, lon, heading, now=None):
    """maxspeed (km/h) of the way under the car whose direction matches the heading; None if unknown.
    Asked to our own Overpass at most every 3 s or 40 m."""
    now = time.time() if now is None else now
    c = _limit_cache
    # Without maps of our own the public server answers: far fewer questions, it is shared by everyone.
    every_s, every_m = (3, 40) if propio("OVERPASS") else (20, 250)
    if c["pos"] and now - c["at"] < every_s and distance_m(lat, lon, *c["pos"]) < every_m:
        return c["value"]
    from app.prex_places import _overpass
    q = f'[out:json][timeout:3];way(around:20,{lat},{lon})[highway][maxspeed];out tags geom;'
    try:
        ways = _overpass(q, 3, mirrors=False)
    except Exception:
        return c["value"] if c["pos"] and now - c["at"] < 30 else None
    best = None
    for w in ways:
        lim = re.match(r"\d+", w.get("tags", {}).get("maxspeed", ""))
        g = w.get("geometry") or []
        if not lim or len(g) < 2:
            continue
        # the segment nearest to the car, and how well its direction matches (either way unless oneway)
        seg = min(zip(g, g[1:]), key=lambda s: seg_distance_m(lat, lon, s[0], s[1]))
        b = bearing(seg[0]["lat"], seg[0]["lon"], seg[1]["lat"], seg[1]["lon"])
        diff = angle_diff(b, heading) if w["tags"].get("oneway") == "yes" else min(angle_diff(b, heading), angle_diff(b + 180, heading))
        # The nearest aligned way, not the best aligned: a parallel slip road with another limit (replay:
        # «Límite 80, vas a 118» on the motorway) is usually a few metres further away.
        dist = seg_distance_m(lat, lon, seg[0], seg[1])
        if diff <= 35 and (best is None or dist < best[0]):
            best = (dist, int(lim[0]))
    c.update(at=now, pos=(lat, lon), value=best[1] if best else None)
    return c["value"]


# ---------- the watcher ----------
class Watcher:
    def __init__(self, snapshot, radars, limit=road_limit, say=announce, clock=time.time, incidents=lambda: []):
        self.snapshot, self.radars, self.limit, self.say, self.clock = snapshot, radars, limit, say, clock
        self.incidents = incidents   # Trànsit's incidents (prex_trafico), said once when they are ahead
        self.told = {}          # radar key -> time said
        self.over_since = None
        self.last_speed_warn = 0.0

    def tick(self):
        now = self.clock()
        f = self.snapshot()
        def v(k, max_age=FRESH_S):
            x = f.get(k)
            return x["v"] if isinstance(x, dict) and x.get("age", 1e9) <= max_age else None
        lat, lon, heading = v("lat"), v("lon"), v("heading")
        speed = v("speed", 3) or v("speedShown", 3) or v("gpsSpeed")
        if lat is None or lon is None or heading is None or not speed or speed < 15:
            self.over_since = None
            return
        # Radars ahead: within ~25 s of driving (400-1200 m), in front of the car (±30°).
        reach = max(400.0, min(1200.0, speed / 3.6 * 25))
        for r in self.radars():
            d = distance_m(lat, lon, r["lat"], r["lon"])
            if d > reach or d < 30 or angle_diff(bearing(lat, lon, r["lat"], r["lon"]), heading) > 30:
                continue
            if r.get("rumbo") is not None and angle_diff(r["rumbo"], heading) > RADAR_SAME_WAY_DEG:
                continue   # it watches the other carriageway
            key = (round(r["lat"], 4), round(r["lon"], 4))
            if now - self.told.get(key, -1e9) < RADAR_REPEAT_S:
                continue
            self.told[key] = now
            dist = int(round(d / 100.0) * 100) or 100
            what = "Inicio de tramo controlado" if r.get("tipo") == "tramo" else "Radar fijo"
            lim = f", límite {r['limite']}" if r.get("limite") else ""
            self.say(f"{what} a {dist} metros{lim}.")
        # Queues, accidents, closures ahead: within ~2.5 min of driving (1.5-5 km), once per 30 min each.
        from app.prex_trafico import ahead, said
        for d, inc in ahead(self.incidents(), lat, lon, heading, max(1500.0, min(5000.0, speed / 3.6 * 150))):
            key = ("inc", inc["id"])
            if now - self.told.get(key, -1e9) >= 1800:
                self.told[key] = now
                self.say(said(inc, d) + ".")
        # Speeding against the road's limit.
        limit = self.limit(lat, lon, heading)
        if limit and speed > limit * 1.08 + 2:
            self.over_since = self.over_since or now
            if now - self.over_since >= SPEED_HOLD_S and now - self.last_speed_warn >= SPEED_REPEAT_S:
                self.last_speed_warn = now
                self.say(f"Límite {limit}, vas a {int(round(speed))}.")
        else:
            self.over_since = None


def _all_radars():
    return fixed_radars() + section_starts()


# ---------- which direction a radar watches ----------
# The SCT list has no direction. A radar standing on one carriageway of a dual road (OSM oneway way) watches that
# way's direction; on a two-way road, or halfway between both carriageways, it stays None and is said either way.
SENTIDOS = DATA / "sentidos.json"
RADAR_SAME_WAY_DEG = 60.0
_ROADS = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|motorway_link|trunk_link|primary_link"


def radar_key(r):
    return f"{r['lat']:.5f},{r['lon']:.5f}"


def radar_direction(lat, lon, ways):
    """Bearing of travel watched by a radar at lat, lon given the OSM ways around it; None when it can't be told."""
    cand = []
    for w in ways:
        g, tags = w.get("geometry") or [], w.get("tags", {})
        if len(g) < 2:
            continue
        seg = min(zip(g, g[1:]), key=lambda sg: seg_distance_m(lat, lon, sg[0], sg[1]))
        b = bearing(seg[0]["lat"], seg[0]["lon"], seg[1]["lat"], seg[1]["lon"])
        if tags.get("oneway") == "-1":
            b = (b + 180) % 360
        one_way = tags.get("oneway") in ("yes", "-1") or tags.get("highway") == "motorway"
        cand.append((seg_distance_m(lat, lon, seg[0], seg[1]), b, one_way))
    if not cand:
        return None
    cand.sort()
    d0, b0, one_way = cand[0]
    if not one_way:
        return None
    other = [d for d, b, ow in cand[1:] if ow and angle_diff(b, b0) > 150]
    if other and other[0] - d0 < 4.0:     # halfway between both carriageways
        return None
    return round(b0, 1)


def load_directions():
    try:
        return json.loads(SENTIDOS.read_text())
    except (OSError, ValueError):
        return {}


def fill_directions(radars, overpass=None, pause=0.2):
    """Works out (once) the direction of every radar not yet in sentidos.json; failed lookups are retried later."""
    if overpass is None:
        from app.prex_places import _overpass as overpass
    known = load_directions()
    missing = [r for r in radars if radar_key(r) not in known]
    for r in missing:
        q = f'[out:json][timeout:10];way(around:40,{r["lat"]},{r["lon"]})[highway~"^({_ROADS})$"];out tags geom;'
        try:
            known[radar_key(r)] = radar_direction(r["lat"], r["lon"], overpass(q, 10, mirrors=False))
        except Exception:
            continue
        time.sleep(pause)
    if missing:
        try:
            DATA.mkdir(parents=True, exist_ok=True)
            SENTIDOS.write_text(json.dumps(known))
        except OSError as exc:
            logger.warning("Radares: no se pudo guardar el sentido (%s)", exc)
        logger.info("Radares: sentido conocido en %d de %d", sum(v is not None for v in known.values()), len(known))
    return known


def start():
    """Background watcher, once a second. Off with PREX_AVISOS_RUTA=false."""
    if os.getenv("PREX_AVISOS_RUTA", "true").lower() in ("0", "false", "no"):
        return
    from app.prex_salpicadero import FUSION
    cache = {"at": 0.0, "rows": []}

    def radars():
        if time.time() - cache["at"] > 3600:   # hourly re-read; the SCT check inside is daily
            rows, dirs = _all_radars(), load_directions()
            cache.update(at=time.time(), rows=[dict(r, rumbo=dirs.get(radar_key(r))) for r in rows])
            if any(radar_key(r) not in dirs for r in rows):
                def fill():
                    try:
                        known = fill_directions(rows)   # failed lookups wait for the next hourly re-read
                        cache["rows"] = [dict(r, rumbo=known.get(radar_key(r))) for r in rows]
                    except Exception:
                        logger.exception("Radares: fallo al calcular el sentido")
                threading.Thread(target=fill, daemon=True, name="prex-radares-sentido").start()
        return cache["rows"]

    from app import prex_trafico
    watcher = Watcher(lambda: FUSION.foto().get("campos", {}), radars, incidents=prex_trafico.incidents)
    guardian_at = [0.0]
    from app import prex_ofertas
    from app.prex_salpicadero import dashboard_data
    vigia = prex_ofertas.VigiaAsiento()
    vigia_at = [0.0]
    from app import prex_puerto_carga
    puerto = prex_puerto_carga.VigiaPuerto()
    route_prev = {"value": None}
    route_watch = prex_trafico.RouteWatch(announce)
    from app import prex_iniciativas
    iniciativa = prex_iniciativas.Vigia()
    prex_iniciativas.refrescar_en_segundo_plano(iniciativa)
    iniciativa_at, iniciativa_ocupada = [0.0], threading.Event()
    saludo_inicio = prex_iniciativas.VigiaSaludo()

    def _lugares():
        from app.prex_places import saved_places
        try:
            return saved_places()
        except Exception:
            return {}

    def pensar_iniciativa(foto):
        try:
            textos = iniciativa.tick(foto.get("campos", {}))
            if textos and listener_present():
                announce(textos)
        except Exception:
            logger.exception("Iniciativa: fallo")
        finally:
            iniciativa_ocupada.clear()

    def loop():
        while True:
            try:
                watcher.tick()
            except Exception:
                logger.exception("Avisos de ruta: fallo en una vuelta")
            # The charge port left open: checked when the driver buckles up; Tessie is refreshed (at most once a
            # minute, dashboard_data) only while it waits for a reading.
            try:
                if puerto.necesita_tessie:
                    dashboard_data(ligero=True)
                aviso = puerto.tick(FUSION.foto())
                if aviso and listener_present():
                    announce(aviso)
            except Exception:
                logger.exception("Puerto de carga: fallo")
            # The trip greeting: «Buenos días. ¿Vamos a X?», once, when the driver buckles up; before the seat offer.
            if listener_present():
                try:
                    foto = FUSION.foto()
                    ruta = None
                    if saludo_inicio.inicio and not saludo_inicio.hecho:
                        r = prex_trafico.car_route()
                        ruta = r.get("destino") if r else None
                    s = saludo_inicio.tick(foto, ruta=ruta, lugares=_lugares())
                    if s:
                        announce(s["textos"], oferta=s["oferta"])
                except Exception:
                    logger.exception("Saludo de inicio: fallo")
            # The seat offer: every 5 s while someone listens; Tessie (cabin, seats) refreshed at most once a minute
            # while an offer is still possible on this trip. It waits while the greeting's question is open.
            if time.time() - vigia_at[0] >= 5 and listener_present() and not prex_ofertas.alguna_viva():
                vigia_at[0] = time.time()
                try:
                    if vigia.inicio and not vigia.ofrecido and time.time() - vigia.inicio <= prex_ofertas.OFERTA_PLAZO_S:
                        dashboard_data(ligero=True)
                    o = vigia.tick(FUSION.foto())
                    if o:
                        announce(o.pop("textos"), oferta=o)
                except Exception:
                    logger.exception("Oferta del asiento: fallo")
            # PREX's own initiative: a fiesta in the town it passes, a usual place at meal time. Rare by design; never
            # within two minutes of another warning; the model writes it in a thread so the loop never waits.
            with _lock:
                ultimo_aviso = _queue[-1][1] if _queue else 0.0
            if (time.time() - iniciativa_at[0] >= 5 and listener_present() and not iniciativa_ocupada.is_set()
                    and time.time() - ultimo_aviso >= 120):
                iniciativa_at[0] = time.time()
                iniciativa_ocupada.set()
                threading.Thread(target=pensar_iniciativa, args=(FUSION.foto(),), daemon=True,
                                 name="prex-iniciativa-frase").start()
            # Guardian speaks on its own too: only what it already deems serious for driving
            # (prex_realtime._pending_safety_notice: tyres, red findings, damage the driver reported; once
            # per 12 h), and only while a voicebox is listening, so a warning is never marked as said to an
            # empty page.
            if time.time() - guardian_at[0] >= 60 and listener_present():
                guardian_at[0] = time.time()
                # The car's own route (Tessie cache): said when the traffic delay jumps by 5 min or more.
                try:
                    r, prev = prex_trafico.car_route(), route_prev["value"]
                    if r and prev and r["destino"] == prev["destino"] and r["retraso"] - prev["retraso"] >= 5:
                        announce(f"El tráfico empeora en tu ruta. {prex_trafico.route_said(r)}")
                    route_prev["value"] = r
                    # Incidents on the route itself (OSRM path from the car to the navigation's destination).
                    c = FUSION.foto().get("campos", {})
                    pos = ((c["lat"]["v"], c["lon"]["v"]) if c.get("lat") and c["lat"].get("age", 1e9) < 30 and c.get("lon")
                           else (prex_trafico._route.get("pos") or (None, None))[:2])
                    if r and r.get("destino_pos") and pos[0] is not None:
                        geo = prex_trafico.route_geometry(pos, r["destino_pos"])
                        if geo:
                            route_watch.check(prex_trafico.on_route(prex_trafico.incidents(), geo, r["minutos"]), time.time())
                except Exception:
                    logger.exception("Tráfico: fallo al mirar la ruta")
                try:
                    from app.prex_realtime import _pending_safety_notice
                    notice = _pending_safety_notice()
                    if notice:
                        announce(notice)
                except Exception:
                    logger.exception("Avisos de Guardian: fallo al consultar")
            time.sleep(1.0)
    threading.Thread(target=loop, daemon=True, name="prex-avisos-ruta").start()


def register_routes(app):
    from flask import jsonify, request

    @app.get("/api/avisos")
    def get_avisos():
        try:
            since = int(request.args.get("desde", "0"))
        except ValueError:
            since = 0
        from app.prex_realtime import _local_voice_profile
        items = pending(since, perfil=_local_voice_profile(request.args.get("perfil", "prex")))
        from app import prex_idiomas
        idioma = prex_idiomas.codigo(request.args.get("idioma"))
        items = [{**it, "texto": prex_idiomas.salida(it["texto"], idioma)} for it in items] if idioma != "es" else items
        if items:
            # What PREX is about to say can come back through the microphone: the echo filter must know it.
            from app.prex_realtime import _remember_spoken
            for it in items:
                _remember_spoken(it["texto"])
        return jsonify({"avisos": items})
