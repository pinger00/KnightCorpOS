from __future__ import annotations

import time
from collections import defaultdict
from typing import Any

from .subsystems import classify_alert


DAY = 86_400

# Tesla's code letter says what an alert is: _u = a notice to the driver («press the brake to shift», «door
# open», «key not inside»), _w = warning, _f = fault. Notices are the car working as designed; Guardian put
# «Frenos y dirección: revisión recomendada» for pressing P without the brake. They are still listed, but never
# raise a level. MCU_w056_BrakeShiftRequired is a w with the same meaning as DI_u001_brakeShiftReq.
_NOTICE_W = {"MCU_w056_BrakeShiftRequired"}

# Some _u codes are not about the driver: BMS_u018 («the BMS detects a condition internal to the battery», cells out of
# balance) can come months before a pack fails. The code list covers what the letter hides; the messages («Schedule
# service», «PULL OVER») cover the rest.
_TECHNICAL_U = {"BMS_u018_SOC_Imbalance_Limiting", "BMS_u008_limpMode"}
_SERVICE = ("schedule service", "service is required", "service required", "pull over", "may not restart", "unable to start vehicle")


def asks_for_service(messages: Any) -> bool:
    text = " ".join(_messages(messages)).lower()
    return any(phrase in text for phrase in _SERVICE)


def is_serious(code: Any, messages: Any) -> bool:
    """The car itself says it needs a workshop or may leave you stranded."""
    return str(code or "") in _TECHNICAL_U or asks_for_service(messages)


# What the car says in English, short, for a panel or a spoken line. Anything not here keeps the car's own message.
SHORT_ES = {
    "BMS_u018_SOC_Imbalance_Limiting": "Celdas de la batería desequilibradas", "BMS_u008_limpMode": "Batería en modo de emergencia",
    "THC_w0105_coolantBottleLowLevel": "Refrigerante bajo", "DI_w124_cruiseFault": "Crucero desactivado por fallo",
    "GTW_w036_epasMia": "Asistencia de dirección reducida", "MCU_w004_TouchScreenError": "La pantalla táctil no responde",
    "CHG_f035_pilotRationality": "Error de comunicación con el cargador", "CHG_f018_hwLineOC": "No pudo cargar: exceso de corriente",
    "SEC_w001_key1BatteryLow": "Pila de la llave baja", "MCU_w105_applyingConfigChange": "Cambio de configuración pendiente",
    "PLCRLY_a132_contractAuthTimeout": "El punto de carga pedía identificación",
    "CHG_f083_allPhasesFaulted": "No pudo cargar: mala red eléctrica", "CHGS_f083_allPhasesFaulted": "No pudo cargar: mala red (2.º cargador)",
    "GTW_w174_Replace12VBattery": "Cambiar la batería de 12 V", "DI_w126_limpMode": "Potencia reducida",
    "MCU_w010_TPMS_globalSoftWarn": "Presión baja en los neumáticos", "BMS_w176_ReplaceSmartFuseNow": "Hay que cambiar el fusible de la batería",
}
_MESSAGES_ES = {"service is required": "requiere revisión", "schedule service": "pide cita de taller", "pull over safely": "pide parar en lugar seguro",
                "vehicle may not restart": "puede no volver a arrancar", "unable to start vehicle": "no puede arrancar", "unable to drive": "no puede circular",
                "power reduced": "potencia reducida", "vehicle shutting down": "el coche se está apagando"}


def short_text(group: dict[str, Any]) -> str:
    if group.get("code") in SHORT_ES:
        return SHORT_ES[group["code"]]
    message = (group.get("messages") or [str(group.get("code"))])[0]
    text = _MESSAGES_ES.get(message.lower().rstrip("."))
    return f"{(group.get('subsystem') or {}).get('label') or 'Coche'}: {text}" if text else message


def is_driver_notice(code: Any, messages: Any = None) -> bool:
    import re
    code = str(code or "")
    if code in _TECHNICAL_U or asks_for_service(messages):
        return False
    return code in _NOTICE_W or re.search(r"_u\d{3,4}_", code) is not None


def _timestamp(value: Any) -> int | None:
    try:
        parsed = float(value)
    except (TypeError, ValueError):
        return None
    if parsed > 100_000_000_000:
        parsed /= 1000
    return int(parsed) if parsed > 0 else None


def _messages(value: Any) -> list[str]:
    if isinstance(value, list):
        return [str(item).strip() for item in value if str(item).strip()]
    if isinstance(value, str) and value.strip():
        return [value.strip()]
    return []


def _status(days_since: int | None, recent_count: int) -> tuple[str, str]:
    if days_since is None:
        return "unknown", "Fecha no disponible"
    if days_since <= 30 and recent_count >= 2:
        return "recent_recurrent", "Recurrente reciente"
    if days_since <= 30:
        return "recent", "Observada recientemente"
    if days_since <= 90:
        return "watch", "En vigilancia"
    if days_since > 365:
        return "historical", "Histórica · más de 1 año"
    return "quiet", "Sin recurrencia reciente"


