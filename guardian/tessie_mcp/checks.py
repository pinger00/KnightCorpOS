"""Context, repetition and coverage for the diagnosis.

A warning that is always on says nothing. So:
- a reading is judged by what the car was doing (charging, just charged, or not);
- something seen once is noted here, and only becomes a finding when it repeats;
- every check says its result, also when all is well and when there is no data: silence is not «fine»."""
from __future__ import annotations

import time
from bisect import bisect_left
from typing import Any, Callable

DAY = 86_400
AFTER_CHARGE_S, SAME_READING_S = 3600, 1800
SPREAD_NOTE, SPREAD_HIGH = 5, 10                 # °C between modules
CHARGE_WINDOW, CHARGE_BAD = 8, 3                 # sessions
STANDBY_DAYS, STANDBY_BAD = 14, 2
DRAIN_PERCENT, DRAIN_DAYS = 5, 3
CAPACITY_NOTE = 2.5                             # % of fall worth writing down
CLUSTER_DAYS, CLUSTER_CODES = 7, 3
CLUSTER_SYSTEMS = {"hv_battery", "low_voltage", "drive", "brakes_steering", "thermal", "vehicle_network"}
CHARGING = {"Charging", "Starting"}
OK, WATCH, ALERT, NOTE, NONE = "correcto", "vigilar", "atención", "anotado", "sin datos"


def num(value: Any) -> float | None:
    return float(value) if isinstance(value, (int, float)) and not isinstance(value, bool) else None


def comma(value: float, digits: int = 1) -> str:
    return f"{value:.{digits}f}".replace(".", ",")


def charge_times(history: list[dict[str, Any]]) -> list[int]:
    return sorted(int(h.get("captured_at") or 0) for h in history or [] if h.get("source") == "state"
                  and ((h.get("payload") or {}).get("charge_state") or {}).get("charging_state") in CHARGING)


def charging_near(times: list[int], at: float, before: float = AFTER_CHARGE_S, after: float = 900) -> bool:
    i = bisect_left(times, at - before)
    return i < len(times) and times[i] <= at + after


def check(id_: str, name: str, status: str, result: str, detail: str = "", confidence: str = "media", at: Any = None) -> dict[str, Any]:
    return {"id": id_, "nombre": name, "estado": status, "resultado": result, "detalle": detail, "confianza": confidence, "fecha": at}


def temperature(state: dict, battery: dict, history: list[dict], finding: Callable, now: float) -> tuple[list[dict], dict]:
    name = "Temperatura entre módulos de la batería"
    lo, hi = num(battery.get("module_temp_min")), num(battery.get("module_temp_max"))
    if lo is None or hi is None:
        return [], check("temperature", name, NONE, "Sin lectura de temperatura de los módulos")
    delta, times = hi - lo, charge_times(history)
    charging = (state.get("charge_state") or {}).get("charging_state") in CHARGING
    warm = charging or charging_near(times, now, after=0)
    past = []
    for h in history or []:
        p, at = h.get("payload") or {}, int(h.get("captured_at") or 0)
        a, b = num(p.get("module_temp_min")), num(p.get("module_temp_max"))
        if h.get("source") == "battery" and a is not None and b is not None and at <= now - SAME_READING_S and charging_near(times, at) == warm:
            past.append((at, b - a))
    usual = max((d for _, d in past), default=None) if len(past) >= 20 else None
    where = "cargando" if charging else "poco después de cargar" if warm else "sin cargar"
    ev = {"min": lo, "max": hi, "contexto": where, "máximo_anterior_en_ese_contexto": usual, "lecturas_anteriores": len(past)}
    known = f" Lo máximo que ha dado antes {'al cargar' if warm else 'sin cargar'} es {comma(usual)} °C." if usual is not None else ""
    fact = f"Diferencia térmica del pack: {comma(delta)} °C {where}"
    result = f"{comma(delta)} °C de diferencia, {where} (de {comma(lo)} a {comma(hi)} °C)"
    repeated = [at for at, d in past if d >= SPREAD_NOTE and at >= now - 14 * DAY]
    if delta >= SPREAD_HIGH:
        level = "ámbar" if warm and not any(d >= SPREAD_HIGH for _, d in past) else "rojo"
        f = finding(level, "hv_temperature_spread", fact, "Es demasiada diferencia entre módulos" + (", incluso al cargar." if warm else ".") + known, ev,
                    "Dejar enfriar el coche y repetir la lectura; si se mantiene, no hacer un viaje largo y pedir revisión.", "directa" if level == "rojo" else "posible")
        return [f], check("temperature", name, ALERT if level == "rojo" else WATCH, result, f["inferencia"], "alta" if level == "rojo" else "media", now)
    if delta >= SPREAD_NOTE and not warm and repeated:
        f = finding("ámbar", "hv_temperature_spread", fact, "Se repite sin que la carga lo explique." + known, {**ev, "repetida": len(repeated)},
                    "Comparar con el coche frío y parado; si sigue igual, comentarlo en la próxima revisión.")
        return [f], check("temperature", name, WATCH, result, f["inferencia"], "alta", now)
    if delta >= SPREAD_NOTE:
        why = "Es normal al enfriar la batería durante una carga." if warm else "Una sola lectura no basta; se avisará si se repite."
        return [], check("temperature", name, NOTE, result, why + known, "media", now)
    return [], check("temperature", name, OK, result, known.strip(), "alta", now)


