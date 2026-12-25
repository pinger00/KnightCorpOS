"""PREX speaks first, now and then, about the place it is passing (a fiesta in the next town, a usual restaurant at meal
time).

Two kinds, both from real data, never made up:
- Fiestas: the Generalitat's open cultural agenda (analisi.transparenciacatalunya.cat, rhpv-yr4f), only festes, fires,
  carnavals, gegants and Christmas fairs. One that repeats every year (the Candelera: 2024, 2025) but is not published
  yet is announced as «suele ser…» with the real dates of past years. Only dates go out of home: no position is sent.
- Sitios: where the driver's drives end (Tessie, a year), named from OpenStreetMap; only places to eat or have fun
  (a mall, a restaurant, IKEA), never schools, clinics or homes. Near one at meal time, when it has been a while.

Rare on purpose: each encounter is a coin toss (PROB_*), at most one initiative every PAUSA_S and DIA_MAX a day, a
fiesta once, a place once in SITIO_REPITE_S; only with a voicebox listening, the conversation quiet for CHARLA_S and
no other warning just said. The sentence is written by the model in the voice of each profile (PREX, KITT, KARR).
"""
import json
import logging
import os
import random
import re
import threading
import time
import unicodedata
from datetime import date, datetime, timedelta
from pathlib import Path

import requests

from app import prex_zona
from app.prex_casa import casa

logger = logging.getLogger("app.main")
DATA = Path(__file__).resolve().parents[2] / "server-data" / "iniciativas"
AGENDA_URL = "https://analisi.transparenciacatalunya.cat/resource/rhpv-yr4f.json"
CATEGORIAS = ("festes", "fires-i-mercats", "carnavals", "gegants")
AGENDA_DIAS = 9             # First mention: about a week before, or while it is on
AVISO_MIN_DIAS = 3          # a yearly guess is never first said closer than this
RECUERDO_DIAS = (1, 2)      # then a reminder in the trip greeting, a day or two before
FIESTA_RADIO_M = 3000
SITIO_RADIO_M = 4000
SITIO_MIN_VISITAS = 4
SITIO_MIN_DIAS = 30         # «hace tiempo»: at least this, and 1.5 times his usual gap
SITIO_REPITE_S = 14 * 86400
PROB_FIESTA = 0.5
PROB_SITIO = 0.4
PAUSA_S = 45 * 60
DIA_MAX = 3
CHARLA_S = 45
COMIDA = ((13, 0, 15, 30), (20, 0, 22, 30))
# OpenStreetMap kinds worth suggesting at meal time; schools, pharmacies or clinics near a stop are never named.
SITIO_TIPOS = {"mall": 0, "furniture": 1, "department_store": 2, "food_court": 3, "restaurant": 4, "fast_food": 5,
               "cafe": 6, "ice_cream": 7, "cinema": 8}
# How close to where he parked each kind must be: a mall has a big car park, a restaurant must be right there.
SITIO_RADIO_TIPO = {"mall": 250, "furniture": 200, "department_store": 200, "cinema": 150}
SITIO_RADIO_OTROS = 60
SITIO_RUTINA_DIAS = 14      # he goes every few days (home, family, the kids' sport): a routine, not a plan

_lock = threading.Lock()
_estado = {"ultima": 0.0, "hoy": None, "n_hoy": 0, "charla": 0.0, "vistos": set()}


def _plano(texto):
    t = unicodedata.normalize("NFD", str(texto or "").lower())
    return " ".join(re.findall(r"[a-z0-9]+", "".join(c for c in t if unicodedata.category(c) != "Mn")))


def _distancia(lat1, lon1, lat2, lon2):
    from app.prex_avisos_ruta import distance_m
    return distance_m(lat1, lon1, lat2, lon2)