def _trend(recent: int, prior_90: int) -> tuple[str, str]:
    monthly_before = prior_90 / 3
    if recent >= 3 and recent > max(1, monthly_before * 1.5):
        return "rising", "Más frecuente que en los 90 días anteriores"
    if prior_90 >= 3 and recent < monthly_before * 0.5:
        return "falling", "Menos frecuente que antes"
    if recent or prior_90:
        return "stable", "Frecuencia sin cambio claro"
    return "insufficient", "Sin base reciente para comparar"


def _recommendation(messages: list[str], impact: str, status: str) -> str:
    joined = " ".join(messages).lower()
    if status == "historical" and ("schedule service" in joined or "service is required" in joined):
        return "Alerta histórica cuyo mensaje pedía servicio: comprobar en facturas o historial si fue atendida; si no consta, comentarla en la próxima revisión."
    if status == "historical":
        return "Mantenerla en el historial. No requiere una acción actual por antigüedad, salvo que reaparezca o exista un síntoma relacionado."
    if "schedule service" in joined or "service is required" in joined:
        return "Conservar el código y solicitar servicio; el propio mensaje del vehículo lo recomienda."
    if "press and hold scroll wheels" in joined:
        return "Probar el reinicio con las dos ruedas del volante indicado por el vehículo; si reaparece, solicitar revisión."
    if "try a different station" in joined or "check power source" in joined:
        return "Comprobar la alimentación y repetir en otro punto de carga; si ocurre en varios cargadores, revisar coche y cable."
    if "replace" in joined and "battery" in joined:
        return "Seguir el manual para sustituir la batería indicada y comprobar si el código deja de repetirse."
    if impact:
        return "Revisar el impacto publicado y consultar servicio si reaparece, especialmente antes de un viaje largo."
    if status == "quiet":
        return "No hay recurrencia reciente; conservar el código y vigilar si vuelve a aparecer."
    return "Anotar las condiciones en las que aparece y seguir el mensaje del vehículo; si se repite sin una causa contextual, solicitar revisión."


def _context_for(timestamp: int | None, samples: list[dict[str, Any]], max_gap: int = 12 * 3600) -> dict[str, Any] | None:
    if timestamp is None:
        return None
    candidates = [row for row in samples if row.get("source") == "state" and isinstance(row.get("payload"), dict)]
    if not candidates:
        return None
    nearest = min(candidates, key=lambda row: abs(int(row.get("captured_at") or 0) - timestamp))
    captured_at = int(nearest.get("captured_at") or 0)
    gap = abs(captured_at - timestamp)
    if not captured_at or gap > max_gap:
        return None
    state = nearest["payload"]
    charge = state.get("charge_state") or {}
    climate = state.get("climate_state") or {}
    drive = state.get("drive_state") or {}
    values = {
        "soc": charge.get("battery_level"),
        "charging_state": charge.get("charging_state"),
        "charger_power_kw": charge.get("charger_power"),
        "outside_temp_c": climate.get("outside_temp"),
        "inside_temp_c": climate.get("inside_temp"),
        "shift_state": drive.get("shift_state"),
        "vehicle_state": state.get("state"),
    }
    return {
        "matched": True,
        "captured_at": captured_at,
        "gap_seconds": gap,
        "values": {key: value for key, value in values.items() if value is not None},
        "caveat": "Captura local cercana en el tiempo; correlación temporal, no prueba de causalidad.",
    }