def charging(analysis: dict | None, finding: Callable) -> tuple[list[dict], dict | None]:
    name = "Rendimiento de las cargas"
    if analysis is None:
        return [], None
    rows = [s for s in analysis.get("series") or [] if s.get("comparable")][-CHARGE_WINDOW:]
    bad = [s for s in rows if s.get("outlier")]
    if len(rows) < 5:
        return [], check("charging", name, NONE, "Aún no hay cinco cargas comparables")
    result = f"{len(bad)} de las últimas {len(rows)} cargas rindieron menos de lo habitual" if bad else f"Las últimas {len(rows)} cargas rindieron como siempre"
    if len(bad) < CHARGE_BAD:
        return [], check("charging", name, NOTE if bad else OK, result, "Una carga suelta depende del punto y del frío; se avisa si se repite." if bad else "", "media", rows[-1].get("started_at"))
    f = finding("ámbar", "charge_transfer_outlier", result,
                "Se repite, así que ya no parece cosa de un punto de carga concreto. No demuestra una avería del cargador del coche.",
                {"sesiones": analysis.get("sessions"), "sesiones_atípicas": len(bad), "comparables": analysis.get("comparable_sessions"),
                 "eficiencia_típica": analysis.get("median_transfer_efficiency_percent"), "umbrales_por_tipo": analysis.get("outlier_thresholds_percent"),
                 "última_atípica": bad[-1]},
                "Probar en otro punto de carga; si sigue igual, pedir revisión del sistema de carga.", "no_directa")
    return [f], check("charging", name, WATCH, result, f["inferencia"], "media", rows[-1].get("started_at"))


def standby(analysis: dict | None, finding: Callable, now: float) -> tuple[list[dict], dict | None]:
    name = "Consumo aparcado"
    if analysis is None:
        return [], None
    n, usual = analysis.get("comparable_sessions") or 0, num(analysis.get("median_comparable_drop_per_day"))
    if not analysis.get("available") or n < 5 or usual is None:
        return [], check("standby", name, NONE, "Aún no hay cinco noches comparables")
    bad = [s for s in analysis.get("anomalies") or [] if (s.get("started_at") or 0) >= now - STANDBY_DAYS * DAY]
    result = f"Lo habitual es perder un {comma(usual)} % al día ({n} reposos comparables)"
    if len(bad) < STANDBY_BAD:
        return [], check("standby", name, NOTE if bad else OK, result, "Hubo un reposo con más gasto; se avisa si se repite." if bad else "", "media")
    f = finding("ámbar", "standby_outlier", f"{len(bad)} noches con más gasto del normal en dos semanas",
                "Aparcado gastó más que en sus reposos comparables. No dice qué lo consume ni demuestra una avería.",
                {"sesiones": analysis.get("sessions"), "sesiones_atípicas": len(bad), "comparables": n, "típica_por_24h": usual,
                 "umbral_atípico_por_24h": analysis.get("outlier_threshold_percent_per_day"), "última_atípica": max(bad, key=lambda s: s.get("started_at") or 0)},
                "Dejarlo una noche sin nada enchufado y comparar.", "no_directa")
    return [f], check("standby", name, WATCH, f["hecho_observado"], f["inferencia"], "media")


def drain(battery: dict, history: list[dict], finding: Callable, now: float) -> list[dict]:
    """Tessie's own figure for the last stop: one cold night is not a pattern, three in two weeks are."""
    value = num(battery.get("phantom_drain_percent"))
    if value is None or value < DRAIN_PERCENT:
        return []
    days = {time.strftime("%Y-%m-%d", time.localtime(h["captured_at"])) for h in history or [] if h.get("source") == "battery"
            and now - STANDBY_DAYS * DAY <= (h.get("captured_at") or 0) <= now and (num((h.get("payload") or {}).get("phantom_drain_percent")) or 0) >= DRAIN_PERCENT}
    days.add(time.strftime("%Y-%m-%d", time.localtime(now)))
    if len(days) < DRAIN_DAYS:
        return []
    return [finding("ámbar", "standby_drain", f"Aparcado ha perdido más de un {DRAIN_PERCENT} % en {len(days)} días de las últimas dos semanas",
                    "Se repite. Puede ser el frío, Sentry, la climatización o algo enchufado que no deja dormir al coche.",
                    {"phantom_drain_percent": value, "días": len(days)}, "Dejarlo una noche sin nada enchufado y comparar.", "no_directa")]


def pending(alert_analysis: dict) -> list[dict]:
    from .subsystems import counts_for_level
    return [g for g in alert_analysis.get("groups") or [] if not (g.get("resolution") or {}).get("confirmed") and not g.get("driver_notice") and counts_for_level(g)]