def _leer(nombre, defecto):
    try:
        return json.loads((DATA / nombre).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return defecto


def _guardar(nombre, valor):
    DATA.mkdir(parents=True, exist_ok=True)
    tmp = DATA / (nombre + ".tmp")
    tmp.write_text(json.dumps(valor, ensure_ascii=False, indent=1), encoding="utf-8")
    tmp.replace(DATA / nombre)


def conversacion(now=None):
    """Called on every question: an initiative never cuts into a conversation."""
    _estado["charla"] = time.time() if now is None else now


# ---------- fiestas ----------
def _agenda(where, limite=5000):
    r = requests.get(AGENDA_URL, params={
        "$select": "codi,denominaci,descripcio,data_inici,data_fi,municipi,latitud,longitud,tags_categor_es",
        "$where": where, "$limit": limite}, timeout=60)
    r.raise_for_status()
    return r.json()


def _interesa(row):
    tags = row.get("tags_categor_es") or ""
    if any(f"categories/{c}" in tags for c in CATEGORIAS):
        return True
    return "categories/nadal" in tags and re.search(r"\b(fira|mercat|mercadet)\b", _plano(row.get("denominaci")))


def _fiesta(row):
    try:
        lat, lon = float(row["latitud"]), float(row["longitud"])
    except (KeyError, TypeError, ValueError):
        return None
    pueblo = _pueblo((row.get("municipi") or "").rsplit("/", 1)[-1])
    return {"id": row.get("codi") or row.get("denominaci"), "nombre": row.get("denominaci", "").strip(),
            "pueblo": pueblo, "lat": lat, "lon": lon, "desde": (row.get("data_inici") or "")[:10],
            "hasta": (row.get("data_fi") or "")[:10], "texto": re.sub(r"\s+", " ", row.get("descripcio") or "")[:400]}


def _pueblo(slug):
    """«santa-coloma-de-queralt» -> «Santa Coloma de Queralt», «la-seu-d-urgell» -> «La Seu d'Urgell»."""
    palabras = slug.split("-")
    out = []
    for i, w in enumerate(palabras):
        if i and w in {"de", "del", "la", "les", "el", "els", "i", "dels"}:
            out.append(w)
        elif i and w in {"d", "l"}:
            out.append(w + "'")
        else:
            out.append(w.capitalize())
    return " ".join(out).replace("' ", "'")


def _clave_anual(nombre):
    """«CLXXIV Fira de la Candelera de Santa Coloma de Queralt» and «Fira de la Candelera de Santa Coloma de Queralt» are the same fair."""
    palabras = [w for w in _plano(nombre).split() if not re.fullmatch(r"[ivxlcdm]+|\d+|edicio|a|e", w)]
    return " ".join(palabras)


def actualizar_fiestas(hoy=None):
    """Upcoming fiestas (published) plus the yearly ones that are not published yet, from three years of agenda."""
    hoy = hoy or date.today()
    if not prex_zona.CATALUNA:   # the open agenda only covers Catalonia: elsewhere nothing is offered (nor made up)
        _guardar("fiestas.json", {"dia": hoy.isoformat(), "fiestas": []})
        return []
    fin = hoy + timedelta(days=40)
    proximas = [f for f in (_fiesta(r) for r in _agenda(
        f"data_fi >= '{hoy}' AND data_inici <= '{fin}'") if _interesa(r)) if f]
    previas = {}
    for r in _agenda(f"data_inici >= '{hoy.year - 3}-01-01' AND data_inici < '{hoy}'", 50000):
        f = _fiesta(r) if _interesa(r) else None
        if f and f["desde"]:
            previas.setdefault((_clave_anual(f["nombre"]), f["pueblo"]), []).append(f)
    publicadas = {(_clave_anual(f["nombre"]), f["pueblo"]) for f in proximas}
    for clave, veces in previas.items():
        anos = sorted({v["desde"][:4] for v in veces})
        if len(anos) < 2 or clave in publicadas:
            continue
        ultima = max(veces, key=lambda v: v["desde"])
        try:
            d = date.fromisoformat(ultima["desde"]).replace(year=hoy.year)
        except ValueError:
            continue
        if d < hoy:
            d = d.replace(year=hoy.year + 1)
        if d <= fin:
            proximas.append(dict(ultima, id="anual:" + "|".join(clave), prevista=d.isoformat(),
                                 anteriores=sorted({v["desde"] for v in veces})[-3:], desde="", hasta=""))
    _guardar("fiestas.json", {"dia": hoy.isoformat(), "fiestas": proximas})
    logger.info("Iniciativas: %d fiestas y ferias en los próximos días", len(proximas))
    return proximas


def fiesta_cerca(lat, lon, fiestas, hoy=None):
    hoy = hoy or date.today()
    cerca = []
    for f in fiestas:
        cuando = f.get("prevista") or f.get("desde")
        try:
            empieza = date.fromisoformat(cuando)
            acaba = date.fromisoformat(f["hasta"]) if f.get("hasta") else empieza
        except (TypeError, ValueError):
            continue
        if f.get("prevista"):
            # Only a guess («suele ser…»): said while it is still some days away, never on the day itself.
            if not AVISO_MIN_DIAS <= (empieza - hoy).days <= AGENDA_DIAS:
                continue
        elif acaba < hoy or (empieza - hoy).days > AGENDA_DIAS or (acaba - empieza).days > 20:
            continue   # a month-long exhibition is not «this weekend»
        if _distancia(lat, lon, f["lat"], f["lon"]) <= FIESTA_RADIO_M:
            cerca.append(f)
    return min(cerca, key=lambda f: f.get("prevista") or f.get("desde")) if cerca else None


def recordatorio(fiestas, dichos, hoy=None):
    """A fiesta already mentioned that starts in one or two days and has not been recalled yet."""
    hoy = hoy or date.today()
    for f in sorted(fiestas, key=lambda f: f.get("prevista") or f.get("desde") or ""):
        try:
            faltan = (date.fromisoformat(f.get("prevista") or f.get("desde")) - hoy).days
        except (TypeError, ValueError):
            continue
        if faltan in RECUERDO_DIAS and f"fiesta:{f['id']}" in dichos and f"recuerdo:{f['id']}" not in dichos:
            return dict(f, faltan=faltan)
    return None


def frase_recuerdo(f, perfil):
    cuando = "mañana" if f["faltan"] == 1 else "pasado mañana"
    suele = "suele empezar" if f.get("prevista") else "empieza"
    return {"prex": f"Por cierto, {cuando} {suele} {f['nombre']}, en {f['pueblo']}, por si te interesa.",
            "kitt": casa(f"Te lo recuerdo, %CONDUCTOR%: {cuando} {suele} {f['nombre']}, en {f['pueblo']}. Por si te apetece."),
            "karr": f"{cuando.capitalize()} {suele} {f['nombre']}, en {f['pueblo']}. Tú verás si te interesa."}[perfil]


# ---------- sitios ----------
def actualizar_sitios(drives=None, overpass=None, now=None):
    """Destinations with SITIO_MIN_VISITAS visits in a year, named after the best place to eat or have fun there."""
    now = time.time() if now is None else now
    if drives is None:
        from app.prex_places import _request
        drives = _request("GET", "/drives", params={"from": int(now - 365 * 86400), "to": int(now),
                                                    "limit": 5000}).get("results", [])
    if overpass is None:
        from app.prex_places import _overpass
        overpass = lambda q: _overpass(q, 6, mirrors=False)
    grupos = []
    for d in drives:
        la, lo, t = d.get("ending_latitude"), d.get("ending_longitude"), d.get("ended_at")
        if la is None or lo is None or not t:
            continue
        for g in grupos:
            if _distancia(la, lo, g["lat"], g["lon"]) < 150:
                g["visitas"].append(t)
                break
        else:
            grupos.append({"lat": la, "lon": lo, "visitas": [t]})
    sitios = []
    for g in grupos:
        if len(g["visitas"]) < SITIO_MIN_VISITAS:
            continue
        q = (f'[out:json][timeout:6];nwr(around:260,{g["lat"]},{g["lon"]})[name]'
             '[~"^(shop|amenity)$"~"^(mall|food_court|restaurant|fast_food|furniture|cafe|ice_cream|department_store|cinema|charging_station)$"];'
             'out tags center 20;')
        try:
            elementos = overpass(q)
        except Exception:
            continue
        candidatos = []
        for e in elementos:
            tags = e.get("tags", {})
            tipo = tags.get("shop") or tags.get("amenity")
            centro = e.get("center") or e
            if tipo == "charging_station" and "supercharger" in _plano(tags.get("name")):
                candidatos = []   # he stopped to charge, not to eat
                break
            if tipo not in SITIO_TIPOS or centro.get("lat") is None or not tags.get("name"):
                continue
            lejos = _distancia(g["lat"], g["lon"], centro["lat"], centro["lon"])
            if lejos <= SITIO_RADIO_TIPO.get(tipo, SITIO_RADIO_OTROS):
                # A known brand right where he parked (IKEA at 98 m) beats a small shop next to it.
                candidatos.append((SITIO_TIPOS[tipo], 0 if tags.get("brand") else 1, lejos, tags["name"], tipo))
        if not candidatos:
            continue
        mejores = sorted(candidatos)
        visitas = sorted(set(g["visitas"]))
        huecos = sorted(b - a for a, b in zip(visitas, visitas[1:]) if b - a > 3600)
        if huecos and huecos[len(huecos) // 2] < SITIO_RUTINA_DIAS * 86400:
            continue
        sitios.append({"nombre": mejores[0][3], "tipo": mejores[0][4], "lat": g["lat"], "lon": g["lon"],
                       "visitas": len(visitas), "ultima": visitas[-1],
                       "hueco_dias": round(huecos[len(huecos) // 2] / 86400) if huecos else None})
    _guardar("sitios.json", {"at": now, "sitios": sitios})
    logger.info("Iniciativas: %d sitios habituales con nombre", len(sitios))
    return sitios


def sitio_cerca(lat, lon, sitios, now):
    hora = datetime.fromtimestamp(now)
    minutos = hora.hour * 60 + hora.minute
    if not any(h1 * 60 + m1 <= minutos <= h2 * 60 + m2 for h1, m1, h2, m2 in COMIDA):
        return None
    for s in sorted(sitios, key=lambda s: _distancia(lat, lon, s["lat"], s["lon"])):
        if _distancia(lat, lon, s["lat"], s["lon"]) > SITIO_RADIO_M:
            break
        dias = (now - s["ultima"]) / 86400
        if dias >= max(SITIO_MIN_DIAS, 1.5 * (s.get("hueco_dias") or 0)):
            return dict(s, dias=round(dias))
    return None


# ---------- what is said ----------
def hechos(tipo, cosa, now=None):
    """The facts the model may use, nothing else."""
    now = time.time() if now is None else now
    hoy = date.fromtimestamp(now)
    if tipo == "fiesta":
        if cosa.get("prevista"):
            cuando = ("no está publicada aún; otros años fue el " + ", el ".join(cosa["anteriores"])
                      + f" (este año, por esas fechas: hacia el {cosa['prevista']})")
        else:
            cuando = f"del {cosa['desde']} al {cosa['hasta']}" if cosa["hasta"] != cosa["desde"] else f"el {cosa['desde']}"
        return (f"Pasáis por {cosa['pueblo']}. Hoy es {hoy.isoformat()} ({hoy.strftime('%A')}). Allí hay «{cosa['nombre']}», "
                f"{cuando}. Lo que dice la agenda: {cosa['texto'] or '(sin descripción)'}")
    return (casa(f"Pasáis cerca de {cosa['nombre']} ({cosa['tipo']}). Es la hora de "
            f"{'comer' if datetime.fromtimestamp(now).hour < 18 else 'cenar'}. %CONDUCTOR% ha ido {cosa['visitas']} veces este año y la última "
            f"fue hace {cosa['dias']} días."))


_ORDEN = {
    "fiesta": ("Coméntalo tú por tu cuenta, en una o dos frases cortas y con tu carácter: el pueblo, qué es, cuándo "
               "y una pincelada de lo que dice la agenda. Si no está publicada, di «suele ser…» con las fechas reales. "
               "Sin preguntas de relleno."),
    "sitio": ("Propónselo tú por tu cuenta, en una o dos frases cortas y con tu carácter: que hace tiempo que no vais "
              "y si le apetece parar a comer allí. Acaba con esa pregunta concreta de sí o no."),
}


def frases(tipo, cosa, completar=None, now=None):
    """{"prex": …, "kitt": …, "karr": …} written by the model; None if it fails (nothing is said then)."""
    if completar is None:
        from app.prex_realtime import _lmstudio_completion as completar
    from app.prex_config import personality_story
    out = {}
    for perfil in ("prex", "kitt", "karr"):
        mensajes = [{"role": "system", "content": personality_story(perfil, "es", include_lore=False)},
                    {"role": "user", "content": casa("INICIATIVA (nadie te ha preguntado; hablas tú, al volante va %CONDUCTOR%).\n"
                     f"HECHOS (usa solo estos, no inventes nada más): {hechos(tipo, cosa, now)}\n{_ORDEN[tipo]}"
                     " Como mucho 35 palabras.")}]
        try:
            mensaje, _ = completar(mensajes, max_tokens=160, temperature=0.7)
        except Exception:
            logger.exception("Iniciativa: el modelo no pudo escribir la frase")
            return None
        texto = re.sub(r"\s+", " ", (mensaje or {}).get("content") or "").strip().strip('"«»')
        if not texto or len(texto) > 400:
            return None
        out[perfil] = texto
    return out


# ---------- when ----------
class Vigia:
    """Called every few seconds by the warning loop; returns {"prex","kitt","karr"} texts or None."""

    def __init__(self, rng=None):
        self.rng = rng or random.Random()
        self.fiestas = _leer("fiestas.json", {}).get("fiestas", [])
        self.sitios = _leer("sitios.json", {}).get("sitios", [])
        dichos = _leer("dichos.json", {})
        self.dichos = {k: float(v) for k, v in dichos.items()}
        self.encuentros = set()   # (kind, id) already tossed this run: one coin per encounter

    def _decir(self, clave, now):
        self.dichos[clave] = now
        _guardar("dichos.json", self.dichos)
        with _lock:
            _estado["ultima"] = now
            _estado["n_hoy"] += 1

    def candidato(self, lat, lon, speed, now):
        with _lock:
            hoy = date.fromtimestamp(now).isoformat()
            if _estado["hoy"] != hoy:
                _estado["hoy"], _estado["n_hoy"] = hoy, 0
            if (now - _estado["ultima"] < PAUSA_S or _estado["n_hoy"] >= DIA_MAX
                    or now - _estado["charla"] < CHARLA_S):
                return None
        if speed is None or speed < 15 or speed > 125:
            return None   # parked, in a jam or fast on the motorway: not now
        f = fiesta_cerca(lat, lon, self.fiestas, date.fromtimestamp(now))
        if f and ("fiesta", f["id"]) not in self.encuentros and ("fiesta:" + str(f["id"])) not in self.dichos:
            self.encuentros.add(("fiesta", f["id"]))
            if self.rng.random() < PROB_FIESTA:
                return "fiesta", f, "fiesta:" + str(f["id"])
        s = sitio_cerca(lat, lon, self.sitios, now)
        clave = "sitio:" + (s["nombre"] if s else "")
        if s and ("sitio", s["nombre"], date.fromtimestamp(now)) not in self.encuentros \
                and now - self.dichos.get(clave, 0) >= SITIO_REPITE_S:
            self.encuentros.add(("sitio", s["nombre"], date.fromtimestamp(now)))
            if self.rng.random() < PROB_SITIO:
                return "sitio", s, clave
        return None

    def tick(self, campos, now=None, completar=None):
        now = time.time() if now is None else now
        lat, lon = campos.get("lat") or {}, campos.get("lon") or {}
        if lat.get("v") is None or lon.get("v") is None or lat.get("age", 1e9) > 10:
            return None
        sp = campos.get("speedShown") or campos.get("speed") or {}
        c = self.candidato(lat["v"], lon["v"], sp.get("v") if sp.get("age", 1e9) <= 10 else None, now)
        if not c:
            return None
        tipo, cosa, clave = c
        textos = frases(tipo, cosa, completar, now)
        if textos:
            self._decir(clave, now)
            logger.info("Iniciativa (%s): %s", tipo, textos.get("prex"))
        return textos


def refrescar_en_segundo_plano(vigia):
    """Fiestas once a day, places once a week; failures keep yesterday's lists."""
    def bucle():
        while True:
            try:
                if _leer("fiestas.json", {}).get("dia") != date.today().isoformat():
                    vigia.fiestas = actualizar_fiestas()
            except Exception:
                logger.warning("Iniciativas: no se pudo leer la agenda", exc_info=True)
            try:
                if os.getenv("TESSIE_API_KEY") and time.time() - _leer("viajes.json", {}).get("at", 0) > 86400:
                    actualizar_viajes()
            except Exception:
                logger.warning("Iniciativas: no se pudieron leer los viajes", exc_info=True)
            try:
                if os.getenv("TESSIE_API_KEY") and time.time() - _leer("sitios.json", {}).get("at", 0) > 7 * 86400:
                    vigia.sitios = actualizar_sitios()
            except Exception:
                logger.warning("Iniciativas: no se pudieron sacar los sitios", exc_info=True)
            time.sleep(3600)
    threading.Thread(target=bucle, daemon=True, name="prex-iniciativas").start()


# ---------- greeting at the start of a trip ----------
# The guess comes only from the driver's own drives, and a «sí» sends the exact coordinates where the car parked those
# times: never a name looked up on a map. The phrase names the street and town so a wrong guess is heard at once.
DESTINO_DIAS = 120
PASO_S = 180                 # a new drive within 3 min of the last one is the same trip
NOMBRE_M = 70
NOMBRE_AMENITY = {"school", "college", "university", "kindergarten", "fuel", "charging_station", "car_repair",
                  "restaurant", "fast_food", "cafe", "hospital", "marketplace", "cinema", "theatre"}
NOMBRE_SHOP = {"mall", "supermarket", "department_store", "furniture", "doityourself", "car", "car_repair", "tyres"}
NOMBRE_LEISURE = {"sports_centre", "stadium", "fitness_centre", "swimming_pool"}
DESTINO_SALIDA_M = 400       # trips that started here
DESTINO_HORA_MIN = 90        # at about this time of day
DESTINO_MIN_VECES = 3
# High threshold on purpose: back-tested with real drives, at 0.6 the guess was wrong as often as right; at 0.9 it
# guesses seldom and well. A wrong «¿vamos a X?» is worse than asking «¿a dónde vamos?».
DESTINO_MIN_PARTE = 0.9


def actualizar_viajes(drives=None, now=None, overpass=None):
    now = time.time() if now is None else now
    if drives is None:
        from app.prex_places import _request
        drives = _request("GET", "/drives", params={"from": int(now - DESTINO_DIAS * 86400), "to": int(now),
                                                    "limit": 5000}).get("results", [])
    drives = sorted((d for d in drives if None not in (d.get("starting_latitude"), d.get("ending_latitude"), d.get("started_at"))),
                    key=lambda d: d["started_at"])
    # A street corner can look like a usual place when the next drive always starts the same minute: the car just split
    # the trip on the way to another place. Such an end is a pass, not a destination: the two pieces are joined into one
    # trip.
    unidos = []
    for d in drives:
        previo = unidos[-1] if unidos else None
        if previo and d.get("started_at", 0) - (previo.get("ended_at") or previo["started_at"]) <= PASO_S:
            unidos[-1] = dict(previo, ending_latitude=d["ending_latitude"], ending_longitude=d["ending_longitude"],
                              ending_location=d.get("ending_location"), ending_saved_location=d.get("ending_saved_location"),
                              ended_at=d.get("ended_at"))
        else:
            unidos.append(d)
    viajes = [{"s": [d["starting_latitude"], d["starting_longitude"]], "e": [d["ending_latitude"], d["ending_longitude"]],
               "t": d["started_at"], "dir": d.get("ending_location") or "", "guardado": d.get("ending_saved_location")}
              for d in unidos]
    _guardar("viajes.json", {"at": now, "viajes": viajes, "nombres": nombrar_paradas(viajes, overpass)})
    return viajes


def nombrar_paradas(viajes, overpass=None):
    """What the stop is: a street and number says nothing. The nearest named school, shop, workshop… within NOMBRE_M;
    the street stays only as the last resort."""
    if overpass is None:
        from app.prex_places import _overpass
        overpass = lambda q: _overpass(q, 6, mirrors=False)
    paradas = []
    for v in viajes:
        if not any(_distancia(*v["e"], *p) < 150 for p in paradas):
            if sum(_distancia(*v["e"], *w["e"]) < 150 for w in viajes) >= 2:
                paradas.append(v["e"])
    nombres = []
    for la, lo in paradas:
        try:
            elementos = overpass(f'[out:json][timeout:6];nwr(around:{NOMBRE_M},{la},{lo})[name]'
                                 '[~"^(amenity|shop|leisure)$"~"."];out tags center 20;')
        except Exception:
            continue
        mejor = None
        for e in elementos:
            t, c = e.get("tags", {}), e.get("center") or e
            if t.get("highway") or t.get("public_transport") or c.get("lat") is None:
                continue   # a bus stop named after the school is not the school
            # Only what anyone would recognise at once: no long institutional names, no pharmacy next to the
            # parking spot.
            if not (t.get("shop") in NOMBRE_SHOP or t.get("amenity") in NOMBRE_AMENITY or t.get("leisure") in NOMBRE_LEISURE):
                continue
            d = _distancia(la, lo, c["lat"], c["lon"])
            if t.get("amenity") in ("restaurant", "fast_food", "cafe") and d > 30:
                continue   # «Bar Los Pajaritos» 50 m from a family's door is not where he goes
            if mejor is None or d < mejor[0]:
                mejor = (d, t["name"])
        if mejor:
            nombres.append({"lat": la, "lon": lo, "nombre": mejor[1]})
    return nombres


def _calle(direccion):
    """«Camí De Can Roca 11, 43400 Montblanc, Barcelona, Spain» -> «Camí de Can Roca 11, en Montblanc»."""
    partes = [p.strip() for p in direccion.split(",")]
    calle = re.sub(r"\b(De|Del|La|Les|El|Els|D'|L')\b", lambda m: m[1].lower(), partes[0]) if partes else ""
    pueblo = re.sub(r"^\d{5}\s*", "", partes[1]) if len(partes) > 1 else ""
    return f"{calle}, en {pueblo}" if calle and pueblo else calle


def _casa(viajes):
    """Where most trips end."""
    grupos = []
    for v in viajes:
        for g in grupos:
            if _distancia(*v["e"], *g["c"]) < 200:
                g["n"] += 1
                break
        else:
            grupos.append({"c": v["e"], "n": 1})
    return max(grupos, key=lambda g: g["n"])["c"] if grupos else None


def destino_probable(lat, lon, now, viajes, sitios=(), lugares=None, nombres_osm=None):
    """{"nombre", "coords"} when most trips from here at this time went to one place, else None."""
    ahora = datetime.fromtimestamp(now)
    laborable = ahora.weekday() < 5
    minutos = ahora.hour * 60 + ahora.minute
    parecidos = []
    for v in viajes:
        t = datetime.fromtimestamp(v["t"])
        diff = abs(t.hour * 60 + t.minute - minutos)
        if (now - v["t"] <= DESTINO_DIAS * 86400 and (t.weekday() < 5) == laborable and min(diff, 1440 - diff) <= DESTINO_HORA_MIN
                and _distancia(lat, lon, *v["s"]) <= DESTINO_SALIDA_M and _distancia(lat, lon, *v["e"]) > DESTINO_SALIDA_M):
            parecidos.append(v)
    if len(parecidos) < DESTINO_MIN_VECES:
        return None
    grupos = []
    for v in parecidos:
        for g in grupos:
            if _distancia(*v["e"], *g[0]["e"]) < 150:
                g.append(v)
                break
        else:
            grupos.append([v])
    mejor = max(grupos, key=len)
    if len(mejor) < DESTINO_MIN_VECES or len(mejor) / len(parecidos) < DESTINO_MIN_PARTE:
        return None
    # The newest of those trips: where he really parked last time.
    ultimo = max(mejor, key=lambda v: v["t"])
    la, lo = ultimo["e"]
    casa = _casa(viajes)
    if casa and _distancia(la, lo, *casa) < 200:
        nombre = "casa"
    else:
        nombre = None
        for clave, l in (lugares or {}).items():
            try:
                pla, plo = (float(x) for x in str(l.get("destino", "")).split(","))
            except ValueError:
                continue
            if _distancia(la, lo, pla, plo) < 150:
                nombre = l.get("nombre") or clave
        for s in sitios:
            if not nombre and _distancia(la, lo, s["lat"], s["lon"]) < 150:
                nombre = s["nombre"]
        for n in nombres_osm or []:
            if not nombre and _distancia(la, lo, n["lat"], n["lon"]) < 150:
                nombre = n["nombre"]
        nombre = nombre or _calle(ultimo["dir"]) or None
    if not nombre:
        return None
    return {"nombre": nombre, "coords": f"{la:.6f},{lo:.6f}", "veces": len(mejor), "de": len(parecidos)}


def a_lugar(nombre):
    """«a» + name, with «al» for «el …» («al parking de Vic», not «a el parking»)."""
    return "al " + nombre[3:] if nombre.lower().startswith("el ") else "a " + nombre


def _hola(now):
    h = datetime.fromtimestamp(now).hour
    return "Buenos días" if 6 <= h < 14 else "Buenas tardes" if h < 21 else "Buenas noches"


def textos_saludo(destino, now, ruta=None):
    hola = _hola(now)
    if ruta:
        r = ruta
        return {"prex": casa(f"{hola}, %CONDUCTOR%. Rumbo {a_lugar(r)}."), "kitt": casa(f"{hola}, %CONDUCTOR%. Veo que vamos {a_lugar(r)}. Todo en orden."),
                "karr": f"En marcha. Rumbo {a_lugar(r)}, como has decidido."}
    if destino:
        d = a_lugar(destino["nombre"])
        return {"prex": casa(f"{hola}, %CONDUCTOR%. ¿Vamos {d}?"),
                "kitt": casa(f"{hola}, %CONDUCTOR%. ¿Nos dirigimos {d}, como de costumbre?"),
                "karr": f"Otra vez en marcha. ¿{d[0].upper() + d[1:]}, supongo?"}
    return {"prex": casa(f"{hola}, %CONDUCTOR%. ¿A dónde vamos?"), "kitt": casa(f"{hola}, %CONDUCTOR%. ¿A dónde nos dirigimos hoy?"),
            "karr": "En marcha. ¿A dónde vamos?"}


class VigiaSaludo:
    """Once per trip, when the car wakes for a drive (CAN back after a pause) and the driver has buckled up."""

    def __init__(self):
        self.can_visto = None
        self.inicio = None
        self.hecho = False

    def tick(self, foto, now=None, ruta=None, lugares=None):
        """-> {"textos": {...}, "oferta": {...} or None} or None. ruta: the car's own navigation destination, if any."""
        from app.prex_ofertas import VIAJE_GAP_S, _fresco
        now = time.time() if now is None else now
        campos = foto.get("campos", {})
        can = foto.get("fuentes", {}).get("can") or {}
        if can.get("ok"):
            if self.can_visto is None or now - self.can_visto > VIAJE_GAP_S:
                self.inicio, self.hecho = now, False
            self.can_visto = now
        if self.inicio is None or self.hecho or now - self.inicio > 300 or not can.get("ok"):
            return None
        if not _fresco(campos, "beltDriver", 10):
            return None
        self.hecho = True
        lat, lon = _fresco(campos, "lat", 30), _fresco(campos, "lon", 30)
        destino = None
        if not ruta and lat is not None and lon is not None:
            guardado = _leer("viajes.json", {})
            destino = destino_probable(lat, lon, now, guardado.get("viajes", []),
                                       _leer("sitios.json", {}).get("sitios", []), lugares, guardado.get("nombres"))
        textos = textos_saludo(destino, now, ruta)
        dichos = {k: float(v) for k, v in _leer("dichos.json", {}).items()}
        f = recordatorio(_leer("fiestas.json", {}).get("fiestas", []), dichos, date.fromtimestamp(now))
        if f:
            textos = {p: t + " " + frase_recuerdo(f, p) for p, t in textos.items()}
            dichos[f"recuerdo:{f['id']}"] = now
            _guardar("dichos.json", dichos)
        logger.info("Saludo de inicio: %s (destino probable: %s)", textos["prex"], destino)
        oferta = ({"tipo": "destino", "nombre": destino["nombre"], "coords": destino["coords"]} if destino
                  else None if ruta else {"tipo": "destino"})
        return {"textos": textos, "oferta": oferta}


def sitios_conocidos(viajes, sitios=(), lugares=None, min_visitas=2, nombres_osm=None):
    """Every place his trips ended at least twice, with a name he would recognise and where he really parked."""
    grupos = []
    for v in sorted(viajes, key=lambda v: v["t"]):
        for g in grupos:
            if _distancia(*v["e"], *g["e"]) < 150:
                g.update(e=v["e"], dir=v["dir"], n=g["n"] + 1)   # keep the newest point
                break
        else:
            grupos.append({"e": v["e"], "dir": v["dir"], "n": 1})
    casa = _casa(viajes)
    out = []
    for g in grupos:
        if g["n"] < min_visitas:
            continue
        la, lo = g["e"]
        nombres = []
        if casa and _distancia(la, lo, *casa) < 200:
            nombres.append("casa")
        for clave, l in (lugares or {}).items():
            try:
                pla, plo = (float(x) for x in str(l.get("destino", "")).split(","))
            except ValueError:
                continue
            if _distancia(la, lo, pla, plo) < 150:
                nombres.append(l.get("nombre") or clave)
        nombres += [s["nombre"] for s in sitios if _distancia(la, lo, s["lat"], s["lon"]) < 150]
        nombres += [n["nombre"] for n in (nombres_osm or []) if _distancia(la, lo, n["lat"], n["lon"]) < 150]
        calle = _calle(g["dir"])
        out.append({"nombre": nombres[0] if nombres else calle, "otros": nombres[1:], "calle": calle,
                    "coords": f"{la:.6f},{lo:.6f}", "visitas": g["n"]})
    # The year's usual places (Parc Central: 12 visits, but one in the last 120 days).
    for s in sitios:
        if not any(_distancia(s["lat"], s["lon"], *(float(x) for x in c["coords"].split(","))) < 150 for c in out):
            out.append({"nombre": s["nombre"], "otros": [], "calle": "", "coords": f"{s['lat']:.6f},{s['lon']:.6f}",
                        "visitas": s["visitas"]})
    return out


_VACIAS = {"a", "al", "la", "el", "de", "del", "en", "vamos", "voy", "llevame", "lleva", "me", "pon", "ponme", "rumbo",
           "hacia", "por", "favor", casa("%conductor%"), "prex", "kitt", "karr", "nos", "vemos", "ir", "quiero", "carrer", "cami",
           "avinguda", "calle", "camino", "avenida", "sant", "santa", "les", "els", "i", "y", "d", "l"}


def buscar_conocido(texto, conocidos):
    """«a Vic», «al cine», «a casa» -> the most visited known place whose name, street or town has those words.
    None if nothing matches or the words are too vague."""
    palabras = [w for w in _plano(texto).split() if w not in _VACIAS and len(w) > 2 or w == "casa"]
    if not palabras:
        return None
    mejores = []
    for c in conocidos:
        nombre = _plano(" ".join([c["nombre"], c["calle"]] + c["otros"]))
        # «instituto» finds «Institut», «talleres» finds «Taller»: compare the first letters of long words.
        if all(re.search(rf"\b{re.escape(w[:6] if len(w) > 6 else w)}", nombre) for w in palabras):
            mejores.append(c)
    return max(mejores, key=lambda c: c["visitas"]) if mejores else None
