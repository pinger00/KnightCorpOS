"""Where the car is, in words a driver would use, plus internet and nearby-place search.

- describe_location(): Tessie's address and saved place, the nearest named place from
  OpenStreetMap («junto al restaurante X», «en el taller Y») and since when it is parked.
- search_web(query): a free search (DuckDuckGo HTML, no key); returns a few titles and snippets.
- search_places(query): named places near the car (OpenStreetMap Nominatim).

Small local models get lost with raw pages or JSON, so every function returns a short Spanish
«frase» ready to speak plus the few fields behind it. The car's coordinates go to OpenStreetMap
for these lookups (never stored there by us); nothing else leaves the PC.
"""
import html
import logging
import math
import re
import unicodedata
from datetime import datetime

import json
import os
import threading
from pathlib import Path

import requests

from app.prex_mapas import propio
from app import prex_zona

from app.prex_commands import TessieError, _request
from app.prex_casa import casa

USER_AGENT = "PREX/2.0 (asistente personal; uso privado)"
TIMEOUT = 5
KINDS = {
    "car_repair": "taller", "restaurant": "restaurante", "cafe": "cafetería", "bar": "bar",
    "fast_food": "comida rápida", "fuel": "gasolinera", "charging_station": "punto de carga",
    "supermarket": "supermercado", "parking": "aparcamiento", "hotel": "hotel",
    "pharmacy": "farmacia", "hospital": "hospital", "school": "escuela", "bank": "banco",
    "car_wash": "túnel de lavado", "car": "concesionario", "mall": "centro comercial",
    "bakery": "panadería", "pub": "pub", "ice_cream": "heladería", "clinic": "clínica",
}


OVERPASS = ("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter")


_external_used = threading.local()


def external_allowed():
    """PREX_LUGARES_EXTERNOS=false: only our own maps; no public servers, no web. The driver may
    choose that no query about where the car is leaves home."""
    return os.getenv("PREX_LUGARES_EXTERNOS", "true").lower() != "false"


def _mark_external():
    _external_used.value = True


def _overpass(query, timeout, mirrors=True):
    """OpenStreetMap query with fallback servers (the main one answers 504 when busy)."""
    last = None
    own = propio("OVERPASS")
    if own:
        # Our own copy first (the home's own maps); the public ones back it up.
        try:
            r = requests.post(f"{own}/api/interpreter", data={"data": query}, timeout=min(timeout, 4))
            r.raise_for_status()
            return r.json().get("elements", [])
        except (requests.RequestException, ValueError) as exc:
            last = exc
    if not external_allowed():
        if last:
            raise last
        raise requests.ConnectionError("sin Overpass propio y respaldos externos desactivados")
    _mark_external()
    for i, url in enumerate(OVERPASS if mirrors else OVERPASS[:1]):
        try:
            # The main server answers in 3–5 s; the mirrors often hang: short wait for them.
            r = requests.post(url, data={"data": query}, headers={"User-Agent": USER_AGENT},
                              timeout=timeout if i == 0 else min(timeout, 5))
            r.raise_for_status()
            return r.json().get("elements", [])
        except (requests.RequestException, ValueError) as exc:
            last = exc
    raise last


def _nominatim_get(params, headers=None, timeout=TIMEOUT):
    """Search on our own Nominatim (laptop, PREX_NOMINATIM_URL) if there is one; else the public one."""
    own = propio("NOMINATIM")
    if own:
        try:
            r = requests.get(own + "/search", params=params, timeout=2)
            r.raise_for_status()
            # An empty answer may only mean our copy lacks something (it had no category phrases, so
            # «[amenity=restaurant]» came back empty): ask the public one then.
            if r.json():
                return r
        except (ValueError, requests.RequestException):
            pass
    if not external_allowed():
        if own:
            return requests.get(own + "/search", params=params, timeout=timeout)
        raise requests.ConnectionError("sin Nominatim propio y respaldos externos desactivados")
    _mark_external()
    return requests.get("https://nominatim.openstreetmap.org/search", params=params,
                        headers=headers or {"User-Agent": USER_AGENT}, timeout=timeout)


def _spoken_km(km):
    """Distance as said aloud: «0.4 km» would become «media milla» in the model's mouth."""
    km = float(km)
    if km < 1:
        return f"{max(50, round(km * 1000 / 50) * 50)} metros"
    return f"{km:.1f}".replace(".0", "").replace(".", ",") + " kilómetros"


def normalize_words(text):
    import unicodedata
    t = unicodedata.normalize("NFKD", str(text).lower()).encode("ascii", "ignore").decode()
    return re.findall(r"[a-z0-9]+", t)


def _distance_m(lat1, lon1, lat2, lon2):
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = p2 - p1, math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def nearest_place(lat, lon, radius=80):
    """Closest named shop/amenity/etc. within `radius` metres, or None."""
    query = f"""[out:json][timeout:4];
(nwr(around:{radius},{lat},{lon})[name][~"^(amenity|shop|tourism|leisure|craft|office)$"~"."];);
out center tags 30;"""
    try:
        # Only a nicety on top of the address: never hold «¿dónde estás?» for the mirrors.
        elements = _overpass(query, 4, mirrors=False)
    except (requests.RequestException, ValueError):
        return None
    best = None
    for el in elements:
        tags = el.get("tags", {})
        plat = el.get("lat", el.get("center", {}).get("lat"))
        plon = el.get("lon", el.get("center", {}).get("lon"))
        if plat is None or plon is None:
            continue
        d = _distance_m(lat, lon, plat, plon)
        kind_key = tags.get("amenity") or tags.get("shop") or tags.get("tourism") or tags.get("leisure") or ""
        candidate = {"nombre": tags["name"], "tipo": KINDS.get(kind_key, ""), "distancia_m": int(round(d))}
        if best is None or d < best["distancia_m"]:
            best = candidate
    return best


def _parked_since(lat, lon):
    """End time of the last drive, if the car is still where that drive ended."""
    try:
        data = _request("GET", "/drives", params={"limit": 1})
        drives = data.get("results", data) if isinstance(data, dict) else data
        last = drives[0]
        if _distance_m(lat, lon, last["ending_latitude"], last["ending_longitude"]) > 150:
            return None
        ended = datetime.fromtimestamp(int(last["ended_at"]))
    except (TessieError, requests.RequestException, KeyError, IndexError, TypeError, ValueError):
        return None
    now = datetime.now()
    if ended.date() == now.date():
        return f"desde las {ended:%H:%M}"
    if (now.date() - ended.date()).days == 1:
        return f"desde ayer a las {ended:%H:%M}"
    return f"desde el {ended:%d/%m} a las {ended:%H:%M}"


def describe_location():
    data = _request("GET", "/location")
    lat, lon = float(data["latitude"]), float(data["longitude"])
    address = (data.get("address") or "").strip()
    saved = (data.get("saved_location") or "").strip()
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=2) as pool:
        place_job = pool.submit(nearest_place, lat, lon)
        since_job = pool.submit(_parked_since, lat, lon)
        place, since = place_job.result(), since_job.result()
    if saved:
        where = f"en {saved}"
    elif place and place["distancia_m"] <= 25:
        where = f"en {place['tipo'] + ' ' if place['tipo'] else ''}«{place['nombre']}»"
    elif place:
        where = f"junto a {('un ' + place['tipo'] + ' llamado ') if place['tipo'] else ''}«{place['nombre']}», a unos {place['distancia_m']} m"
    else:
        where = ""
    parts = [p for p in (where, f"({address})" if address else "", f"aparcado {since}" if since else "") if p]
    return {"direccion": address, "sitio_guardado": saved or None, "cerca": place, "aparcado": since,
            "latitude": lat, "longitude": lon,
            "frase": "El coche está " + " ".join(parts) + "." if parts else "No sé describir dónde está el coche."}


