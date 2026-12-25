"""Cell voltages read by any OBD adapter. Tessie does not publish them; whoever has an OBD reader gets them.

A battery about to fail usually shows it first in the spread between its cells, and in one cell that is always the lowest.
Samples are taken only at rest (prex_celdas.py): under load or charge the spread is larger and says little.
Works with any number of cells; `per_module` groups them (6 in a Model S/X pack of 96). The limits are orientative, not
Tesla's: <10 mV excellent, up to 30 normal, over 50 worrying; twice that under 25 % of charge, where the voltage curve
is steep and a small difference in charge shows as a large one in volts."""
from __future__ import annotations

from statistics import median
from typing import Any

from .checks import charge_times, charging_near

SOURCE = "cells"
DAY = 86_400
WARN_MV, CRIT_MV, LOW_SOC = 30, 50, 25
BALANCE_SOC, BALANCE_DAYS, ALWAYS_MV = 90, 21, 100


def _spread(sample: dict[str, Any]) -> dict[str, Any] | None:
    p = sample.get("payload") or {}
    v = [float(x) for x in p.get("v") or [] if isinstance(x, (int, float)) and 1.5 < x < 5]
    if len(v) < 8 or len(v) != len(p.get("v") or []):   # an incomplete reading must not name a worst cell
        return None
    mid, lo, hi = median(v), min(v), max(v)
    low_soc = isinstance(p.get("soc"), (int, float)) and p["soc"] < LOW_SOC
    k = 2 if low_soc else 1
    delta = (hi - lo) * 1000
    return {"at": int(sample.get("captured_at") or 0), "delta": round(delta), "worst": v.index(lo), "below": round((mid - lo) * 1000),
            "above": round((hi - mid) * 1000), "highest": v.index(hi), "soc": p.get("soc"), "low_soc": low_soc, "cells": len(v),
            "level": "rojo" if delta >= CRIT_MV * k else "ámbar" if delta >= WARN_MV * k else "verde"}


def last_balance(history: list[dict[str, Any]]) -> int | None:
    """Last time a slow (AC) charge was seen at BALANCE_SOC or more: the usual chance the car has to even its cells out.
    A Supercharger does not count, even to 97 %. None = not seen, or nobody publishes the charges (OBD only)."""
    at = None
    for h in history or []:
        cs = ((h.get("payload") or {}).get("charge_state") or {}) if h.get("source") == "state" else {}
        if cs.get("charging_state") in ("Charging", "Complete") and not cs.get("fast_charger_present") and (cs.get("battery_level") or 0) >= BALANCE_SOC:
            at = max(at or 0, int(h.get("captured_at") or 0))
    return at


