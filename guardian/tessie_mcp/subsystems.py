from __future__ import annotations

from collections import defaultdict
from typing import Any


SYSTEMS = (
    {"id": "hv_battery", "label": "Batería de alta tensión", "short": "Batería HV", "description": "Carga, autonomía, tensión y temperatura del pack cuando Tessie las publica."},
    {"id": "charging", "label": "Sistema de carga", "short": "Carga", "description": "Estado de carga, potencia y códigos publicados relacionados con el conector o el cargador."},
    {"id": "thermal", "label": "Gestión térmica", "short": "Térmico", "description": "Temperaturas disponibles, climatización y alertas térmicas o de refrigeración."},
    {"id": "low_voltage", "label": "Batería de baja tensión", "short": "Baja tensión", "description": "Solo se evalúa si existe un campo o una alerta que mencione explícitamente la batería auxiliar."},
    {"id": "drive", "label": "Conducción y propulsión", "short": "Propulsión", "description": "Estado de marcha y alertas asociadas a la conducción; no sustituye una prueba dinámica."},
    {"id": "brakes_steering", "label": "Frenos y dirección", "short": "Frenos/dirección", "description": "Cobertura limitada a alertas remotas que mencionen expresamente estos sistemas."},
    {"id": "tires", "label": "Neumáticos y TPMS", "short": "Neumáticos", "description": "Presiones publicadas y alertas TPMS, sin inventar umbrales del fabricante."},
    {"id": "suspension", "label": "Suspensión", "short": "Suspensión", "description": "La presencia de suspensión neumática no demuestra su estado; hacen falta señales o alertas."},
    {"id": "access_security", "label": "Acceso y seguridad", "short": "Acceso", "description": "Cierre, puertas, maleteros, llaves y alarmas que el vehículo publique."},
    {"id": "vehicle_network", "label": "Red y electrónica del vehículo", "short": "Red del vehículo", "description": "Estado remoto, software y códigos de la pasarela electrónica."},
    {"id": "infotainment", "label": "Pantalla e infoentretenimiento", "short": "Infoentretenimiento", "description": "Códigos de la unidad multimedia y versión de software visible."},
    {"id": "other", "label": "Otros códigos", "short": "Otros", "description": "Alertas que no se asignan sin una señal textual o de prefijo suficientemente clara."},
)

SYSTEM_BY_ID = {item["id"]: item for item in SYSTEMS}
PREFIXES = {
    "BMS": "hv_battery",
    "CHG": "charging",
    "THC": "thermal",
    "DI": "drive",
    "SEC": "access_security",
    "GTW": "vehicle_network",
    "MCU": "infotainment",
}


def classify_alert(code: str, description: str = "", messages: list[str] | None = None) -> dict[str, str]:
    """Conservative, explainable grouping; this is not an official severity map."""
    combined = " ".join([str(code), str(description), *(messages or [])]).lower()
    keyword_groups = (
        ("low_voltage", ("12v", "12 v", "low voltage battery", "auxiliary battery")),
        ("tires", ("tpms", "tire pressure", "tyre pressure")),
        ("brakes_steering", ("brake", "braking", "steering", "power steering", "anti-lock")),
        ("suspension", ("suspension",)),
    )
    for system_id, keywords in keyword_groups:
        keyword = next((item for item in keywords if item in combined), None)
        if keyword:
            return {
                "id": system_id,
                "label": SYSTEM_BY_ID[system_id]["label"],
                "basis": f"Texto publicado contiene «{keyword}»",
                "confidence": "inferencia",
            }
    prefix = str(code).split("_", 1)[0].upper()
    system_id = PREFIXES.get(prefix, "other")
    return {
        "id": system_id,
        "label": SYSTEM_BY_ID[system_id]["label"],
        "basis": f"Prefijo de código {prefix}" if system_id != "other" else "Sin clasificación prudente disponible",
        "confidence": "inferencia" if system_id != "other" else "no_disponible",
    }


def _value(value: Any, suffix: str = "") -> str:
    if isinstance(value, bool):
        return "Sí" if value else "No"
    labels = {
        "online": "En línea", "asleep": "Dormido", "offline": "Sin conexión",
        "Charging": "Cargando", "Complete": "Carga completa", "Disconnected": "Desconectado",
        "Stopped": "Carga detenida", "P": "Aparcado", "D": "En marcha", "R": "Marcha atrás",
    }
    if isinstance(value, str) and value in labels:
        return labels[value]
    if isinstance(value, float):
        return f"{value:.1f}{suffix}"
    return f"{value}{suffix}"