def search_web(query):
    """Top results of a free web search (DuckDuckGo HTML), as short snippets."""
    query = str(query).strip()[:200]
    if not query:
        raise ValueError("búsqueda vacía")
    r = requests.post("https://html.duckduckgo.com/html/", data={"q": query, "kl": "es-es"},
                      headers={"User-Agent": "Mozilla/5.0 (X11; Linux x86_64)"}, timeout=TIMEOUT + 3)
    r.raise_for_status()
    titles = re.findall(r'class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>', r.text, re.S)
    snippets = re.findall(r'class="result__snippet"[^>]*>(.*?)</a>', r.text, re.S)
    clean = lambda s: html.unescape(re.sub(r"<[^>]+>", "", s)).strip()
    results = [{"titulo": clean(t), "resumen": clean(s)[:300], "url": u}
               for (u, t), s in zip(titles, snippets)][:5]
    if not results:
        return {"resultados": [], "frase": "No he encontrado resultados para esa búsqueda."}
    return {"resultados": results,
            "frase": "Resultados de internet (resume solo lo que digan; si no responden, dilo): "
                     + " | ".join(f"{x['titulo']}: {x['resumen']}" for x in results[:3])}


_RATING_PATTERNS = (
    re.compile(r"★\s*(\d[.,]\d)"),
    re.compile(r"\b(\d[.,]\d)\s*(?:sobre|de|/|out of)\s*5\b", re.I),
    re.compile(r"\b(?:puntuaci[oó]n|valoraci[oó]n|nota|rating)\D{0,20}(\d[.,]\d)\b", re.I),
)
_COUNT_PATTERN = re.compile(r"\b(\d{1,3}(?:[.,]\d{3})*|\d+)\s*(?:opiniones|rese[nñ]as|comentarios|valoraciones|usuarios|reviews)\b", re.I)


def place_reviews(name):
    """Ratings of one place from the web (TripAdvisor, Google listings…), each with its source.
    Local first: the map finds places; only their reputation comes from the internet."""
    name = str(name).strip()[:120]
    if not name:
        raise ValueError("sitio vacío")
    town = ""
    try:
        parts = [x.strip() for x in (_request("GET", "/location").get("address") or "").split(",")]
        town = re.sub(r"^\d{5}\s*", "", parts[1]) if len(parts) > 1 else ""
    except Exception:
        logging.getLogger(__name__).debug("Opiniones: sin pueblo actual", exc_info=True)   # opcional: sigue sin ello
    query = f"{name} {town} opiniones" if town and town.lower() not in name.lower() else f"{name} opiniones"
    results = search_web(query).get("resultados", [])
    ratings = []
    for r in results:
        text = f"{r['titulo']} {r['resumen']}"
        source = re.sub(r"^https?://(?:www\.|es\.)?([^/]+).*", r"\1", r["url"])
        score = next((float(m.group(1).replace(",", ".")) for pat in _RATING_PATTERNS for m in [pat.search(text)] if m), None)
        count = _COUNT_PATTERN.search(text)
        count = int(re.sub(r"[.,]", "", count.group(1))) if count else None
        if score is not None and not 0 < score <= 5:
            score = None
        site = source.split(".")[0]  # tripadvisor.es and tripadvisor.com.mx are one source
        if (score is not None or count) and site not in {x["fuente"].split(".")[0] for x in ratings}:
            ratings.append({"fuente": source, "nota": score, "opiniones": count})
    if not results:
        return {"puntuaciones": [], "frase": f"No he encontrado opiniones de {name}."}
    said = [f"{x['fuente']}: {str(x['nota']).replace('.', ',') + ' sobre 5' if x['nota'] else 'sin nota'}"
            f"{', ' + str(x['opiniones']) + ' opiniones' if x['opiniones'] else ''}" for x in ratings[:3]]
    comments = " | ".join(r["resumen"][:160] for r in results[:2])
    return {"puntuaciones": ratings[:5],
            "frase": (("Puntuaciones en internet: " + "; ".join(said) + ". ") if said else "No he visto puntuación en los resultados. ")
                     + "Comentarios (resume solo lo que digan): " + comments}


CHARGING_WORDS = ("recarga", "cargador", "supercargador", "supercharger", "punto de carga", "electrolinera", "cargar el coche")


def charging_stations(lat, lon, radius=15000, tesla_only=False):
    """Charging stations around the car (OpenStreetMap amenity=charging_station), nearest first."""
    tesla_filter = '[~"^(operator|brand|network|name)$"~"tesla",i]' if tesla_only else ""
    query = f"""[out:json][timeout:8];
nwr(around:{radius},{lat},{lon})[amenity=charging_station]{tesla_filter};
out center tags 80;"""
    found = []
    try:
        elements = _overpass(query, 6, mirrors=False)
    except (requests.RequestException, ValueError):
        # «Busca el CAP más cercano» waited 21 s on three dead servers: the tag search answers in
        # under a second (without operator details).
        rows = []
        for half in (0.054, 0.14):
            rows = [r for r in _category_nominatim(lat, lon, ("amenity=charging_station",), half)]
            if rows:
                break
        rows = [{**r, "nombre": r["nombre"] or "punto de recarga", "operador": "",
                 "supercargador_tesla": "tesla" in r["nombre"].lower()} for r in rows
                if not tesla_only or "tesla" in r["nombre"].lower()]
        return sorted(rows, key=lambda x: x["distancia_km"])
    for el in elements:
        tags = el.get("tags", {})
        plat = el.get("lat", el.get("center", {}).get("lat"))
        plon = el.get("lon", el.get("center", {}).get("lon"))
        if plat is None or plon is None:
            continue
        operator = tags.get("operator") or tags.get("brand") or tags.get("network") or ""
        name = tags.get("name") or operator or "punto de recarga"
        tesla = "tesla" in (operator + name).lower()
        found.append({"nombre": name, "operador": operator, "supercargador_tesla": tesla,
                      "distancia_km": round(_distance_m(lat, lon, plat, plon) / 1000, 1),
                      "latitude": plat, "longitude": plon})
    found.sort(key=lambda x: x["distancia_km"])
    return found


