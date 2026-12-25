from __future__ import annotations

from statistics import mean
from typing import Any

from . import checks as ck
from .alerts import analyze_alerts, short_text
from .cells import analyze_cells, capacity_finding, cell_findings
from .subsystems import counts_for_level

RANK = {"verde": 0, "ámbar": 1, "rojo": 2}
DRIVE_RANK = {"no_directa": 0, "posible": 1, "directa": 2}


# How sure the reading is, not how serious: the car's own warnings and repeated measurements against a single estimate.
CONFIDENCE = {"tire_pressure": "alta", "tire_alert_recent": "alta", "serious_alert": "alta", "alert_cluster": "alta", "firmware_alerts": "alta",
              "standby_drain": "media", "hv_cell_spread": "baja", "hv_cell_weak": "media"}


def finding(
    level: str,
    rule: str,
    fact: str,
    inference: str,
    evidence: dict,
    action: str,
    drive_relevance: str = "posible",
    drive_reason: str | None = None,
):
    return {
        "nivel": level,
        "regla": rule,
        "clave_de_mensaje": rule,
        "hecho_observado": fact,
        "inferencia": inference,
        "evidencia": evidence,
        "acción_recomendada": action,
        "relevancia_conducción": drive_relevance,
        "motivo_conducción": drive_reason or fact,
    }


WHEELS = {"fl": "delantera izquierda", "fr": "delantera derecha", "rl": "trasera izquierda", "rr": "trasera derecha"}
TPMS_RECENT_DAYS = 7


TPMS_STALE_HOURS = 6


def _owner_rcp(wheel: str) -> float | None:
    """Recommended cold pressure (bar) set by the owner in the environment, or None to use the car's value."""
    import os
    axle = "FRONT" if wheel.startswith("f") else "REAR"
    for key in (f"GUARDIAN_TIRE_RCP_BAR_{axle}", "GUARDIAN_TIRE_RCP_BAR"):
        try:
            value = float(str(os.getenv(key, "")).replace(",", "."))
        except ValueError:
            continue
        if 1.5 <= value <= 4.5:
            return value
    return None


def _reading_age(vs: dict, wheel: str, now: float) -> float | None:
    seen = vs.get(f"tpms_last_seen_pressure_time_{wheel}")
    return max(0.0, now - float(seen)) if isinstance(seen, (int, float)) and seen > 0 else None


def _ago(seconds: float) -> str:
    hours = seconds / 3600
    return f"hace {round(hours)} horas" if hours < 48 else f"hace {hours / 24:.0f} días"