def _fact(items: list[dict[str, str]], label: str, value: Any, source: str, suffix: str = "") -> bool:
    if value is None:
        return False
    items.append({"kind": "hecho", "label": label, "value": _value(value, suffix), "source": source})
    return True


def _walk_explicit_low_voltage(data: Any, prefix: str = "") -> list[tuple[str, Any]]:
    found: list[tuple[str, Any]] = []
    if not isinstance(data, dict):
        return found
    for key, value in data.items():
        path = f"{prefix}.{key}" if prefix else str(key)
        normalized = str(key).lower().replace("-", "_")
        if any(marker in normalized for marker in ("12v", "12_v", "lv_battery", "low_voltage")) and not isinstance(value, (dict, list)):
            found.append((path, value))
        elif isinstance(value, dict):
            found.extend(_walk_explicit_low_voltage(value, path))
    return found


def _direct_evidence(
    system_id: str,
    state: dict[str, Any],
    battery: dict[str, Any],
    battery_health: dict[str, Any] | None = None,
) -> tuple[list[dict[str, str]], bool, list[str]]:
    items: list[dict[str, str]] = []
    missing: list[str] = []
    health_signal = False
    charge = state.get("charge_state") or {}
    climate = state.get("climate_state") or {}
    drive = state.get("drive_state") or {}
    vehicle = state.get("vehicle_state") or {}
    config = state.get("vehicle_config") or {}
    health = (battery_health or {}).get("latest") or {}

    if system_id == "hv_battery":
        health_signal |= _fact(items, "SOC", charge.get("battery_level", battery.get("battery_level")), "state.charge_state", " %")
        miles = charge.get("battery_range", battery.get("battery_range"))
        km = round(float(miles) * 1.609344, 1) if isinstance(miles, (int, float)) and not isinstance(miles, bool) else miles
        health_signal |= _fact(items, "Autonomía estimada", km, "state.charge_state (millas → km)", " km")
        health_signal |= _fact(items, "Salud calculada por Tessie", health.get("health_percent"), "Tessie battery_health", " %")
        health_signal |= _fact(items, "Degradación calculada por Tessie", health.get("degradation_percent"), "Tessie battery_health", " %")
        health_signal |= _fact(items, "Capacidad estimada BMS", health.get("capacity"), "Tessie battery_health", " kWh")
        health_signal |= _fact(items, "Capacidad original usada por Tessie", health.get("original_capacity"), "Tessie battery_health", " kWh")
        health_signal |= _fact(items, "Autonomía máxima calculada", health.get("max_range"), "Tessie battery_health", " km")
        health_signal |= _fact(items, "Tensión del pack", battery.get("pack_voltage"), "battery", " V")
        health_signal |= _fact(items, "Corriente del pack", battery.get("pack_current"), "battery", " A")
        if battery.get("module_temp_min") is not None and battery.get("module_temp_max") is not None:
            spread = float(battery["module_temp_max"]) - float(battery["module_temp_min"])
            health_signal |= _fact(items, "Dispersión térmica", spread, "battery", " °C")
        else:
            missing.append("Temperaturas mínima y máxima de módulos HV")
    elif system_id == "charging":
        health_signal |= _fact(items, "Estado", charge.get("charging_state"), "state.charge_state")
        health_signal |= _fact(items, "Potencia", charge.get("charger_power"), "state.charge_state", " kW")
        health_signal |= _fact(items, "Límite configurado", charge.get("charge_limit_soc"), "state.charge_state", " %")
    elif system_id == "thermal":
        health_signal |= _fact(items, "Temperatura exterior", climate.get("outside_temp"), "state.climate_state", " °C")
        health_signal |= _fact(items, "Temperatura interior", climate.get("inside_temp"), "state.climate_state", " °C")
        _fact(items, "Climatización activa", climate.get("is_climate_on"), "state.climate_state")
        if battery.get("module_temp_min") is not None and battery.get("module_temp_max") is not None:
            health_signal = True
            _fact(items, "Módulos HV", f"{battery['module_temp_min']}–{battery['module_temp_max']} °C", "battery")
    elif system_id == "low_voltage":
        explicit = _walk_explicit_low_voltage(state) + _walk_explicit_low_voltage(battery)
        for path, value in explicit[:4]:
            health_signal |= _fact(items, path, value, "campo explícito")
        if not explicit:
            missing.append("Tessie no ha entregado un campo explícito de batería auxiliar/12 V")
    elif system_id == "drive":
        health_signal |= _fact(items, "Marcha", drive.get("shift_state"), "state.drive_state")
        health_signal |= _fact(items, "Potencia instantánea", drive.get("power"), "state.drive_state", " kW")
    elif system_id == "brakes_steering":
        missing.append("Sin medida remota directa de desgaste, líquido, asistencia o fuerza de frenado")
    elif system_id == "tires":
        pressures = (("Delantero izq.", "tpms_pressure_fl"), ("Delantero der.", "tpms_pressure_fr"), ("Trasero izq.", "tpms_pressure_rl"), ("Trasero der.", "tpms_pressure_rr"))
        for label, key in pressures:
            health_signal |= _fact(items, label, vehicle.get(key), f"state.vehicle_state.{key}")
        if not health_signal:
            missing.append("Presiones TPMS no publicadas en esta lectura")
    elif system_id == "suspension":
        if config.get("has_air_suspension") is not None:
            _fact(items, "Suspensión neumática instalada", config.get("has_air_suspension"), "state.vehicle_config")
        missing.append("La configuración no aporta una medida del estado de la suspensión")
    elif system_id == "access_security":
        health_signal |= _fact(items, "Bloqueado", vehicle.get("locked"), "state.vehicle_state")
        open_parts = [key for key in ("df", "dr", "pf", "pr", "ft", "rt") if vehicle.get(key)]
        health_signal |= _fact(items, "Aberturas detectadas", ", ".join(open_parts) if open_parts else "Ninguna en esta lectura", "state.vehicle_state")
    elif system_id == "vehicle_network":
        health_signal |= _fact(items, "Estado remoto", state.get("state"), "state")
        _fact(items, "Software", vehicle.get("car_version"), "state.vehicle_state")
    elif system_id == "infotainment":
        _fact(items, "Software", vehicle.get("car_version"), "state.vehicle_state")
        missing.append("Sin telemetría directa de rendimiento de pantalla o MCU")
    return items, health_signal, missing