def tesla_superchargers(lat, lon, degrees=0.6):
    """Tesla Superchargers within ~60 km (Nominatim is far quicker than a wide Overpass query)."""
    box = f"{lon - degrees},{lat + degrees * 0.75},{lon + degrees},{lat - degrees * 0.75}"
    found = []
    for q in ("Tesla Supercharger", "Supercargador Tesla"):
        try:
            r = _nominatim_get(
                             params={"q": q, "format": "jsonv2", "limit": 10, "viewbox": box, "bounded": 1},
                             headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
            r.raise_for_status()
        except requests.RequestException:
            continue
        for item in r.json():
            key = (round(float(item["lat"]), 4), round(float(item["lon"]), 4))
            if any((round(f["latitude"], 4), round(f["longitude"], 4)) == key for f in found):
                continue
            found.append({"nombre": item.get("name") or "Supercargador Tesla", "operador": "Tesla",
                          "supercargador_tesla": True, "latitude": float(item["lat"]), "longitude": float(item["lon"]),
                          "distancia_km": round(_distance_m(lat, lon, float(item["lat"]), float(item["lon"])) / 1000, 1)})
    found.sort(key=lambda x: x["distancia_km"])
    return found


PRIMARY_CARE_WORDS = r"caps?|centros? (?:de )?(?:salud|atenci[oó]n primaria)|ambulatorios?|consultorios?"
_PRIMARY_NAME = r"^(?:CAP|EAP)\b|Atenci[oó] Prim[aà]ria|Atenci[oó]n Primaria|Ambulatori|Centro de Salud|Consultori"


def primary_care(lat, lon):
    """CAPs found by NAME: some are only a «building» or a «hospice» in the map, so a tag search never
    sees them."""
    found = []
    for radius in (6000, 15000):
        # Overpass matches bytes: «[oó]» never matched the two-byte «ó», so any letter goes there.
        overpass_name = r"^(CAP|EAP)( |$)|Atenci.{1,2} Prim.{1,2}ria|Ambulatori|Centro de Salud|Consultori"
        q = (f'[out:json][timeout:8];nwr(around:{radius},{lat},{lon})[name~"{overpass_name}",i];out center tags 300;')
        try:
            elements = _overpass(q, 8, mirrors=False)
        except (requests.RequestException, ValueError):
            elements = []
        for e in elements:
            t, c = e.get("tags", {}), e.get("center") or e
            if "lat" in c:   # a CAP may be tagged as a hospital (Reus's): the name decides
                street = " ".join(x for x in (t.get("addr:street"), t.get("addr:housenumber")) if x)
                found.append(_place_row(lat, lon, t["name"], c["lat"], c["lon"], street, t.get("addr:city", "")))
        if found:
            break
    if not found:   # no Overpass: the text search finds them by name too
        for words in ("CAP", "Centre d'Atenció Primària", "Centro de Salud"):
            try:
                found += [r for r in _category_nominatim_text(lat, lon, words, 0.14) if re.search(_PRIMARY_NAME, r["nombre"], re.I)]
            except (requests.RequestException, ValueError):
                pass
    from app.prex_map_fixes import apply as apply_fixes
    found = [f for f in apply_fixes(found, _distance_m) if f.get("tipo") != "hospital"]
    # One CAP is often mapped twice (a point and its building): within 100 m keep the richer one.
    unique = []
    for f in sorted(found, key=lambda x: (x["distancia_km"], -len(x.get("pueblo") or "") - len(x.get("direccion") or ""))):
        twin = next((u for u in unique if _distance_m(u["latitude"], u["longitude"], f["latitude"], f["longitude"]) < 100), None)
        if twin is None:
            unique.append(f)
        elif len(f.get("direccion") or "") + len(f.get("pueblo") or "") > len(twin.get("direccion") or "") + len(twin.get("pueblo") or ""):
            unique[unique.index(twin)] = f
    return unique


def _category_nominatim_text(lat, lon, words, half_deg):
    box = f"{lon - half_deg * 1.33},{lat + half_deg},{lon + half_deg * 1.33},{lat - half_deg}"
    r = _nominatim_get(params={"q": words, "format": "jsonv2", "limit": 20, "viewbox": box, "bounded": 1,
                               "addressdetails": 1, "accept-language": "es"},
                       headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
    r.raise_for_status()
    out = []
    for it in r.json():
        a = it.get("address", {})
        street = " ".join(x for x in (a.get("road"), a.get("house_number")) if x)
        out.append(_place_row(lat, lon, it.get("name") or "", float(it["lat"]), float(it["lon"]), street, _town(a)))
    return out


# «Un restaurante cerca» is a category, not a name: a text search misses places that are on the map.
# Nominatim's tag search («[amenity=restaurant]») answers in under a second; Overpass can take 4–20
# s or fail.
CATEGORY_TAGS = (
    (r"restaurantes?|sitios? para comer|donde comer", ("amenity=restaurant", "amenity=fast_food")),
    (r"bar(?:es)?|cafeter[ií]as?|caf[eé]s?|pubs?", ("amenity=bar", "amenity=cafe", "amenity=pub")),
    (r"farmacias?(?: de guardia)?", ("amenity=pharmacy",)),
    (r"hospital(?:es)?|urgencias", ("amenity=hospital",)),
    (PRIMARY_CARE_WORDS, ("primary_care",)),
    (r"gasolineras?", ("amenity=fuel",)),
    (r"supermercados?", ("shop=supermarket",)),
    (r"tiendas? de bebidas|bodegas?|licorer[ií]as?", ("shop=beverages", "shop=alcohol", "shop=wine")),
    (r"tiendas? de mascotas|tiendas? de animales", ("shop=pet",)),
    (r"miradores?|sitios? con vistas?|vistas?(?: panor[aá]micas?)?|panor[aá]micas?", ("tourism=viewpoint",)),
    (r"sitios? (?:para visitar|interesantes?)|cosas? (?:para ver|interesantes?)|visitas?|lugares? de inter[eé]s|museos?|monumentos?",
     ("tourism=attraction", "tourism=museum", "tourism=viewpoint", "historic=monument", "historic=castle")),
    (r"centros? comerciales?|grandes almacenes", ("shop=mall", "shop=department_store")),
    (r"talleres?(?: mec[aá]nicos?)?", ("shop=car_repair",)),
    (r"hoteles?", ("tourism=hotel",)),
    (r"panader[ií]as?", ("shop=bakery",)),
    (r"cajeros?(?: autom[aá]ticos?)?|bancos?", ("amenity=atm", "amenity=bank")),
    (r"helader[ií]as?", ("amenity=ice_cream",)),
    (r"lavaderos?(?: de coches)?|t[uú]nel(?:es)? de lavado", ("amenity=car_wash",)),
)
_CATEGORY_FILLER = re.compile(
    r"\b(?:busca(?:r|me)?|encuentra(?:me)?|hay|alg[uú]n[oa]?s?|un[oa]?s?|el|la|los|las|de|por|aqu[ií]|"
    r"cerca(?:no|na|nos|nas)?|pr[oó]xim[oa]s?|m[aá]s|zona|la zona|al lado|alrededor|en|esta|este|misma|mismo|calle|barrio|ahora)\b", re.I)


# Tags the phrase table still uses but mappers replaced long ago.
_MODERN_TAGS = {"amenity=gym": "leisure=fitness_centre", "building=train_station": "railway=station",
                "building=terrace": None, "railway=subway": "station=subway"}


def _category_filter(query):
    rest = _CATEGORY_FILLER.sub(" ", query.lower())
    rest = re.sub(r"[^\w\sáéíóúñü]", " ", rest).strip()
    rest = re.sub(r"\s+", " ", rest)
    words = rest.split()
    # The phrase table keeps «de» («estación de tren»): look it up on a lighter clean-up too.
    light = re.sub(r"\b(?:busca(?:r|me)?|encuentra(?:me)?|hay|alg[uú]n[oa]?s?|un[oa]?s?|el|la|los|las|"
                   r"cerca(?:no|na|nos|nas)?|pr[oó]xim[oa]s?|m[aá]s|de aqu[ií]|por aqu[ií]|aqu[ií])\b", " ", query.lower())
    light_core = " ".join(normalize_words(light))
    for n in range(len(light_core.split()), 0, -1):
        head = " ".join(light_core.split()[:n])
        tags = _osm_phrases().get(head) or _osm_phrases().get(re.sub(r"s$", "", head))
        if tags and not any(re.fullmatch(pattern, head, re.I) for pattern, _ in CATEGORY_TAGS):
            modern = [m for m in (_MODERN_TAGS.get(t, t) for t in tags) if m]
            if modern and n == len(light_core.split()):
                return tuple(dict.fromkeys(modern))
    # The whole phrase first, then shorter heads: «farmacia de guardia» → «farmacia», «bar con
    # terraza» → «bar». Generic, rather than listing every qualifier. A capitalised word left out is
    # a name («restaurante Can Pineda»): no shortening then.
    original = re.sub(r"[^\w\s]", " ", query).split()
    names_dropped = lambda n: any(w[:1].isupper() for w in original[1:]) and n < len(words)
    for n in range(len(words), 0, -1):
        if names_dropped(n):
            break
        head = " ".join(words[:n])
        for pattern, tags in CATEGORY_TAGS:
            if re.fullmatch(pattern, head, re.I):
                return tags
        # OpenStreetMap's own Spanish phrase table (~750 kinds): it must find things by itself, not
        # only those listed by hand after a failed test.
        core = " ".join(normalize_words(head))
        for candidate in (core, re.sub(r"es$", "", core), re.sub(r"s$", "", core), re.sub(r"^tiendas? de ", "", core)):
            tags = _osm_phrases().get(candidate)
            if tags:
                modern = []
                for t in tags:
                    m = _MODERN_TAGS.get(t, t)
                    if m and m not in modern:
                        modern.append(m)
                if modern:
                    return tuple(modern)
    return None


_PHRASES = None


def _osm_phrases():
    global _PHRASES
    if _PHRASES is None:
        try:
            _PHRASES = json.loads((Path(__file__).parent / "data" / "osm_frases_es.json").read_text())
        except (OSError, ValueError):
            _PHRASES = {}
    return _PHRASES


def search_by_name(lat, lon, words):
    """Places whose NAME contains the words, whatever they are tagged as (the CAP in Montblanc is
    only a «building»). Accents and endings are wildcards: Overpass matches bytes."""
    stems = [w[:-1] if len(w) > 5 else w for w in normalize_words(words) if len(w) >= 3]
    if not stems:
        return []
    # Vowels may carry an accent (alternatives work byte-wise); everything else must match, and
    # each word must start a word: «matrona» had matched «Medtronic» with vowels as wildcards.
    accents = {"a": "(a|á|à)", "e": "(e|é|è)", "i": "(i|í|ï)", "o": "(o|ó|ò)", "u": "(u|ú|ü)"}
    pattern = ".*".join("(^|[ '-])" + "".join(accents.get(ch, ch) for ch in st) for st in stems)
    found = []
    for radius in (6000, 18000):
        q = f'[out:json][timeout:8];nwr(around:{radius},{lat},{lon})[name~"{pattern}",i];out center tags 400;'
        try:
            elements = _overpass(q, 8, mirrors=False)
        except (requests.RequestException, ValueError):
            return []
        for e in elements:
            t, c = e.get("tags", {}), e.get("center") or e
            # Streets, boundaries and bus stops share names with places («C/ Sol - Camí de la Font»).
            if ("lat" in c and t.get("name") and not t.get("highway") and t.get("boundary") is None
                    and not t.get("public_transport") and t.get("railway") not in ("platform", "stop")):
                street = " ".join(x for x in (t.get("addr:street"), t.get("addr:housenumber")) if x)
                found.append({**_place_row(lat, lon, t["name"], c["lat"], c["lon"], street, t.get("addr:city", "")),
                              "horario": t.get("opening_hours")})
        if found:
            break
    return sorted(found, key=lambda x: x["distancia_km"])


def _place_row(lat, lon, name, plat, plon, street="", town=""):
    return {"nombre": name, "direccion": street, "pueblo": town,
            "distancia_km": round(_distance_m(lat, lon, plat, plon) / 1000, 1), "latitude": plat, "longitude": plon}


def _town(address):
    """«¿En qué ciudad está?»: the results only had name and distance."""
    a = address or {}
    return a.get("city") or a.get("town") or a.get("village") or a.get("municipality") or ""


def with_road(lat, lon, rows, limit=25):
    """Road distance and minutes from the car (OSRM), nearest by time first: a straight line can be
    half the real distance."""
    rows = list(rows)
    head = rows[:limit]
    if not head:
        return rows
    base = propio("OSRM")
    if not base:
        if not external_allowed():
            return rows
        base = "https://router.project-osrm.org"
        _mark_external()
    coords = ";".join([f"{lon},{lat}"] + [f"{r['longitude']},{r['latitude']}" for r in head])
    try:
        j = requests.get(f"{base}/table/v1/driving/{coords}", params={"sources": "0", "annotations": "distance,duration"},
                         headers={"User-Agent": USER_AGENT}, timeout=4).json()
        dist, dur = j["distances"][0][1:], j["durations"][0][1:]
    except (requests.RequestException, ValueError, KeyError, IndexError):
        return rows
    for r, d, t in zip(head, dist, dur):
        if d is not None and t is not None:
            r["carretera_km"], r["minutos"] = round(d / 1000, 1), max(1, round(t / 60))
    head.sort(key=lambda r: (r.get("minutos", 10**6), r["distancia_km"]))
    return head + rows[limit:]


def _distance_said(x):
    if x.get("carretera_km") is not None:
        # Minutes are OSRM's free-flow time: say so (no live traffic here).
        text = f"a {_spoken_km(x['carretera_km'])} por carretera ({x['minutos']} min sin tráfico)"
    else:
        text = f"a {_spoken_km(x['distancia_km'])} en línea recta"
    from app.prex_hours import is_open
    state = is_open(x.get("horario")) if "horario" in x else None
    return text + (", abierto ahora" if state is True else ", cerrado ahora" if state is False else "")


def _with_note(text, note):
    return text + note if note.startswith(" ") else note + text


_WANTS_OPEN = re.compile(r"\babiert[oa]s?\b|\bque (?:este|esten) abiert", re.I)


def _only_open(query, rows):
    """«Una farmacia abierta»: keep the open ones; unknown hours are said, not assumed."""
    if not _WANTS_OPEN.search(query):
        return rows, ""
    from app.prex_hours import is_open
    open_rows = [r for r in rows if is_open(r.get("horario")) is True]
    if open_rows:
        nearer_unknown = [r for r in rows if is_open(r.get("horario")) is None and r["distancia_km"] < open_rows[0]["distancia_km"]]
        if nearer_unknown:
            first = nearer_unknown[0]
            return open_rows, f" Más cerca hay {len(nearer_unknown)} sin horario en el mapa, como {first['nombre']}."
        return open_rows, ""
    return rows, "No consta ninguno abierto ahora en el mapa (horario desconocido o cerrados). "


def _said_place(x):
    where = " ".join(p for p in (f"({x['direccion']})" if x.get("direccion") else "",
                                 f"en {x['pueblo']}" if x.get("pueblo") else "") if p)
    return f"{x['nombre']}{' ' + where if where else ''} {_distance_said(x)}"


def _category_nominatim(lat, lon, tags, half_deg):
    box = f"{lon - half_deg * 1.33},{lat + half_deg},{lon + half_deg * 1.33},{lat - half_deg}"
    found = []
    for tag in tags:
        r = _nominatim_get(
                         params={"q": f"[{tag}]", "format": "jsonv2", "limit": 40, "viewbox": box, "bounded": 1,
                                 "addressdetails": 1, "accept-language": "es"},
                         headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
        r.raise_for_status()
        for it in r.json():
            a = it.get("address", {})
            street = " ".join(x for x in (a.get("road"), a.get("house_number")) if x)
            found.append(_place_row(lat, lon, it.get("name") or "", float(it["lat"]), float(it["lon"]), street, _town(a)))
    return found


def _category_overpass(lat, lon, tags, radius):
    union = "".join(f'nwr(around:{radius},{lat},{lon})[{t.split("=")[0]}="{t.split("=")[1]}"];' for t in tags)
    found = []
    for e in _overpass(f"[out:json][timeout:8];({union});out center tags;", 8):
        t = e.get("tags", {})
        c = e.get("center") or e
        if "lat" in c:
            street = " ".join(x for x in (t.get("addr:street"), t.get("addr:housenumber")) if x)
            found.append(_place_row(lat, lon, t.get("name") or t.get("brand") or "", c["lat"], c["lon"], street))
    return found


def nearby_category(lat, lon, tags):
    """Places with these tags around the car, nearest first: 2 km, then 6 km, then 18 km."""
    if tags == ("primary_care",):
        return primary_care(lat, lon)
    if tags == ("amenity=hospital",):
        return [h for h in _nearby_by_tags(lat, lon, tags) if not re.search(_PRIMARY_NAME, h["nombre"], re.I)]
    return _nearby_by_tags(lat, lon, tags)


def _nearby_by_tags(lat, lon, tags):
    try:
        found = _category_overpass_named(lat, lon, tags)
        if found:
            return found
    except (requests.RequestException, ValueError):
        pass
    return _nearby_by_tags_nominatim(lat, lon, tags)


def _category_overpass_named(lat, lon, tags):
    for radius in (6000, 18000, 30000):
        union = "".join(f'nwr(around:{radius},{lat},{lon})[{t.split("=")[0]}="{t.split("=")[1]}"];' for t in tags)
        rows = []
        for e in _overpass(f"[out:json][timeout:8];({union});out center tags 600;", 8, mirrors=False):
            t, c = e.get("tags", {}), e.get("center") or e
            name = t.get("name") or t.get("brand")
            if name and "lat" in c:
                street = " ".join(x for x in (t.get("addr:street"), t.get("addr:housenumber")) if x)
                rows.append({**_place_row(lat, lon, name, c["lat"], c["lon"], street, t.get("addr:city", "")),
                             "horario": t.get("opening_hours")})
        if len(rows) >= 3 or (rows and radius == 30000):
            return sorted(rows, key=lambda x: x["distancia_km"])
    return []


def _nearby_by_tags_nominatim(lat, lon, tags):
    for half_deg in (0.018, 0.054, 0.16):
        try:
            found = _category_nominatim(lat, lon, tags, half_deg)
        except (requests.RequestException, ValueError):
            found = _category_overpass(lat, lon, tags, int(half_deg * 111000))
        named = sorted((f for f in found if f["nombre"]), key=lambda x: x["distancia_km"])
        # At least three to choose from: the nearest one is not always the one the driver means.
        if len(named) >= 3:
            return named
    return named


def search_places(query):
    """Named places matching `query` near the car; says whether any outside service was asked."""
    _external_used.value = False
    result = _search_places(query)
    result["consulta_externa"] = bool(getattr(_external_used, "value", False))
    # The model picked «2,1 km» (straight line) from these rows over the road figures in «frase»:
    # when the road distance is known, the straight one is not handed over.
    result["sitios"] = [_for_model(x) for x in result.get("sitios") or []]
    return result


def _for_model(x):
    x = dict(x)
    if x.get("carretera_km") is not None:
        x.pop("distancia_km", None)
    else:
        x["distancia_linea_recta_km"] = x.pop("distancia_km", None)
    x.pop("horario", None) if x.get("horario") is None else None
    return x


def _fix_town(query):
    """«Taller Nou en Terraza / en traza» → «en Terrassa»: a misheard town is matched against the real
    towns around the car (generic, from the map), only when it is clearly the closest one."""
    from difflib import SequenceMatcher
    m = re.search(r"^(.*\s(?:en|de|cerca de)\s+)(.+?)\s*$", query, re.I)
    towns = nearby_town_names()
    if not m or not towns:
        return query
    said = " ".join(normalize_words(m.group(2)))
    scored = sorted(((SequenceMatcher(None, said, " ".join(normalize_words(t))).ratio(), t) for t in towns), reverse=True)
    best, town = scored[0]
    if " ".join(normalize_words(town)) == said or best < 0.7 or (len(scored) > 1 and best - scored[1][0] < 0.1):
        return query
    return m.group(1) + town


def _search_places(query):
    """Named places matching `query` near the car (about 5 km around), nearest first."""
    query = _fix_town(str(query).strip()[:120])
    if not query:
        raise ValueError("búsqueda vacía")
    loc = _request("GET", "/location")
    lat, lon = float(loc["latitude"]), float(loc["longitude"])
    if any(word in query.lower() for word in CHARGING_WORDS):
        wants_tesla = "super" in query.lower() or "tesla" in query.lower()
        if wants_tesla:
            tesla = with_road(lat, lon, tesla_superchargers(lat, lon))
            # «el Supercharger de Sant Cugat»: the one named after that town first, not the nearest by
            # road.
            plain = lambda t: unicodedata.normalize("NFKD", t.lower()).encode("ascii", "ignore").decode()
            key = re.sub(r"\b(?:tesla|supercharger|supercargador|super ?charger|charger|cargador|de|del|en|el|la|al|mas|cercano|cerca)\b",
                         " ", plain(query))
            words = re.findall(r"[a-z0-9'·-]{3,}", key)
            if words:   # most matching words first; stable, so the road order stays within a tie
                tesla.sort(key=lambda x: -sum(w in plain(x["nombre"]) for w in words))
            if tesla:
                return {"sitios": tesla[:5], "frase": "Supercargadores Tesla: " + "; ".join(
                    f"{x['nombre']} {_distance_said(x)}" for x in tesla[:3]) + "."}
        stations = with_road(lat, lon, charging_stations(lat, lon))
        if not stations:
            return {"sitios": [], "frase": "No he encontrado puntos de recarga en 15 km."}
        return {"sitios": stations[:5],
                "frase": "Puntos de recarga cerca: " + "; ".join(
                    f"{x['nombre']}{' (' + x['operador'] + ')' if x['operador'] and x['operador'] != x['nombre'] else ''}"
                    f" a {_spoken_km(x['distancia_km'])}" for x in stations[:3]) + "."}
    # «el restaurante X en Sitges» names its own place: search there (all of Spain) and keep the
    # search engine's order; otherwise look around the car and widen only if nothing turns up.
    named_place = _names_place(query)
    tag = None if named_place else _category_filter(query)
    if tag:
        try:
            found = nearby_category(lat, lon, tag)
        except (requests.RequestException, ValueError):
            found = None  # every map server busy: the text search below still answers something
        if found is not None:
            if found and re.search(r"\best[ae] (?:mism[ao] )?calle\b", query, re.I):
                # «En esta misma calle»: the ones on the car's street, or say none is.
                street = (loc.get("address") or "").split(",")[0].strip().lower()
                road = lambda f: re.sub(r"\s+\d+\w*$", "", f["direccion"]).strip().lower()
                same = [f for f in found if street and road(f) == street]
                if not same:
                    nearest = found[0]
                    return {"sitios": found[:3], "frase": f"En esta calle no hay ninguno en el mapa; el más cercano es "
                                                          f"{nearest['nombre']} a {_spoken_km(nearest['distancia_km'])}."}
                found = same
            if not found:
                return {"sitios": [], "frase": f"No he encontrado «{query}» en unos 18 km."}
            found, note = _only_open(query, found)
            found = with_road(lat, lon, found)
            return {"sitios": found[:5], "frase": _with_note("Cerca del coche: " + "; ".join(_said_place(x) for x in found[:3]) + ".", note)}
    if not named_place:
        core = _CATEGORY_FILLER.sub(" ", query.lower()).strip(" ,.")
        hits = search_by_name(lat, lon, re.sub(r"\babiert[oa]s?\b", " ", core))
        if not hits and re.search(r"\s(?:en|cerca de)\s", query, re.I):
            # «Taller Nou en traza»: a misheard town in lower case; the name alone may still match.
            hits = search_by_name(lat, lon, re.split(r"\s(?:en|cerca de)\s", query, flags=re.I)[0])
        if hits:
            hits, note = _only_open(query, hits)
            hits = with_road(lat, lon, hits)
            return {"sitios": hits[:5], "frase": _with_note("Cerca del coche: " + "; ".join(_said_place(x) for x in hits[:3]) + ".", note)}
    # «McDonald's cerca» must not be searched literally: drop the «near» words and widen step by
    # step instead.
    text = query if named_place else (re.sub(r"\b(?:busca(?:r|me)?|encuentra(?:me)?|un[oa]?|el|la|los|las|"
                                              r"m[aá]s|cerca(?:no|na|nos|nas)?|de aqu[ií]|por aqu[ií]|pr[oó]xim[oa]s?)\b",
                                              " ", query, flags=re.I).strip(" ,.") or query)
    params = {"q": text, "format": "jsonv2", "limit": 8, "accept-language": "es", "countrycodes": prex_zona.paises(),
              "addressdetails": 1}
    items = []
    for half in ((0.045, 0.16, 0.5) if not named_place else (None,)):
        if half:
            params.update({"viewbox": f"{lon - half * 1.33},{lat + half},{lon + half * 1.33},{lat - half}", "bounded": 1})
        r = _nominatim_get(params=params, headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
        r.raise_for_status()
        items = r.json()
        if items:
            break
    if not items and named_place:
        # Nominatim wants «Can Pineda, Barcelona», not «restaurante Can Pineda en Barcelona».
        m = re.match(r"\s*(?:(?:el|la|los|las|un|una)\s+)?(?:restaurante|bar|hotel|taller|tienda|cafeter[ií]a|farmacia)?\s*(.+?)\s+(?:en|de|cerca de)\s+(.+)$", query, re.I)
        if m:
            params["q"] = f"{m.group(1).strip()}, {m.group(2).strip()}"
            r = _nominatim_get(params=params,
                             headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
            r.raise_for_status()
            items = r.json()
    found = []
    for item in items:
        d = _distance_m(lat, lon, float(item["lat"]), float(item["lon"]))
        name = item.get("name") or item.get("display_name", "").split(",")[0]
        found.append({"nombre": name, "direccion": ", ".join(item.get("display_name", "").split(",")[1:3]).strip(),
                      "pueblo": _town(item.get("address")),
                      "distancia_km": round(d / 1000, 1), "latitude": float(item["lat"]), "longitude": float(item["lon"])})
    if not named_place:
        found.sort(key=lambda x: x["distancia_km"])
    else:
        # Results inside the named town first («Can Pineda, Barcelona» also matched farms elsewhere).
        town = re.split(r"\s+(?:en|de|cerca de)\s+", query)[-1].strip().lower()
        # Compare with the municipality, not the whole address: «Barcelona» is also the province.
        def municipality(it):
            a = it.get("address", {})
            return " ".join(str(a.get(k, "")) for k in ("city", "town", "village", "municipality", "suburb")).lower()
        towns = {id(f): municipality(it) for f, it in zip(found, items)}
        found = sorted((f for f in found if town in towns.get(id(f), "")), key=lambda f: f["distancia_km"])
    if not found and named_place:
        # The town may have been misheard («Taller Nou en traza» for Terrassa): try the name alone.
        name_only = re.split(r"\s+(?:en|de|cerca de)\s+", query)[0].strip()
        if name_only and name_only != query:
            hits = search_by_name(lat, lon, name_only)
            if hits:
                hits = with_road(lat, lon, hits)
                return {"sitios": hits[:5], "frase": f"No encuentro ese pueblo; con el nombre «{name_only}»: "
                        + "; ".join(_said_place(x) for x in hits[:3]) + "."}
    if not found:
        return _web_last_resort(query, loc)
    found = with_road(lat, lon, found)   # named places too: road distance, not straight line
    lead = "He encontrado: " if named_place else "Cerca del coche: "
    return {"sitios": found[:5],
            "frase": lead + "; ".join(
                _said_place(x) if x.get("pueblo") or not named_place else
                f"{x['nombre']}{' (' + x['direccion'] + ')' if x['direccion'] else ''} {_distance_said(x)}"
                for x in found[:3]) + "."}


def _names_place(query):
    """«museos en Madrid», «cerca del Hospital Carlos III»: the query says where («cerca del» was missed)."""
    return re.search(r"\b(en|de|del|cerca de|cerca del|junto a|junto al)\s+[A-ZÁÉÍÓÚÑ]", query) is not None


def _web_last_resort(query, loc):
    """Not on the map at all (a midwife, a car wash named in Catalan…): ask the web near the car's
    town and hand the model what it says, so it can name a place and search it again."""
    parts = [x.strip() for x in (loc.get("address") or "").split(",")]
    town = re.sub(r"^\d{5}\s*", "", parts[1]) if len(parts) > 1 else ""
    if _names_place(query):
        # (on the way to Madrid): «cosas que visitar en Madrid» was searched as «... madrid Zaragoza», the car's
        # town, and PREX answered about Zaragoza three times. A query that names its place keeps it.
        town = ""
    core = _CATEGORY_FILLER.sub(" ", query.lower()).strip(" ,.")
    if not external_allowed():
        return {"sitios": [], "frase": f"No he encontrado «{query}» en nuestros mapas (búsquedas externas desactivadas)."}
    _mark_external()
    try:
        web = search_web(f"{core} {town}".strip())
    except (requests.RequestException, ValueError):
        web = {"resultados": []}
    hits = web.get("resultados") or []
    if not hits:
        return {"sitios": [], "frase": f"No he encontrado «{query}» ni en el mapa ni en internet."}
    return {"sitios": [], "web": hits[:3],
            "frase": f"En el mapa no aparece «{query}». En internet, {('cerca de ' + town) if town else 'para esa búsqueda'} (resume solo lo que diga; "
                     "si nombra un sitio concreto, puedes buscarlo por su nombre): "
                     + " | ".join(f"{h['titulo']}: {h['resumen'][:160]}" for h in hits[:3])}


_town_cache = {"names": [], "at": 0.0, "busy": False}


def nearby_town_names():
    """Names of towns around the car, for Whisper's vocabulary hint. Returned from cache at once;
    refreshed in the background every hour."""
    import time as _time
    if _time.time() - _town_cache["at"] > 3600 and not _town_cache["busy"]:
        _town_cache["busy"] = True
        threading.Thread(target=_refresh_towns, daemon=True, name="prex-towns").start()
    return _town_cache["names"]


def _refresh_towns():
    import time as _time
    try:
        loc = _request("GET", "/location")
        lat, lon = float(loc["latitude"]), float(loc["longitude"])
        q = (f'[out:json][timeout:8];node(around:30000,{lat},{lon})[place~"^(city|town|village)$"][name];'
             'out tags center 300;')
        rank = {"city": 0, "town": 1, "village": 2}
        rows = []
        for e in _overpass(q, 8, mirrors=False):
            t = e.get("tags", {})
            d = _distance_m(lat, lon, e.get("lat", lat), e.get("lon", lon))
            rows.append((rank.get(t.get("place"), 3), d, t["name"]))
        names = []
        for _, _, n in sorted(rows):
            if n not in names:
                names.append(n)
        _town_cache["names"] = names[:30]
        _town_cache["at"] = _time.time()
    except Exception:
        _town_cache["at"] = _time.time() - 3000   # retry in ~10 min
    finally:
        _town_cache["busy"] = False


# Places the driver names («casa», «el trabajo»), so that «ir a casa» needs no address.
_PLACE_FILLER = {"a", "al", "la", "el", "los", "las", "mi", "nuestra", "nuestro", "de", "del", "hacia", "hasta", casa("%conductor%")}


def _places_file():
    return Path(os.getenv("PREX_DATA_DIR", str(Path(__file__).resolve().parents[1] / "data"))) / "lugares.json"


def saved_places():
    try:
        return json.loads(_places_file().read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def _place_key(text):
    return " ".join(w for w in normalize_words(text) if w not in _PLACE_FILLER)


def save_place(name, destination, said):
    """Keep `destination` («lat,lon» or an address the car's navigation can search) under `name`."""
    places = saved_places()
    places[_place_key(name)] = {"nombre": name.strip().capitalize(), "destino": destination, "dicho": said}
    path = _places_file()
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(places, ensure_ascii=False, indent=1), encoding="utf-8")
    os.chmod(tmp, 0o600)   # Where the driver lives is private
    tmp.replace(path)


_SAVE_HERE = re.compile(r"^(?:guarda|apunta|memoriza|recuerda)\s+(?:esta ubicacion|este sitio|este lugar|aqui|donde estamos)"
                        r"\s+como\s+(.{2,40})$")
_SAVE_AS = re.compile(r"^\s*(?:guarda|apunta|memoriza)\s+(?!esta ubicaci|este sitio|este lugar|aqu[ií]|donde estamos)(.{6,120}?)\s+como\s+(.{2,40}?)[.!]?\s*$", re.I)
_LIST_SAVED = re.compile(r"\b(?:que|cuales) (?:sitios|lugares|destinos) (?:tengo|tienes|hay) guardados\b|\bsitios guardados\b")
_SAVE_ADDRESS = re.compile(r"^\s*(?:mi|nuestra|nuestro)\s+(casa|trabajo|oficina|taller)\s+est[aá]\s+en\s+(.{4,120}?)[.!]?\s*$", re.I)


def saved_destination(text):
    """What to send to the car for a saved name («casa» -> its coordinates), else the text as it is."""
    saved = saved_places().get(_place_key(text))
    return saved["destino"] if saved else text


def save_request(question):
    """«Guarda este sitio como casa» (the car's position) or «mi casa está en …» -> spoken answer, else None."""
    plain = " ".join(normalize_words(question))
    if m := _SAVE_HERE.match(plain):
        data = _request("GET", "/location")
        destination = f"{float(data['latitude'])},{float(data['longitude'])}"
        name = _place_key(m[1]) or m[1]
        save_place(name, destination, question)
        return f"Guardado: {name} es donde está ahora el coche."
    if m := _SAVE_ADDRESS.match(str(question)):
        save_place(m[1].lower(), m[2].strip(), question)
        return f"Guardado: {m[1].lower()} es {m[2].strip()}."
    # Any name for a dictated address, «guarda carrer Major 7, Vic como el taller», with the street
    # corrected against the map like a navigation request.
    if m := _SAVE_AS.match(str(question)):
        address, name = m[1].strip(), m[2].strip()
        fixed = fix_address(address)
        if fixed:
            street, number, town = fixed
            address = f"{street}{' ' + number if number else ''}, {town}"
        destination = (_address_target(*fixed) if fixed else None) or address
        save_place(name.lower(), destination, question)
        return f"Guardado: {_place_key(name) or name} es {address}."
    if _LIST_SAVED.search(plain):
        names = [v["nombre"] for v in saved_places().values()]
        return ("Tengo guardados: " + ", ".join(names) + ".") if names else \
            "No tengo ningún sitio guardado. Di «guarda este sitio como …» donde estés."
    return None


# --- Dictated addresses --- The town is matched against the real towns around (_fix_town) and the street against
#   the real street names of that town in our OpenStreetMap copy, by similarity; then the driver confirms before
#   anything reaches the car.
_STREET_TYPES = r"(?:carrer|carre|calle|c|avinguda|avenida|avda|av|passeig|paseo|pg|placa|plaza|pl|ronda|cami|camino|carretera|ctra|travessera|rambla|via|gran via)"
_STREET_FILLER = {"de", "del", "d", "la", "el", "les", "los", "las", "l", "dels", "i", "y"}
_ADDRESS = re.compile(r"^\s*(?P<street>.+?)(?:\s+(?:numero|num|n|nº)?\s*(?P<num>\d{1,4}[a-z]?))?\s*(?:,|\s+en\s+|\s+de\s+(?=[A-ZÀ-Ú]))\s*(?P<town>[^,]+?)\s*$", re.I)
_street_cache = {}


def _street_words(name):
    words = normalize_words(name)
    if words and re.fullmatch(_STREET_TYPES, words[0]):
        words = words[1:]
    return " ".join(w for w in words if w not in _STREET_FILLER)


def town_street_names(town):
    """Named streets of `town` from our Overpass (cached a day). Empty if the town is not found."""
    import time as _time
    key = " ".join(normalize_words(town))
    hit = _street_cache.get(key)
    if hit and _time.time() - hit[0] < 86400:
        return hit[1]
    safe = town.replace('"', "").strip()
    q = (f'[out:json][timeout:10];area["boundary"="administrative"]["name"="{safe}"]->.a;'
         'way(area.a)[highway][name];out tags;')
    names = sorted({e["tags"]["name"] for e in _overpass(q, 10, mirrors=False) if e.get("tags", {}).get("name")})
    _street_cache[key] = (_time.time(), names)
    return names


def fix_address(query):
    """(street, number, town) with the street and town as they are on the map, or None if `query` does not
    look like a street address or no street is clearly the closest."""
    from difflib import SequenceMatcher
    m = _ADDRESS.match(str(query))
    if not m or not re.match(_STREET_TYPES + r"\b", " ".join(normalize_words(m["street"]))):
        return None
    fixed = _fix_town(f"x en {m['town']}")
    town = fixed[5:] if fixed.startswith("x en ") else m["town"]
    try:
        streets = town_street_names(town)
    except (requests.RequestException, ValueError):
        streets = []
    said = _street_words(m["street"])
    if not streets or not said:
        return None
    scored = sorted(((SequenceMatcher(None, said, _street_words(n)).ratio(), n) for n in streets), reverse=True)
    best, name = scored[0]
    second = scored[1][0] if len(scored) > 1 else 0.0
    if best < 0.72 or (best < 0.95 and best - second < 0.06):
        return None
    return name, (m["num"] or "").upper(), town


def _address_target(street, number, town):
    """Coordinates of «street number, town» from Nominatim, or None."""
    params = {"street": f"{number} {street}".strip(), "city": town, "format": "jsonv2", "limit": 1,
              "countrycodes": prex_zona.paises(direccion=True)}
    try:
        rows = _nominatim_get(params).json()
    except (requests.RequestException, ValueError):
        rows = []
    return f"{float(rows[0]['lat'])},{float(rows[0]['lon'])}" if rows else None


def _ask_before_sending(value, label):
    """Nothing reaches the car until the driver says «sí» (the router keeps it pending, see prex_realtime)."""
    return {"enviado": False, "confirmar": {"valor": value, "nombre": label},
            "frase": f"¿Envío {label} al navegador del coche? Di sí."}


def navigate_to_place(query):
    """Find `query` and, once the driver confirms, send it to the car's navigation. Saved places go at once."""
    key = _place_key(query)
    saved = saved_places().get(key)
    if saved:
        _share_in_background(saved["destino"])
        return {"enviado": True, "destino": {"nombre": saved["nombre"]},
                "frase": f"He enviado {saved['nombre']} al navegador del coche."}
    address = fix_address(query)
    if address:
        street, number, town = address
        label = f"{street}{' ' + number if number else ''}, {town}"
        return _ask_before_sending(_address_target(street, number, town) or label, label)
    if key == "casa":
        # Without «casa» saved here, home is the saved place where most of the drives end (Tessie), sent at once
        # like a saved place.
        try:
            from app.prex_trafico import home_position
            home = home_position()
        except Exception:
            home = None
        if home:
            _share_in_background(f"{home[0]},{home[1]}")
            return {"enviado": True, "destino": {"nombre": "casa"}, "frase": "He enviado casa al navegador del coche."}
    if key in {"casa", "trabajo", "oficina"}:
        return {"enviado": False, "frase": f"No tengo guardado dónde está {key}. Dime «guarda este sitio como {key}» "
                                          f"cuando estés allí, o «mi {key} está en» y la dirección."}
    found = _search_places(query)   # full rows (search_places trims them for the model)
    places = found.get("sitios") or []
    if not places:
        # The car's navigation searches by name itself (Google): «Rías de Galicia, Barcelona»
        # is not on OpenStreetMap but the Tesla finds it. Send the words as they were said.
        if re.search(r"\b(en|de|cerca de)\s+[A-ZÁÉÍÓÚÑ]", query):
            text = re.sub(r"\s+(en|cerca de)\s+", ", ", _fix_town(query.strip()))
            confirm = _ask_before_sending(text, f"«{text}»")
            confirm["frase"] = f"No lo encuentro en mi mapa. ¿Envío «{text}» al navegador para que lo busque el coche? Di sí."
            return confirm
        return {"enviado": False, "frase": found["frase"]}
    # Several places with the same name (branches, homonyms): ask instead of guessing. Different
    # names («una farmacia») mean a category: the nearest one is what was asked for.
    plain = lambda t: " ".join(normalize_words(t))
    same_name = [p for p in places if plain(p["nombre"]) == plain(places[0]["nombre"])]
    distinct = {(round(p["latitude"], 3), round(p["longitude"], 3)) for p in same_name}
    is_category = any(word in query.lower() for word in CHARGING_WORDS)
    if len(distinct) > 1 and not is_category:
        options = "; ".join(f"{p['nombre']} en {p.get('direccion') or p.get('operador') or 'otra ubicación'} ({_distance_said(p)})"
                            for p in same_name[:3])
        return {"enviado": False, "opciones": same_name[:3],
                "frase": f"Hay varios: {options}. ¿A cuál vamos? Dime la calle o la zona."}
    target = places[0]
    label = f"{target['nombre']}{' en ' + target['pueblo'] if target.get('pueblo') else ''}, {_distance_said(target)},"
    return _ask_before_sending(f"{target['latitude']},{target['longitude']}", label.rstrip(","))


def emergency_hospitals(lat, lon, radius=30000):
    """Hospitals nearest first; `urgencias` says whether OSM confirms an emergency department.

    It took 23 s (every Overpass server waited on) and the text fallback returned a stream called
    «Torrent de l'Hospital». Now: one short try at Overpass for emergency=yes, then Nominatim's tag
    search for amenity=hospital, which answers in under a second."""
    # All hospitals, not only emergency=yes: Igualada's (4.6 km) has an emergency department but
    # no tag, and the nearest tagged one was 15 km away. Only an explicit emergency=no is dropped.
    query = f"""[out:json][timeout:6];
nwr(around:{radius},{lat},{lon})[amenity=hospital];
out center tags 80;"""
    try:
        elements = _overpass(query, 6, mirrors=False)
    except (requests.RequestException, ValueError):
        elements = None
    found = []
    for el in elements or []:
        tags = el.get("tags", {})
        plat = el.get("lat", el.get("center", {}).get("lat"))
        plon = el.get("lon", el.get("center", {}).get("lon"))
        if plat is None or plon is None or not tags.get("name") or tags.get("emergency") == "no":
            continue
        found.append({**_place_row(lat, lon, tags["name"], plat, plon, "", tags.get("addr:city", "")),
                      "urgencias": True if tags.get("emergency") == "yes" else None})
    if not found:
        for half in (0.054, 0.16, 0.3):
            try:
                rows = _category_nominatim(lat, lon, ("amenity=hospital",), half)
            except (requests.RequestException, ValueError):
                rows = []
            found = [{**r, "urgencias": None} for r in rows if r["nombre"]]
            if found:
                break
    from app.prex_map_fixes import apply as apply_fixes
    found = [h for h in apply_fixes(found, _distance_m) if h.get("urgencias") is not False and h.get("tipo") != "cap"]
    # Primary-care centres are sometimes tagged as hospitals but have no emergency department.
    primary = re.compile(r"atenci[oó] primària|atenci[oó]n primaria|\bcap\b|consultori|centro de salud|ambulatori", re.I)
    found = [h for h in found if not primary.search(h["nombre"])]
    found.sort(key=lambda x: x["distancia_km"])
    return with_road(lat, lon, found)   # in an emergency the nearest by TIME is what matters


def _share_in_background(value):
    """A sleeping car makes Tessie take up to 50 s to accept a destination (the hospital answer waited
    68 s): say the place at once and let the car catch up."""
    import logging
    import threading
    from app.prex_commands import share_to_car

    def send():
        try:
            share_to_car(value)
        except Exception as exc:
            logging.getLogger(__name__).warning("No se pudo enviar el destino al coche: %s", exc)
    threading.Thread(target=send, daemon=True, name="prex-share").start()


def nearest_confirmed_emergency(hospitals):
    return next((h for h in hospitals if h.get("urgencias")), None)


def go_to_emergency_hospital():
    """Send the nearest hospital with emergencies to the car's navigation."""
    loc = _request("GET", "/location")
    lat, lon = float(loc["latitude"]), float(loc["longitude"])
    hospitals = emergency_hospitals(lat, lon)
    if not hospitals:
        return None
    target = hospitals[0]
    _share_in_background(f"{target['latitude']},{target['longitude']}")
    confirmed = nearest_confirmed_emergency(hospitals)
    return {**target, "alternativa": confirmed if confirmed and confirmed is not target else None}