def cluster(alert_analysis: dict, finding: Callable) -> list[dict]:
    """Several different faults of one system in a week. In August 2025 the pack failed with 20 different BMS codes, and most of
    them carried no «schedule service» text: one by one they looked minor."""
    by: dict[str, list[dict]] = {}
    for g in pending(alert_analysis):
        sid = (g.get("subsystem") or {}).get("id")
        if sid in CLUSTER_SYSTEMS and g.get("days_since_last") is not None and g["days_since_last"] <= CLUSTER_DAYS:
            by.setdefault(sid, []).append(g)
    out = []
    for sid, groups in by.items():
        if len(groups) < CLUSTER_CODES:
            continue
        label = (groups[0].get("subsystem") or {}).get("label") or "Coche"
        out.append(finding("rojo", "alert_cluster", f"{len(groups)} avisos distintos de «{label}» en una semana",
                           "Varios fallos diferentes del mismo sistema a la vez suelen tener una causa común.",
                           {"sistema": sid, "códigos": [g.get("code") for g in groups][:12]},
                           "No hacer un viaje largo y pedir revisión con esta lista de códigos.", "directa"))
    return out


def summary(state: dict, battery: dict, cells: dict, tyres: list[dict], findings: list[dict], alert_analysis: dict, health: dict | None, now: float) -> list[dict]:
    """The checks that are not already returned by their own rule."""
    rules = {f["regla"]: f["nivel"] for f in findings}
    worst = lambda *names: next((s for lv, s in (("rojo", ALERT), ("ámbar", WATCH)) if any(rules.get(n) == lv for n in names)), OK)
    out = []
    if cells.get("available"):
        last = cells["last"]
        out.append(check("cells", "Igualdad entre celdas, en reposo", worst("hv_cell_spread", "hv_cell_weak", "hv_cell_trend"),
                         f"{last['delta']} mV entre la más alta y la más baja (celda {last['worst'] + 1})",
                         "Falta una carga lenta completa para poder juzgarla." if cells.get("balance_pending") else "",
                         "alta" if cells["samples"] >= 5 else "baja", last["at"]))
    else:
        n = cells.get("excluded", 0)
        out.append(check("cells", "Igualdad entre celdas, en reposo", NONE, "Aún no hay una lectura válida en reposo",
                         f"{n} {'lectura descartada' if n == 1 else 'lecturas descartadas'} por tomarse cargando o justo después." if n else "Necesita un lector OBD."))
    cap = num(battery.get("nominal_full_pack_energy"))
    pct = num(((health or {}).get("latest") or {}).get("health_percent"))
    if cap or pct:
        trend = (health or {}).get("trend") or {}
        fall, state_ = num(((trend.get("changes") or {}).get("capacity") or {}).get("relative_percent")), worst("capacity_trend", "range_trend")
        falling = fall is not None and fall <= -CAPACITY_NOTE and state_ == OK
        out.append(check("capacity", "Capacidad de la batería", NOTE if falling else state_,
                         " · ".join(x for x in (f"{comma(cap)} kWh según el coche" if cap else "", f"salud del {comma(pct)} % según Tessie" if pct else "") if x),
                         (f"Ha bajado un {comma(-fall)} % en {trend.get('span_days')} días. Con frío es habitual; se avisará si baja un 4 % con la batería templada."
                          if falling else "Es una estimación: cambia algo con el frío y la calibración."), "media", now))
    else:
        out.append(check("capacity", "Capacidad de la batería", NONE, "Sin estimación de capacidad"))
    vs = state.get("vehicle_state") or {}
    bars = [num(vs.get(f"tpms_pressure_{w}")) for w in ("fl", "fr", "rl", "rr")]
    seen = [t for w in ("fl", "fr", "rl", "rr") if (t := num(vs.get(f"tpms_last_seen_pressure_time_{w}")))]
    if any(bars) or tyres:
        out.append(check("tyres", "Presión de los neumáticos", worst("tire_pressure", "tire_alert_recent"),
                         " · ".join(f"{n} {comma(b)}" for n, b in zip(("DI", "DD", "TI", "TD"), bars) if b) + " bar",
                         "Última presión que midió el coche; solo se actualiza en marcha.", "alta" if len([b for b in bars if b]) == 4 else "media", min(seen) if seen else None))
    else:
        out.append(check("tyres", "Presión de los neumáticos", NONE, "El coche no ha publicado las presiones"))
    if alert_analysis.get("records"):
        recent = [g for g in pending(alert_analysis) if g.get("last_30_days")]
        result = "Ningún aviso técnico sin atender en 30 días" if not recent else f"{len(recent)} {'aviso técnico' if len(recent) == 1 else 'avisos técnicos'} sin atender en 30 días"
        out.append(check("alerts", "Avisos del propio coche", worst("serious_alert", "alert_cluster", "firmware_alerts"), result, "", "alta", alert_analysis.get("newest")))
    else:
        out.append(check("alerts", "Avisos del propio coche", NONE, "Sin historial de avisos"))
    for id_, name in (("low_voltage", "Batería de 12 V"), ("brakes", "Frenos, dirección y suspensión")):
        out.append(check(id_, name, NONE, "No se puede medir a distancia", "Solo se sabría por un aviso del coche."))
    return out