FINDING_SYSTEM = {
    "hv_temperature_spread": "hv_battery",
    "standby_drain": "hv_battery",
    "standby_outlier": "hv_battery",
    "range_trend": "hv_battery",
    "charging_power": "charging",
    "charge_transfer_outlier": "charging",
    "ambient_temperature": "thermal",
    # These were missing, so a low tyre or a weak cell left its own system in green.
    "hv_cell_spread": "hv_battery", "hv_cell_weak": "hv_battery", "hv_cell_trend": "hv_battery", "capacity_trend": "hv_battery",
    "standby_trend": "hv_battery", "tire_pressure": "tires", "tire_alert_recent": "tires",
}


def counts_for_level(group: dict[str, Any]) -> bool:
    """Driver notices (_u codes) and alerts the rules found isolated with no effect (alert_evidence.py) stay
    listed but never raise a level."""
    if group.get("driver_notice"):
        return False
    # A serious one counts even alone: the first cell-imbalance alert can come alone, months ahead.
    return bool(group.get("serious")) or not (group.get("evidence") or {}).get("isolated_no_effect")


def build_subsystems(
    state: dict[str, Any],
    battery: dict[str, Any],
    alert_analysis: dict[str, Any],
    findings: list[dict[str, Any]],
    battery_health: dict[str, Any] | None = None,
) -> dict[str, Any]:
    alert_groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for group in alert_analysis.get("groups", []):
        system_id = (group.get("subsystem") or {}).get("id") or "other"
        alert_groups[system_id].append(group)
    finding_groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for item in findings:
        # An alert finding (serious_alert, alert_cluster) carries the system of its own code.
        system_id = FINDING_SYSTEM.get(str(item.get("regla"))) or (item.get("evidencia") or {}).get("sistema")
        if system_id:
            finding_groups[system_id].append(item)

    rows: list[dict[str, Any]] = []
    for definition in SYSTEMS:
        system_id = definition["id"]
        evidence, health_signal, missing = _direct_evidence(system_id, state, battery, battery_health)
        groups = alert_groups.get(system_id, [])
        # Driver notices and alerts found isolated with no effect stay listed but never raise the level.
        technical = [g for g in groups if counts_for_level(g)]
        related_findings = finding_groups.get(system_id, [])
        unresolved_recent = [g for g in technical if g.get("last_30_days", 0) and not (g.get("resolution") or {}).get("confirmed")]
        reappeared = [g for g in technical if (g.get("resolution") or {}).get("reappeared")]
        recent_impact = [g for g in technical if g.get("last_90_days", 0) and g.get("impact") and not (g.get("resolution") or {}).get("confirmed")]
        recurrent = [g for g in unresolved_recent if g.get("occurrences", 0) > 1]
        levels = [str(item.get("nivel")) for item in related_findings]
        if "rojo" in levels:
            level, status, explanation = "rojo", "Atención prioritaria", "Una regla diagnóstica ha alcanzado el nivel rojo con los datos remotos disponibles."
        elif "ámbar" in levels or recent_impact or reappeared:
            level, status, explanation = "ámbar", "Revisión recomendada", "Hay una señal explicada, una alerta con impacto reciente o una alerta que reapareció."
        elif unresolved_recent or recurrent:
            level, status, explanation = "ámbar", "Vigilar", "Existen códigos recientes sin confirmar como atendidos; la recurrencia determina la prioridad."
        elif health_signal or groups:
            level, status, explanation = "verde", "Sin señal reciente sin atender", "No se observa una señal reciente pendiente, pero esto no certifica el estado físico del subsistema."
        else:
            level, status, explanation = "neutral", "Sin cobertura remota", "Tessie no ha aportado una señal suficiente para evaluar este subsistema."

        rows.append({
            **definition,
            "level": level,
            "status": status,
            "explanation": explanation,
            "health_signal_available": health_signal,
            "evidence": evidence[:10],
            "missing": missing,
            "alerts": {
                "codes": len(groups),
                "records": sum(int(group.get("occurrences", 0)) for group in groups),
                "recent_codes": len(unresolved_recent),
                "historical_codes": sum(1 for group in groups if group.get("status") == "historical"),
                "attended_codes": sum(1 for group in groups if (group.get("resolution") or {}).get("confirmed")),
                "reappeared_codes": len(reappeared),
                "items": [{
                    "code": group.get("code"),
                    "status": group.get("status_label"),
                    "last_seen": group.get("last_seen"),
                    "occurrences": group.get("occurrences"),
                    "resolved": bool((group.get("resolution") or {}).get("confirmed")),
                } for group in groups[:8]],
            },
            "findings": related_findings,
        })

    timeline: list[dict[str, Any]] = []
    for group in alert_analysis.get("groups", []):
        subsystem = group.get("subsystem") or classify_alert(str(group.get("code") or ""))
        if group.get("last_seen"):
            timeline.append({
                "timestamp": group["last_seen"],
                "type": "alert",
                "code": group.get("code"),
                "subsystem_id": subsystem.get("id"),
                "subsystem": subsystem.get("label"),
                "title": "Última observación del código",
                "detail": group.get("status_label"),
                "level": "ámbar" if group.get("last_30_days") and not group.get("driver_notice") and not (group.get("resolution") or {}).get("confirmed") else "neutral",
            })
        resolution = group.get("resolution") or {}
        if resolution.get("resolved_at"):
            timeline.append({
                "timestamp": resolution["resolved_at"],
                "type": "repair",
                "code": group.get("code"),
                "subsystem_id": subsystem.get("id"),
                "subsystem": subsystem.get("label"),
                "title": "Marcada como atendida" if resolution.get("confirmed") else "Atención previa; el código reapareció",
                "detail": resolution.get("note") or "Sin nota de reparación",
                "level": "verde" if resolution.get("confirmed") else "ámbar",
            })
    timeline.sort(key=lambda item: int(item.get("timestamp") or 0), reverse=True)
    visible_rows = [row for row in rows if row["id"] != "other" or row["alerts"]["codes"]]
    return {
        "summary": {
            "total": len(visible_rows),
            "with_remote_evidence": sum(1 for row in visible_rows if row["health_signal_available"] or row["alerts"]["codes"]),
            "attention": sum(1 for row in visible_rows if row["level"] == "rojo"),
            "watch": sum(1 for row in visible_rows if row["level"] == "ámbar"),
            "unavailable": sum(1 for row in visible_rows if row["level"] == "neutral"),
        },
        "systems": visible_rows,
        "timeline": timeline[:40],
        "method": [
            "Las familias se asignan por texto explícito o prefijo del código; es una clasificación explicable de Guardián, no una severidad oficial de Tesla.",
            "Verde significa que no hay una señal reciente pendiente dentro de la cobertura remota, no que el componente esté certificado como sano.",
            "Sin cobertura remota se mantiene visible para no convertir un dato ausente en un estado normal.",
        ],
    }