def tire_findings(state: dict[str, Any], alerts: dict[str, Any], now: float | None = None, resolutions: dict | None = None) -> list[dict]:
    """Tyres: pressure, the car's own TPMS flags and recent TPMS alerts are safety, not statistics:
    they must not get lost among firmware records."""
    import time as _time
    now = now or _time.time()
    vs = state.get("vehicle_state") or {}
    out = []
    pressures = {w: vs.get(f"tpms_pressure_{w}") for w in WHEELS}
    known = {w: float(p) for w, p in pressures.items() if isinstance(p, (int, float)) and p > 0}
    for w, name in WHEELS.items():
        if vs.get(f"tpms_hard_warning_{w}"):
            out.append(finding("rojo", "tire_pressure", f"El coche avisa de presión muy baja en la rueda {name}",
                               "Aviso activo del propio sistema de presión del coche.", {"rueda": w, "presión_bar": known.get(w)},
                               "Parar en un lugar seguro y revisar la rueda; no circular con ella desinflada.", "directa"))
        elif vs.get(f"tpms_soft_warning_{w}"):
            out.append(finding("ámbar", "tire_pressure", f"El coche avisa de presión baja en la rueda {name}",
                               "Aviso activo del propio sistema de presión del coche.", {"rueda": w, "presión_bar": known.get(w)},
                               "Revisar y ajustar la presión cuanto antes; buscar pinchazos o daños.", "directa"))
    flagged = {f["evidencia"]["rueda"] for f in out}
    for w, p in known.items():
        if w in flagged:
            continue
        # The driver's cold pressure wins over the car's placard. GUARDIAN_TIRE_RCP_BAR sets both axles;
        # _FRONT/_REAR override each one.
        rcp = _owner_rcp(w) or vs.get("tpms_rcp_front_value" if w.startswith("f") else "tpms_rcp_rear_value")
        others = [v for k, v in known.items() if k != w]
        deficit = (float(rcp) - p) if isinstance(rcp, (int, float)) and rcp > 0 else None
        below_others = (mean(others) - p) if len(others) >= 2 else None
        if deficit is not None and deficit >= 0.5:
            level = "rojo"
        elif (deficit is not None and deficit >= 0.25) or (below_others is not None and below_others >= 0.2):
            level = "ámbar"
        else:
            continue
        bar = lambda v: f"{v:.1f}".replace(".", ",")
        parts = [f"rueda {WHEELS[w]} a {bar(p)} bar"]
        age = _reading_age(vs, w, now)
        if age is not None and age >= TPMS_STALE_HOURS * 3600:
            # TPMS only reports while driving: an old reading is the last known value, not the current one.
            parts[0] += f" en la última lectura ({_ago(age)})"
        if deficit is not None:
            parts.append(f"la recomendada es {bar(float(rcp))}")
        if below_others is not None and below_others >= 0.2:
            parts.append(f"{bar(below_others)} menos que las otras")
        out.append(finding(level, "tire_pressure", ", ".join(parts),
                           "Una rueda más baja que la recomendada o que las demás puede indicar una fuga lenta o un daño.",
                           {"rueda": w, "presión_bar": p, "recomendada_bar": rcp, "otras_bar": others,
                            "lectura_hace_h": None if age is None else round(age / 3600, 1)},
                           "Comprobar la presión en frío y revisar el neumático (clavos, cortes, bultos en el flanco).", "directa"))
    recent = []
    for a in (alerts or {}).get("results") or []:
        name, ts = str(a.get("name") or ""), a.get("timestamp")
        if "TPMS" in name.upper() and "systemFault" not in name and isinstance(ts, (int, float)) and now - ts <= TPMS_RECENT_DAYS * 86400:
            resolved_at = (resolutions or {}).get(name)
            if isinstance(resolved_at, (int, float)) and ts <= resolved_at:
                continue
            recent.append({"código": name, "timestamp": ts})
    if recent:
        last = max(recent, key=lambda x: x["timestamp"])
        hours = (now - last["timestamp"]) / 3600
        when = f"hace {max(1, round(hours))} {'hora' if round(hours) <= 1 else 'horas'}" if hours < 48 else f"hace {hours / 24:.0f} días"
        out.append(finding("ámbar", "tire_alert_recent",
                           f"el coche avisó de presión baja en los neumáticos {when}",
                           "Aunque el aviso ya no esté activo tras inflar, la causa puede seguir ahí: pinchazo lento o daño en el neumático.",
                           {"avisos": recent[-5:]},
                           "Inspeccionar los cuatro neumáticos; si alguno tiene un bulto en el flanco, cambiarlo antes de circular a velocidad.",
                           "directa"))
    return out


SERIOUS_RED_DAYS, SERIOUS_AMBER_DAYS = 7, 90


def serious_alert_findings(alert_analysis: dict[str, Any]) -> list[dict]:
    """«PULL OVER SAFELY» only made the general count amber. Each unattended alert in which the car asks for a workshop is a
    finding of its own: red the first week, amber up to 90 days, gone when the owner marks it as attended."""
    out = []
    groups = [g for g in alert_analysis.get("groups", []) if g.get("serious") and not (g.get("resolution") or {}).get("confirmed")
              and g.get("days_since_last") is not None and g["days_since_last"] <= SERIOUS_AMBER_DAYS]
    groups.sort(key=lambda g: g["days_since_last"])
    for g in groups[:4]:
        days = g["days_since_last"]
        when = "hoy" if days == 0 else "ayer" if days == 1 else f"hace {days} días"
        title = short_text(g)
        title = title[:1].lower() + title[1:]
        out.append(finding("rojo" if days <= SERIOUS_RED_DAYS else "ámbar", "serious_alert", f"El coche avisó {when}: {title}",
                           "El propio coche pide revisión o dice que puede dejar de funcionar.",
                           {"código": g["code"], "sistema": (g.get("subsystem") or {}).get("id"), "veces": g.get("occurrences"), "última": g.get("last_seen"), "mensajes": g.get("messages"), "impacto": g.get("impact")},
                           "Pedir revisión antes de un viaje largo; marcar el aviso como resuelto cuando esté atendido.", "directa" if days <= SERIOUS_RED_DAYS else "posible"))
    return out


