"""Our own corrections on top of OpenStreetMap, kept on this PC (they survive map rebuilds).

For places that are missing or tagged wrongly in the map (a health centre that is only a
«building», a hospital without emergency=yes). Fixing OSM itself is a public edit that only the
driver makes; this layer fixes what PREX answers.
"""
import json
import re
import time
import unicodedata
from pathlib import Path

FILE = Path(__file__).resolve().parents[2] / "server-data" / "correcciones_mapa.json"
NEAR_M = 300

_KINDS = {
    "urgencias": re.compile(r"\btiene(?:n)? urgencias\b"),
    "sin_urgencias": re.compile(r"\bno tiene(?:n)? urgencias\b"),
    "cap": re.compile(r"\bes un (?:cap|centro de (?:salud|atencion primaria)|ambulatorio)\b"),
    "hospital": re.compile(r"\bes un hospital\b"),
}


def _plain(text):
    t = unicodedata.normalize("NFKD", str(text).lower()).encode("ascii", "ignore").decode()
    return " ".join(re.findall(r"[a-z0-9]+", t))


def load():
    try:
        return json.loads(FILE.read_text())
    except (OSError, ValueError):
        return []


def _save(items):
    FILE.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(items, ensure_ascii=False, indent=1))
    tmp.replace(FILE)


def parse_request(text):
    """«Apunta que el hospital de Igualada tiene urgencias» -> («hospital de Igualada», "urgencias")."""
    plain = _plain(text)
    m = re.search(r"\b(?:apunta|anota|corrige|recuerda)(?: que)? (?:el |la |los |las )?(.+?) "
                  r"(no tienen? urgencias|tienen? urgencias|es un (?:cap|centro de (?:salud|atencion primaria)|ambulatorio|hospital))\b", plain)
    if not m:
        return None
    place, what = m.group(1).strip(), m.group(2)
    kind = next(k for k in ("sin_urgencias", "urgencias", "cap", "hospital") if _KINDS[k].search(what))
    return place, kind


def add(place_row, kind, said):
    items = [i for i in load() if not (i["kind"] in (kind, {"urgencias": "sin_urgencias", "sin_urgencias": "urgencias"}.get(kind))
                                        and abs(i["lat"] - place_row["latitude"]) < 0.003 and abs(i["lon"] - place_row["longitude"]) < 0.003)]
    items.append({"nombre": place_row["nombre"], "lat": place_row["latitude"], "lon": place_row["longitude"],
                  "kind": kind, "dicho": str(said)[:200], "fecha": time.time()})
    _save(items)


def apply(rows, distance_m):
    """Mark rows with our corrections (urgencias, tipo) when a fix lies within 300 m."""
    fixes = load()
    if not fixes:
        return rows
    for r in rows:
        for f in fixes:
            if distance_m(r["latitude"], r["longitude"], f["lat"], f["lon"]) <= NEAR_M:
                if f["kind"] == "urgencias":
                    r["urgencias"] = True
                elif f["kind"] == "sin_urgencias":
                    r["urgencias"] = False
                else:
                    r["tipo"] = f["kind"]
                r["corregido"] = True
    return rows