def analyze_alerts(
    payload: Any,
    *,
    now: int | None = None,
    resolutions: dict[str, dict[str, Any]] | None = None,
    context_samples: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    rows = payload.get("results", []) if isinstance(payload, dict) else []
    rows = [row for row in rows if isinstance(row, dict)]
    now = int(now or time.time())
    resolutions = resolutions or {}
    grouped: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for row in rows:
        code = str(row.get("name") or row.get("code") or row.get("alert_name") or "SIN_CODIGO")
        grouped[code].append(row)

    groups: list[dict[str, Any]] = []
    all_timestamps = [timestamp for row in rows if (timestamp := _timestamp(row.get("timestamp"))) is not None]
    for code, items in grouped.items():
        dated = [(stamp, row) for row in items if (stamp := _timestamp(row.get("timestamp"))) is not None]
        dated.sort(key=lambda pair: pair[0])
        latest = dated[-1][1] if dated else items[-1]
        first_seen = dated[0][0] if dated else None
        last_seen = dated[-1][0] if dated else None
        last_30 = sum(1 for stamp, _ in dated if stamp >= now - 30 * DAY)
        last_90 = sum(1 for stamp, _ in dated if stamp >= now - 90 * DAY)
        prior_90 = sum(1 for stamp, _ in dated if now - 120 * DAY <= stamp < now - 30 * DAY)
        days_since = max(0, (now - last_seen) // DAY) if last_seen else None
        status, status_label = _status(days_since, last_30)
        trend, trend_label = _trend(last_30, prior_90)
        messages = _messages(latest.get("customer_facing_messages"))
        impact = str(latest.get("impact") or "").strip()
        local_resolution = resolutions.get(code) or {}
        resolved_at = _timestamp(local_resolution.get("resolved_at"))
        reappeared = bool(resolved_at and last_seen and last_seen > resolved_at)
        user_confirmed = bool(resolved_at and not reappeared)
        if reappeared:
            resolution = {
                "confirmed": False,
                "reappeared": True,
                "label": "Reapareció después de marcarla como atendida",
                "explanation": f"Se marcó como atendida el {resolved_at}, pero existe una ocurrencia posterior.",
                "resolved_at": resolved_at,
                "note": str(local_resolution.get("note") or ""),
                "source": "usuario",
            }
        elif user_confirmed:
            resolution = {
                "confirmed": True,
                "reappeared": False,
                "label": "Marcada como atendida",
                "explanation": "Confirmación local del usuario; Guardián la reabrirá si Tessie registra una ocurrencia posterior.",
                "resolved_at": resolved_at,
                "note": str(local_resolution.get("note") or ""),
                "source": "usuario",
            }
        else:
            resolution = {
                "confirmed": False,
                "reappeared": False,
                "label": "Histórica; resolución no confirmada" if status == "historical" else "Resolución no confirmada",
                "explanation": (
                    f"Su última aparición fue hace {days_since} días; se archiva como histórica, pero Tessie no confirma que fuese reparada."
                    if status == "historical"
                    else f"No se repite desde hace {days_since} días, pero Tessie no publica un estado de resolución."
                    if days_since is not None and days_since > 30
                    else "Tessie no publica un estado de resolución; la recurrencia es la señal disponible."
                ),
                "resolved_at": None,
                "note": "",
                "source": "inferencia",
            }
        groups.append({
            "code": code,
            "driver_notice": is_driver_notice(code, messages),
            "serious": is_serious(code, messages) and not is_driver_notice(code, messages),
            "occurrences": len(items),
            "first_seen": first_seen,
            "last_seen": last_seen,
            "days_since_last": days_since,
            "last_30_days": last_30,
            "last_90_days": last_90,
            "previous_90_days": prior_90,
            "status": status,
            "status_label": status_label,
            "trend": trend,
            "trend_label": trend_label,
            "description": str(latest.get("description") or "").strip(),
            "impact": impact,
            "messages": messages,
            "audiences": latest.get("audiences") or [],
            "models": latest.get("models") or [],
            "recent_fleet_count": latest.get("recent_fleet_count"),
            "incidence_rate": latest.get("incidence_rate"),
            "recommendation": _recommendation(messages, impact, status),
            "resolution": resolution,
            "subsystem": classify_alert(code, str(latest.get("description") or ""), messages),
            "context": _context_for(last_seen, context_samples or []),
        })

    status_order = {"recent_recurrent": 0, "recent": 1, "watch": 2, "quiet": 3, "historical": 4, "unknown": 5}
    groups.sort(key=lambda item: (
        status_order.get(item["status"], 5),
        not bool(item["impact"]),
        -(item["last_seen"] or 0),
        -item["occurrences"],
    ))
    recent_rows = [row for row in rows if (_timestamp(row.get("timestamp")) or 0) >= now - 30 * DAY]
    recent_with_impact = [row for row in recent_rows if str(row.get("impact") or "").strip()
                          and not is_driver_notice(row.get("name") or row.get("code"), row.get("customer_facing_messages"))]
    return {
        "records": len(rows),
        "unique_codes": len(groups),
        "oldest": min(all_timestamps) if all_timestamps else None,
        "newest": max(all_timestamps) if all_timestamps else None,
        "last_24_hours": sum(1 for stamp in all_timestamps if stamp >= now - DAY),
        "last_24_hours_technical": sum(1 for row in rows if (_timestamp(row.get("timestamp")) or 0) >= now - DAY
                                       and not is_driver_notice(row.get("name") or row.get("code"), row.get("customer_facing_messages"))),
        "recent_driver_notice_codes": len({str(row.get("name") or row.get("code")) for row in recent_rows
                                           if is_driver_notice(row.get("name") or row.get("code"), row.get("customer_facing_messages"))}),
        "last_30_days": len(recent_rows),
        "last_90_days": sum(1 for stamp in all_timestamps if stamp >= now - 90 * DAY),
        "recent_unique_codes": len({str(row.get("name") or row.get("code") or "SIN_CODIGO") for row in recent_rows}),
        "recent_with_impact": len(recent_with_impact),
        "historical_codes": sum(1 for item in groups if item["status"] == "historical"),
        "historical_records": sum(item["occurrences"] for item in groups if item["status"] == "historical"),
        "groups": groups,
        "limitations": [
            "El endpoint es un historial de ocurrencias, no una lista de averías activas.",
            "Tessie no publica aquí un indicador explícito de alerta resuelta.",
            "La ausencia de recurrencia permite vigilar una posible resolución, pero no demostrarla.",
            "Un código pasa a Históricas cuando su última aparición supera los 365 días.",
        ],
    }