def standby_trend(standby: dict[str, Any] | None) -> list[dict]:
    """Parked consumption of the last 21 days against the earlier sessions Tessie gave (its own history, no fixed limit)."""
    rows = [s for s in (standby or {}).get("series") or [] if s.get("comparable") and s.get("duration_hours")]
    if not rows:
        return []
    cut = max(s["started_at"] for s in rows) - 21 * 86400
    rate = lambda v: sum(s["battery_drop_percent"] for s in v) / sum(s["duration_hours"] for s in v) * 24
    new, old = [s for s in rows if s["started_at"] >= cut], [s for s in rows if s["started_at"] < cut]
    if len(new) < 5 or len(old) < 8:
        return []
    a, b = rate(old), rate(new)
    if b < a * 1.5 or b - a < 1.2:
        return []
    c = lambda v: f"{v:.1f}".replace(".", ",")
    return [finding("ámbar", "standby_trend", f"Aparcado gasta más que antes: {c(b)} % al día frente a {c(a)} %",
                    "Puede ser el frío, algo enchufado que no deja dormir al coche o una conexión permanente.",
                    {"antes_%_día": round(a, 2), "ahora_%_día": round(b, 2), "reposos": len(new)},
                    "Dejarlo una noche sin nada enchufado y comparar.", "no_directa")]


def _pending_text(*lists: list[dict]) -> str:
    """Name what is pending instead of counting old records: «2132 registros históricos» said nothing."""
    seen: dict[str, dict] = {}
    for group in (g for groups in lists for g in groups):
        seen.setdefault(str(group.get("code")), group)
    groups = sorted(seen.values(), key=lambda g: g.get("days_since_last") if g.get("days_since_last") is not None else 999)
    names = [short_text(g) if g.get("code") else "aviso sin código" for g in groups[:2]]
    more = f" y {len(groups) - 2} más" if len(groups) > 2 else ""
    return f"{'Aviso del coche' if len(groups) == 1 else 'Avisos del coche'} sin atender: {'; '.join(names)}{more}"