def analyze_cells(history: list[dict[str, Any]], per_module: int = 6) -> dict[str, Any]:
    # At a Supercharger the OBD cannot see the charge, and five readings «at rest» were taken at 24-50 kW. Any reading with a known
    # charge around it (or within half an hour after) is left out, also the ones already stored.
    times = charge_times(history)
    raw = [h for h in history or [] if h.get("source") == SOURCE]
    good = [h for h in raw if not charging_near(times, int(h.get("captured_at") or 0), before=1800)]
    s = sorted((x for x in map(_spread, good) if x), key=lambda x: x["at"])
    if not s:
        return {"available": False, "samples": 0, "excluded": len(raw) - len(good)}
    last, recent = s[-1], s[-10:]
    counts: dict[int, int] = {}
    for x in recent:
        counts[x["worst"]] = counts.get(x["worst"], 0) + 1
    worst = max(counts, key=lambda c: (counts[c], c == last["worst"]))
    share, below = counts[worst] / len(recent), median(x["below"] for x in recent if x["worst"] == worst)
    # A trend only between readings with a similar charge; low charge has its own, larger, spread.
    band = [x for x in s if not x["low_soc"]]
    new = [x["delta"] for x in band if x["at"] >= last["at"] - 14 * DAY]
    old = [x["delta"] for x in band if x["at"] < last["at"] - 21 * DAY]
    trend = {"before": median(old), "now": median(new)} if len(old) >= 5 and len(new) >= 3 else None
    # (the owner: «weeks without balancing, always at the Supercharger: that is no alarm unless it stays after balancing»). Right: with
    # charges known and none slow and high lately, a spread is expected. Only a huge one still counts by itself.
    charges = any(h.get("source") == "state" for h in history or [])
    balance = last_balance(history)
    pending = charges and (balance is None or last["at"] - balance > BALANCE_DAYS * DAY) and last["delta"] < ALWAYS_MV * (2 if last["low_soc"] else 1)
    return {"available": True, "balance": balance, "balance_pending": pending, "samples": len(s), "excluded": len(raw) - len(good), "days": len({x["at"] // DAY for x in recent}), "last": last, "worst": worst + 1, "module": worst // per_module + 1,
            "worst_share": round(share, 2), "worst_below_mv": below, "recent": len(recent), "trend": trend,
            # One bad reading may be a glitch: red needs the last two.
            "level": last["level"] if last["level"] != "rojo" or (len(s) > 1 and s[-2]["level"] == "rojo") else "ámbar"}


def cell_findings(a: dict[str, Any], finding: Any) -> list[dict[str, Any]]:
    if not a.get("available") or a["balance_pending"]:
        return []   # balance first; if it stays, the next readings say so
    out, last = [], a["last"]
    ev = {"diferencia_mV": last["delta"], "soc": last["soc"], "celda_más_baja": a["worst"], "módulo": a["module"], "lecturas": a["samples"],
          "fecha": last["at"]}
    if a["level"] != "verde":
        out.append(finding(a["level"], "hv_cell_spread", f"Diferencia entre celdas en reposo: {last['delta']} mV"
                           + (" con la batería baja" if last["low_soc"] else ""),
                           f"La más baja es la celda {last['worst'] + 1}. Una diferencia grande en reposo indica desequilibrio o una celda débil.", ev,
                           "Cargar despacio en corriente alterna hasta el límite alto y repetir la lectura; si no baja, pedir revisión de la batería.",
                           "directa" if a["level"] == "rojo" else "posible"))
    if a["recent"] >= 5 and a["days"] >= 3 and a["worst_share"] >= 0.7 and a["worst_below_mv"] >= 15:
        out.append(finding("ámbar", "hv_cell_weak", f"La celda {a['worst']} (módulo {a['module']}) es casi siempre la más baja, {a['worst_below_mv']:.0f} mV por debajo del resto",
                           "Que siempre se quede atrás la misma celda es más significativo que una diferencia que cambia de sitio.", ev,
                           "Vigilar si la distancia crece; evitar descargas profundas y comentarlo en la próxima revisión."))
    t = a["trend"]
    if t and t["now"] - t["before"] >= 10 and t["now"] >= 1.5 * t["before"]:
        out.append(finding("ámbar", "hv_cell_trend", f"La diferencia entre celdas ha pasado de {t['before']:.0f} a {t['now']:.0f} mV",
                           "Va a más en condiciones parecidas (reposo y carga media o alta).", {**ev, **{"antes_mV": t["before"], "ahora_mV": t["now"]}},
                           "Repetir tras una carga lenta completa; si sigue creciendo, pedir revisión de la batería."))
    return out


def capacity_finding(history: list[dict[str, Any]], finding: Any) -> list[dict[str, Any]]:
    """The car's own estimate of the full pack, last 14 days against 30-90 days before; cold packs left out."""
    rows = []
    for h in history or []:
        p = h.get("payload") if h.get("source") == "battery" else None
        cap, temp = (p or {}).get("nominal_full_pack_energy"), (p or {}).get("module_temp_max")
        if isinstance(cap, (int, float)) and cap > 5 and (not isinstance(temp, (int, float)) or temp >= 15):
            rows.append((int(h.get("captured_at") or 0), float(cap)))
    if not rows:
        return []
    end = max(t for t, _ in rows)
    new = [c for t, c in rows if t >= end - 14 * DAY]
    old = [c for t, c in rows if end - 90 * DAY <= t < end - 30 * DAY]
    if len(new) < 8 or len(old) < 8:
        return []
    a, b = median(old), median(new)
    change = (b - a) / a * 100
    if change > -4:
        return []
    c = lambda v: f"{v:.1f}".replace(".", ",")
    return [finding("rojo" if change <= -10 else "ámbar", "capacity_trend", f"Capacidad estimada de la batería: de {c(a)} a {c(b)} kWh ({c(change)} %)",
                    "Es el cálculo del propio coche. Una bajada rápida puede ser una recalibración o una celda que limita al resto.",
                    {"antes_kWh": round(a, 1), "ahora_kWh": round(b, 1), "muestras": len(new)},
                    "Hacer una carga lenta completa y comparar; si no se recupera, revisar la diferencia entre celdas.")]
