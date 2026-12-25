"""What PREX can read about the car beyond Tessie's live state.

Read only, nothing in the car changes. Three sources, all already at home:
- the dashboard fusion (OBD/CAN through the phone): motor and inverter temperature, modules, cell voltages, power;
  every figure goes with its age, and a stale one is said as such (with the car asleep nothing is live);
- Tessie's idle periods (/idles): battery lost per night, hours with the climate or sentry on;
- Guardian's snapshots and alert events (server-data/guardian.sqlite3): pack energy, pack temperature and the energy
  counter around the worst night, which tells a real consumption (e.g. the pack being cooled) from a recalibration.
The model gets one short Spanish sentence (field «frase»): small local models garble raw payloads.
"""
import datetime
import json
import os
import sqlite3
import time
from pathlib import Path

LIVE_MAX_S = 120
DAYS = 7
_DB = Path(__file__).resolve().parents[2] / "server-data" / "guardian.sqlite3"


def _db_path():
    return Path(os.getenv("TESSIE_DB_PATH") or _DB)


def _num(x, d=0):
    return f"{x:.{d}f}".replace(".", ",")


def _ago(s):
    s = int(s)
    return f"hace {s} s" if s < 90 else f"hace {s // 60} min" if s < 5400 else f"hace {s // 3600} h"


# ---------- live data from the dashboard ----------
def live(campos, now=None):
    """Sentence with the live dashboard figures (fresh ones only), or why there are none."""
    def v(k):
        x = campos.get(k)
        return (x["v"], x.get("age", 1e9)) if isinstance(x, dict) and x.get("v") is not None else (None, None)
    parts, stale = [], []
    def put(label, k, fmt):
        val, age = v(k)
        if val is None:
            return
        if age <= LIVE_MAX_S:
            parts.append(f"{label} {fmt(val)}")
        else:
            stale.append((age, f"{label} {fmt(val)} ({_ago(age)})"))
    put("motor", "motorTemp", lambda x: f"{_num(x)} °C")
    put("inversor", "invTemp", lambda x: f"{_num(x)} °C")
    cells, age = v("cells")
    if isinstance(cells, list) and [c for c in cells if c is not None]:
        ok = [c for c in cells if c is not None]
        txt = f"módulos de batería entre {_num(min(ok), 1)} y {_num(max(ok), 1)} °C"
        (parts.append(txt) if age <= LIVE_MAX_S else stale.append((age, f"{txt} ({_ago(age)})")))
    lo, a1 = v("cellVMin")
    hi, _ = v("cellVMax")
    if lo is not None and hi is not None:
        txt = f"celdas entre {_num(lo, 3)} y {_num(hi, 3)} V, diferencia {round((hi - lo) * 1000)} mV"
        (parts.append(txt) if a1 <= LIVE_MAX_S else stale.append((a1, f"{txt} ({_ago(a1)})")))
    put("potencia", "power", lambda x: f"{_num(x)} kW")
    put("par", "torque", lambda x: f"{_num(x)} Nm")
    put("velocidad", "speedShown", lambda x: f"{_num(x)} km/h")
    put("batería", "batt", lambda x: f"{_num(x)} %")
    put("consumo", "whPerKm", lambda x: f"{_num(x)} Wh/km")
    belts = [(n, v(k)) for n, k in (("conductor", "beltDriver"), ("copiloto", "beltPassenger"))]
    if any(val is not None and age <= LIVE_MAX_S for _, (val, age) in belts):
        parts.append("cinturones: " + ", ".join(f"{n} {'abrochado' if val else 'sin cinturón puesto'}"
                                                 for n, (val, age) in belts if val is not None and age <= LIVE_MAX_S))
    if parts:
        return "Ahora mismo: " + ", ".join(parts) + "."
    if stale:
        stale.sort()
        return "No llegan datos en directo del coche (dormido o sin el lector OBD). Último conocido: " + \
            ", ".join(t for _, t in stale[:4]) + "."
    return "No hay datos en directo del coche ahora: el lector OBD no está conectado."


# ---------- nights from Tessie's idle periods ----------
def nights(idles, days=DAYS, now=None):
    """[(night date, % lost, kWh, hours, climate h, sentry h, start ts, end ts)] for the idle time of each night
    (20:00-09:00, by the date the night starts), oldest first."""
    now = time.time() if now is None else now
    out = {}
    for x in idles or []:
        try:
            a, b = float(x["started_at"]), float(x["ended_at"])
            lost = float(x["starting_battery"]) - float(x["ending_battery"])
        except (KeyError, TypeError, ValueError):
            continue
        if b < now - days * 86400:
            continue
        mid = datetime.datetime.fromtimestamp((a + b) / 2)
        if not (mid.hour >= 20 or mid.hour < 9):
            continue
        key = (mid - datetime.timedelta(hours=9)).date()
        h = (b - a) / 3600
        n = out.setdefault(key, [key, 0.0, 0.0, 0.0, 0.0, 0.0, a, b])
        n[1] += lost
        n[2] += float(x.get("energy_used") or 0)
        n[3] += h
        n[4] += h * float(x.get("climate_fraction") or 0)
        n[5] += h * float(x.get("sentry_fraction") or 0)
        n[6], n[7] = min(n[6], a), max(n[7], b)
    return [tuple(n) for _, n in sorted(out.items())]