def diagnose(
    state: dict[str, Any],
    battery: dict[str, Any],
    alerts: dict[str, Any],
    local_history: list[dict],
    alert_analysis: dict[str, Any] | None = None,
    standby_analysis: dict[str, Any] | None = None,
    charging_analysis: dict[str, Any] | None = None,
    battery_health: dict[str, Any] | None = None,
    now: float | None = None,
) -> dict:
    import time as _time
    now = now or _time.time()
    findings, unavailable = [], []
    cs, climate = state.get("charge_state") or {}, state.get("climate_state") or {}
    found, temperature_check = ck.temperature(state, battery, local_history, finding, now)
    findings.extend(found)
    if temperature_check["estado"] == ck.NONE: unavailable.append("temperaturas mínima/máxima de módulos HV")
    findings.extend(ck.drain(battery, local_history, finding, now))
    ranges = [x["payload"].get("battery_range") for x in local_history if x.get("source")=="battery" and x["payload"].get("battery_level",0)>=90 and x["payload"].get("battery_range")]
    if len(ranges) >= 4:
        old, new = mean(ranges[:max(2,len(ranges)//3)]), mean(ranges[-max(2,len(ranges)//3):])
        change = (new-old)/old*100
        if change <= -10: findings.append(finding("ámbar", "range_trend", f"Autonomía estimada a SOC alto cambió {change:.1f}%", "Tendencia compatible con degradación o cambio de calibración/temperatura; no prueba capacidad real.", {"baseline":old,"recent":new,"samples":len(ranges)}, "Contrastar con battery_health y condiciones equivalentes."))
    if cs.get("charging_state") == "Charging" and cs.get("charger_power") == 0:
        findings.append(finding("ámbar", "charging_power", "Estado Charging con potencia 0 kW", "La carga puede estar interrumpida o negociando; una lectura aislada no confirma avería.", {"charging_state":"Charging","charger_power":0}, "Revisar tensión, corriente y repetir lectura."))
    if climate.get("outside_temp") is not None and abs(climate["outside_temp"]) >= 40:
        findings.append(finding("ámbar", "ambient_temperature", f"Temperatura exterior: {climate['outside_temp']} °C", "Condición extrema que afecta autonomía y carga.", {}, "Acondicionar el vehículo y mantener margen de batería."))
    if standby_analysis is not None and not standby_analysis.get("available", False):
        unavailable.append("historial remoto de inactividad y consumo en reposo")
    if charging_analysis is not None and not charging_analysis.get("available", False):
        unavailable.append("historial remoto de sesiones de carga")
    found, standby_check = ck.standby(standby_analysis, finding, now)
    findings.extend(found)
    found, charging_check = ck.charging(charging_analysis, finding)
    findings.extend(found)
    cells = analyze_cells(local_history)
    findings.extend(cell_findings(cells, finding))
    findings.extend(capacity_finding(local_history, finding))
    findings.extend(standby_trend(standby_analysis))
    if not cells["available"]: unavailable.append("tensión de cada celda (solo con un lector OBD)")
    attended = {g['code']: (g.get('resolution') or {}).get('resolved_at')
                for g in (alert_analysis or {}).get('groups', [])
                if (g.get('resolution') or {}).get('confirmed')}
    tyres = tire_findings(state, alerts, now=now, resolutions=attended)
    findings.extend(tyres)
    alert_analysis = alert_analysis or analyze_alerts(alerts)
    findings.extend(serious_alert_findings(alert_analysis))
    findings.extend(ck.cluster(alert_analysis, finding))
    if alert_analysis["records"]:
        # An alert that already has its own finding is not repeated here.
        told = {f["evidencia"].get("código") for f in findings if f["regla"] == "serious_alert"} - {None}
        unresolved_watch = [
            group for group in alert_analysis.get("groups", [])
            if group.get("code") not in told and not (group.get("resolution") or {}).get("confirmed")
            and counts_for_level(group)
            and (
                # A minor alert last seen one to three months ago is history, not a warning; the serious ones keep their 90 days.
                group.get("status") == "recent_recurrent"
                or (group.get("resolution") or {}).get("reappeared")
            )
        ]
        # Only what is still unattended: an alert the owner already dealt with must not keep the car amber.
        fresh = [g for g in ck.pending(alert_analysis) if g.get("code") not in told and g.get("status") in {"recent", "recent_recurrent"} and (g.get("impact") or g.get("days_since_last") == 0)]
        alert_level = "ámbar" if fresh or unresolved_watch else "verde"
        record_word = "registro histórico" if alert_analysis["records"] == 1 else "registros históricos"
        code_word = "código" if alert_analysis["unique_codes"] == 1 else "códigos"
        recent_code_word = "código" if alert_analysis["recent_unique_codes"] == 1 else "códigos"
        # Driver notices (_u codes: door open, brake to shift) counted as if they were faults.
        notices = alert_analysis.get("recent_driver_notice_codes", 0)
        technical = alert_analysis["recent_unique_codes"] - notices
        technical_text = (f"{technical} {'código técnico' if technical == 1 else 'códigos técnicos'}"
                          + (f" y {notices} {'aviso' if notices == 1 else 'avisos'} al conductor" if notices else ""))
        findings.append(finding(
            alert_level,
            "firmware_alerts",
            _pending_text(fresh, unresolved_watch) if alert_level == "ámbar" else
            f"{alert_analysis['records']} {record_word} agrupados en {alert_analysis['unique_codes']} {code_word}",
            f"{alert_analysis['last_30_days']} registros en 30 días: {technical_text}; {alert_analysis['last_24_hours']} en las últimas 24 horas y {len(unresolved_watch)} grupos requieren vigilancia por recurrencia, impacto o reaparición. El total histórico no representa averías activas.",
            {**{key: alert_analysis[key] for key in ("records", "unique_codes", "last_24_hours", "last_30_days", "last_90_days", "recent_with_impact", "historical_codes", "historical_records")}, "watch_groups": len(unresolved_watch)},
            "Abrir el explorador, revisar recurrencia, impacto y el mensaje asociado a cada código.",
            drive_reason=f"{technical_text} en 30 días; {len(unresolved_watch)} {'grupo requiere' if len(unresolved_watch) == 1 else 'grupos requieren'} vigilancia por recurrencia, impacto o reaparición.",
        ))
    unavailable.append("tensión/estado específico de batería de 12 V (Tessie no documenta un campo universal en estas rutas)")
    findings.sort(
        key=lambda item: (
            RANK.get(str(item.get("nivel")), 0),
            DRIVE_RANK.get(str(item.get("relevancia_conducción")), 1),
        ),
        reverse=True,
    )
    level = max((f["nivel"] for f in findings), key=lambda x:RANK[x], default="verde")
    for item in findings:
        item["confianza"] = CONFIDENCE.get(item["regla"], "media") if not (item["regla"].startswith("hv_cell") and cells.get("samples", 0) >= 5) else "alta"
    checks = [c for c in (temperature_check, *ck.summary(state, battery, cells, tyres, findings, alert_analysis, battery_health, now), charging_check, standby_check) if c]
    order = {ck.ALERT: 0, ck.WATCH: 1, ck.NOTE: 2, ck.OK: 3, ck.NONE: 4}
    checks.sort(key=lambda c: order[c["estado"]])
    return {"comprobaciones":checks,"nivel_global":level,"hechos": {"estado":state.get("state"),"soc":cs.get("battery_level",battery.get("battery_level"))},"hallazgos":findings,"datos_no_disponibles":unavailable,"aviso":"Diagnóstico orientativo, no sustituye inspección ni garantiza evitar averías."}


def safe_to_drive(report: dict, state: dict) -> dict:
    hard = []
    vs = state.get("vehicle_state") or {}
    if state.get("in_service"): hard.append("El vehículo figura en servicio.")
    # Parked with a door open is how anyone gets in; only on the move is it a reason not to drive.
    is_open = any(v for k,v in vs.items() if k in {"df","dr","pf","pr","ft","rt"} and v)
    moving = (state.get("drive_state") or {}).get("shift_state") in {"D", "R", "N"}
    if is_open and moving: hard.append("Hay una puerta o maletero abierto.")
    if report["nivel_global"] == "rojo": hard.append("El diagnóstico contiene al menos un hallazgo rojo.")
    findings = report.get("hallazgos")
    caution_reasons = (
        [
            str(item.get("motivo_conducción") or item.get("hecho_observado"))
            for item in findings
            if item.get("nivel") == "ámbar" and item.get("relevancia_conducción") != "no_directa"
        ]
        if isinstance(findings, list)
        else []
    )
    relevant_amber = (
        report.get("nivel_global") == "ámbar"
        and (
            not isinstance(findings, list)
            or bool(caution_reasons)
        )
    )
    if is_open and not moving: caution_reasons.append("Hay una puerta o maletero abierto: ciérralo antes de salir.")
    relevant_amber = relevant_amber or (is_open and not moving)
    return {"recomendación":"NO CONDUCIR" if hard else ("PRECAUCIÓN" if relevant_amber else "SIN BLOQUEOS OBSERVADOS"),"motivos":hard if hard else caution_reasons,"alcance":"Solo usa datos remotos disponibles; no certifica seguridad mecánica, neumáticos, frenos, dirección ni batería de 12 V."}