def _day(d):
    days = ["lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo"]
    return f"{days[d.weekday()]} {d.day}"


def guardian_window(a, b, db=None):
    """Pack energy, energy counter and module temperature at the first and last Guardian battery snapshot in [a, b]."""
    path = Path(db) if db else _db_path()
    if not path.exists():
        return None
    try:
        con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        rows = con.execute("SELECT captured_at, payload FROM snapshots WHERE source='battery' AND captured_at BETWEEN ? AND ? "
                           "ORDER BY captured_at", (a, b)).fetchall()
        con.close()
    except sqlite3.Error:
        return None
    pts = []
    for t, p in rows:
        try:
            d = json.loads(p)
            pts.append((t, d.get("energy_remaining"), d.get("lifetime_energy_used"), d.get("module_temp_max")))
        except ValueError:
            continue
    pts = [x for x in pts if None not in x]
    return (pts[0], pts[-1]) if len(pts) >= 2 else None


def explain_night(n, db=None):
    """Why a night cost more than usual, from Guardian, or None when it cannot tell. Guardian has a snapshot every few
    hours, so it only says what the car's own energy counter and pack temperature show, as a possibility."""
    w = guardian_window(n[6], n[7], db)
    if not w:
        return None
    (t0, e0, used0, temp0), (t1, e1, used1, temp1) = w
    hours = max(1.0, (t1 - t0) / 3600)
    used, cooled = used1 - used0, temp0 - temp1
    per_night = used / hours * 13
    if per_night >= 1.8 and cooled >= 6:
        return (f"el contador del coche marca {_num(used, 1)} kWh gastados aparcado, más de lo normal, y a la vez la batería "
                f"bajó de {_num(temp0)} a {_num(temp1)} grados: puede que se despertara a refrigerarla (bomba y ventilador)")
    if per_night >= 1.8:
        return f"el contador del coche marca {_num(used, 1)} kWh gastados aparcado, más de lo normal: algo estuvo funcionando"
    if e0 - e1 >= 2 and per_night < 0.8:
        return "el contador del coche apenas se movió: la bajada parece un reajuste del porcentaje, no un consumo real"
    return None


def nights_sentence(idles, now=None, db=None):
    ns = nights(idles, now=now)
    if not ns:
        return "No tengo datos de las últimas noches."
    # By rate: an idle can last a whole weekend (57 h on), so % per 13 h, the length of a night.
    rate = lambda n: n[1] / max(n[3], 4) * 13
    usual = sorted(rate(n) for n in ns)[len(ns) // 2]
    worst = max(ns, key=rate)
    parts = [f"En las últimas {len(ns)} noches el coche pierde normalmente un {_num(usual)} % por noche aparcado"]
    if rate(worst) >= max(3, usual + 2):
        span = f" en {_num(worst[3])} h" if worst[3] > 16 else ""
        txt = f"la peor fue la del {_day(worst[0])}: un {_num(worst[1])} %{span} ({_num(worst[2], 1)} kWh según Tessie)"
        why = explain_night(worst, db)
        parts.append(txt + (f"; {why}" if why else ""))
    clima = [n for n in ns if n[4] >= 1]
    for n in clima:
        parts.append(f"la noche del {_day(n[0])} el clima o el ventilador estuvo encendido unas {_num(n[4])} horas")
    sentry = [n for n in ns if n[5] >= 1]
    for n in sentry:
        parts.append(f"la noche del {_day(n[0])} el centinela estuvo activo unas {_num(n[5])} horas")
    return "; ".join(parts) + "."


# ---------- Guardian alerts ----------
def alerts_sentence(days=DAYS, now=None, db=None):
    now = time.time() if now is None else now
    path = Path(db) if db else _db_path()
    if not path.exists():
        return "No tengo el registro de alertas del coche."
    try:
        con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        rows = con.execute("SELECT code, COUNT(*) FROM alert_events WHERE occurred_at >= ? GROUP BY code ORDER BY 2 DESC",
                           (now - days * 86400,)).fetchall()
        con.close()
    except sqlite3.Error:
        return "No he podido leer el registro de alertas."
    if not rows:
        return f"El coche no ha registrado alertas en los últimos {days} días."
    top = ", ".join(f"{code} ({n} {'vez' if n == 1 else 'veces'})" for code, n in rows[:6])
    return f"Alertas del coche en los últimos {days} días: {top}."


# ---------- the tool ----------
def get_car_diagnostics(tema="todo", campos=None, idles=None, now=None, db=None):
    """Read only. tema: directo | noches | alertas | todo."""
    tema = str(tema or "todo").lower()
    out = {}
    if tema in ("directo", "todo"):
        if campos is None:
            from app.prex_salpicadero import FUSION
            campos = FUSION.foto().get("campos", {})
        out["directo"] = live(campos, now)
    if tema in ("noches", "todo"):
        if idles is None:
            from app.prex_commands import _request
            t = int(time.time() if now is None else now)
            r = _request("GET", "/idles", params={"from": t - DAYS * 86400, "to": t, "distance_format": "km"})
            idles = r.get("results", []) if isinstance(r, dict) else r
        out["noches"] = nights_sentence(idles, now, db)
    if tema in ("alertas", "todo"):
        out["alertas"] = alerts_sentence(now=now, db=db)
    out["frase"] = " ".join(out[k] for k in ("directo", "noches", "alertas") if k in out)
    return out
