from __future__ import annotations

from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from typing import Any


@dataclass(frozen=True)
class CommandCapability:
    action: str
    label: str
    category: str
    endpoint: str
    description: str
    allowed: tuple[str, ...] = ()
    required: tuple[str, ...] = ()
    legacy_2013: str = "verificar"
    route_kind: str = "command"

    def public(self) -> dict[str, Any]:
        return asdict(self)


def command(
    action: str,
    label: str,
    category: str,
    description: str,
    *,
    endpoint: str | None = None,
    allowed: tuple[str, ...] = (),
    required: tuple[str, ...] = (),
    legacy_2013: str = "verificar",
    route_kind: str = "command",
) -> CommandCapability:
    return CommandCapability(
        action=action,
        label=label,
        category=category,
        endpoint=endpoint or action,
        description=description,
        allowed=allowed,
        required=required,
        legacy_2013=legacy_2013,
        route_kind=route_kind,
    )


# Inventario contrastado con el OpenAPI oficial de Tessie. ``legacy_2013`` no es
# una promesa de Tesla: solo evita presentar como segura una función que depende
# del hardware, firmware, región o retrofit de un vehículo concreto.
COMMAND_CAPABILITIES = (
    command("wake", "Despertar vehículo", "Vehículo", "Solicita una conexión en vivo; puede aumentar el consumo en reposo.", legacy_2013="esperable", route_kind="wake"),
    command("lock", "Bloquear", "Seguridad", "Bloquea el vehículo.", legacy_2013="esperable"),
    command("unlock", "Desbloquear", "Seguridad", "Desbloquea el vehículo.", legacy_2013="esperable"),
    command("activate_front_trunk", "Abrir maletero delantero", "Accesos", "Acciona el maletero delantero; no puede cerrarlo.", legacy_2013="esperable"),
    command("activate_rear_trunk", "Accionar maletero trasero", "Accesos", "Acciona el portón trasero si el vehículo lo admite.", legacy_2013="verificar"),
    command("open_tonneau", "Abrir cubierta de caja", "Otros modelos", "Abre la cubierta de la caja de carga.", legacy_2013="no_aplicable"),
    command("close_tonneau", "Cerrar cubierta de caja", "Otros modelos", "Cierra la cubierta de la caja de carga.", legacy_2013="no_aplicable"),
    command("vent_windows", "Ventilar ventanas", "Accesos", "Ventila todas las ventanas.", legacy_2013="verificar"),
    command("close_windows", "Cerrar ventanas", "Accesos", "Cierra todas las ventanas si el vehículo y la región lo permiten.", legacy_2013="verificar"),
    command("start_climate", "Encender climatización", "Clima", "Enciende el clima y preacondiciona la batería.", legacy_2013="esperable"),
    command("stop_climate", "Apagar climatización", "Clima", "Apaga el sistema de climatización.", legacy_2013="esperable"),
    command("set_temperatures", "Ajustar temperatura", "Clima", "Ajusta la temperatura del habitáculo entre 15 y 28 °C.", allowed=("temperature",), required=("temperature",), legacy_2013="esperable"),
    command("set_seat_heat", "Calefacción de asiento", "Clima", "Ajusta el nivel de calefacción de un asiento.", allowed=("seat", "level"), required=("seat",), legacy_2013="verificar"),
    command("set_seat_cool", "Refrigeración de asiento", "Otros modelos", "Ajusta la refrigeración de un asiento equipado.", allowed=("seat", "level"), required=("seat",), legacy_2013="no_aplicable"),
    command("start_max_defrost", "Iniciar descongelación máxima", "Clima", "Enciende la descongelación a máxima potencia.", legacy_2013="esperable"),
    command("stop_max_defrost", "Detener descongelación máxima", "Clima", "Detiene la descongelación máxima.", legacy_2013="esperable"),
    command("start_steering_wheel_heater", "Calentar volante", "Clima", "Enciende el calentador del volante equipado.", legacy_2013="verificar"),
    command("stop_steering_wheel_heater", "Apagar calentador de volante", "Clima", "Apaga el calentador del volante.", legacy_2013="verificar"),
    command("set_cabin_overheat_protection", "Protección de sobretemperatura", "Clima", "Configura la protección de sobretemperatura del habitáculo.", allowed=("on", "fan_only"), required=("on",), legacy_2013="verificar"),
    command("set_cop_temp", "Umbral de sobretemperatura", "Clima", "Selecciona el umbral bajo, medio o alto.", allowed=("cop_temp",), required=("cop_temp",), legacy_2013="verificar"),
    command("set_bioweapon_mode", "Modo defensa biológica", "Otros modelos", "Activa o desactiva el modo de defensa biológica.", allowed=("on",), required=("on",), legacy_2013="no_aplicable"),
    command("set_climate_keeper_mode", "Mantener clima / Perro / Acampada", "Clima", "Selecciona el modo de conservación del clima.", allowed=("mode",), required=("mode",), legacy_2013="verificar"),
    command("start_charging", "Iniciar carga", "Carga", "Inicia la carga.", legacy_2013="esperable"),
    command("stop_charging", "Detener carga", "Carga", "Detiene la carga.", legacy_2013="esperable"),
    command("set_charge_limit", "Límite de carga", "Carga", "Ajusta el porcentaje límite de carga.", allowed=("percent",), required=("percent",), legacy_2013="esperable"),
    command("set_charging_amps", "Amperaje de carga", "Carga", "Ajusta la intensidad de carga.", allowed=("amps",), required=("amps",), legacy_2013="esperable"),
    command("open_charge_port", "Abrir puerto de carga", "Carga", "Abre el puerto o libera el cable si ya está abierto.", legacy_2013="esperable"),
    command("close_charge_port", "Cerrar puerto de carga", "Carga", "Cierra el puerto si está motorizado.", legacy_2013="verificar"),
    command("flash", "Destellar luces", "Señales y software", "Destella las luces para localizar el coche.", legacy_2013="esperable"),
    command("honk", "Tocar claxon", "Señales y software", "Hace sonar el claxon.", legacy_2013="esperable"),
    command("trigger_homelink", "Activar HomeLink", "Accesos", "Activa el dispositivo HomeLink principal cuando está disponible.", legacy_2013="verificar"),
    command("remote_start", "Conducción sin llave", "Seguridad", "Permite iniciar la marcha durante dos minutos.", legacy_2013="esperable"),
    command("vent_sunroof", "Ventilar techo solar", "Accesos", "Ventila el techo solar equipado.", legacy_2013="verificar"),
    command("close_sunroof", "Cerrar techo solar", "Accesos", "Cierra el techo solar equipado.", legacy_2013="verificar"),
    command("enable_sentry", "Activar modo centinela", "Seguridad", "Activa el modo centinela.", legacy_2013="no_aplicable"),
    command("disable_sentry", "Desactivar modo centinela", "Seguridad", "Desactiva el modo centinela.", legacy_2013="no_aplicable"),
    command("enable_valet", "Activar aparcacoches", "Seguridad", "Activa el modo aparcacoches.", legacy_2013="esperable"),
    command("disable_valet", "Desactivar aparcacoches", "Seguridad", "Desactiva el modo aparcacoches.", legacy_2013="esperable"),
    command("enable_low_power_mode", "Activar bajo consumo", "Energía", "Activa el modo de bajo consumo.", legacy_2013="verificar"),
    command("disable_low_power_mode", "Desactivar bajo consumo", "Energía", "Desactiva el modo de bajo consumo.", legacy_2013="verificar"),
    command("enable_keep_accessory_power_mode", "Mantener accesorios encendidos", "Energía", "Mantiene alimentación para accesorios.", legacy_2013="verificar"),
    command("disable_keep_accessory_power_mode", "Apagar alimentación de accesorios", "Energía", "Desactiva la alimentación mantenida para accesorios.", legacy_2013="verificar"),
    command("schedule_software_update", "Programar actualización", "Señales y software", "Programa una actualización disponible.", allowed=("in_seconds",), required=("in_seconds",), legacy_2013="esperable"),
    command("cancel_software_update", "Cancelar actualización", "Señales y software", "Cancela una actualización programada.", legacy_2013="esperable"),
    command("set_scheduled_charging", "Programar carga clásica", "Programación", "Configura la programación de carga anterior a 2024.26.", allowed=("enable", "time"), required=("enable", "time"), legacy_2013="esperable"),
    command("set_scheduled_departure", "Programar salida clásica", "Programación", "Configura salida, preacondicionamiento y horario valle.", allowed=("enable", "departure_time", "preconditioning_enabled", "preconditioning_weekdays_only", "off_peak_charging_enabled", "off_peak_charging_weekdays_only", "end_off_peak_time"), required=("enable", "departure_time"), legacy_2013="esperable"),
    command("add_charge_schedule", "Añadir horario de carga", "Programación moderna", "Añade o actualiza un horario de carga en firmware 2024.26 o posterior.", allowed=("days_of_week", "enabled", "start_enabled", "end_enabled", "one_time", "id", "start_time", "end_time", "lat", "lon"), required=("days_of_week", "enabled", "start_enabled", "end_enabled", "one_time", "id", "lat", "lon"), legacy_2013="verificar"),
    command("remove_charge_schedule", "Eliminar horario de carga", "Programación moderna", "Elimina un horario de carga por identificador.", allowed=("id",), required=("id",), legacy_2013="verificar"),
    command("add_precondition_schedule", "Añadir preacondicionamiento", "Programación moderna", "Añade o actualiza un horario de preacondicionamiento.", allowed=("days_of_week", "enabled", "one_time", "id", "precondition_time", "lat", "lon"), required=("days_of_week", "enabled", "one_time", "id", "precondition_time", "lat", "lon"), legacy_2013="verificar"),
    command("remove_precondition_schedule", "Eliminar preacondicionamiento", "Programación moderna", "Elimina un horario de preacondicionamiento.", allowed=("id",), required=("id",), legacy_2013="verificar"),
    command("share", "Enviar destino o vídeo", "Señales y software", "Comparte una dirección, coordenadas o vídeo con el coche.", allowed=("value", "locale"), required=("value",), legacy_2013="esperable"),
    command("remote_boombox", "Boombox remoto", "Otros modelos", "Reproduce un sonido; requiere firmware y altavoz exterior compatibles.", allowed=("sound",), legacy_2013="no_aplicable"),
    command("set_speed_limit", "Ajustar límite de velocidad", "Seguridad", "Configura el límite de velocidad en mph.", allowed=("mph",), required=("mph",), legacy_2013="verificar"),
    command("enable_speed_limit", "Activar límite de velocidad", "Seguridad", "Activa el límite con su PIN.", allowed=("pin",), required=("pin",), legacy_2013="verificar"),
    command("disable_speed_limit", "Desactivar límite de velocidad", "Seguridad", "Desactiva el límite con su PIN.", allowed=("pin",), required=("pin",), legacy_2013="verificar"),
    command("clear_speed_limit_pin", "Borrar PIN de velocidad", "Seguridad", "Elimina el PIN del límite de velocidad.", allowed=("pin",), required=("pin",), legacy_2013="verificar"),
    command("enable_guest", "Activar modo invitado", "Seguridad", "Activa el modo invitado.", legacy_2013="verificar"),
    command("disable_guest", "Desactivar modo invitado", "Seguridad", "Desactiva el modo invitado.", legacy_2013="verificar"),
)

COMMANDS = {item.action: item for item in COMMAND_CAPABILITIES}


READ_CAPABILITIES = (
    {"id": "overview", "label": "Resumen y diagnóstico", "description": "Estado, batería, alertas, reglas y aptitud remota."},
    {"id": "state", "label": "Estado completo", "description": "Todos los campos que Tessie expone en /state."},
    {"id": "battery_health", "label": "Salud de batería", "description": "Capacidad y autonomía máxima calculadas por Tessie."},
    {"id": "alerts", "label": "Alertas de firmware", "description": "Códigos y recurrencia; no equivalen por sí solos a una avería."},
    {"id": "drives", "label": "Viajes", "description": "Trayectos, consumo y eficiencia."},
    {"id": "charges", "label": "Cargas", "description": "Sesiones, energía e interrupciones."},
    {"id": "idles", "label": "Inactividad", "description": "Reposos, consumo, climatización y Sentry publicados por Tessie."},
    {"id": "consumption", "label": "Consumo", "description": "Consumo desde la última carga."},
    {"id": "history", "label": "Histórico remoto", "description": "Serie temporal de Tessie."},
    {"id": "local_history", "label": "Histórico local", "description": "Capturas conservadas por Guardián en SQLite."},
)


def inventory() -> dict[str, Any]:
    return {
        "source": "Tessie OpenAPI oficial",
        "read_only": list(READ_CAPABILITIES),
        "controls": [item.public() for item in COMMAND_CAPABILITIES],
        "counts": {"read_only": len(READ_CAPABILITIES), "controls": len(COMMAND_CAPABILITIES)},
        "legacy_note": "La compatibilidad de un Model S 2013 depende de hardware, firmware, región y retrofits. 'Verificar' no significa disponible.",
        "fleet_telemetry": "detectar_por_vehiculo",
    }


def _present(data: dict[str, Any], *keys: str) -> bool:
    return any(key in data and data[key] is not None for key in keys)


def _feature(feature_id: str, label: str, status: str, reason: str, evidence: list[str] | None = None) -> dict[str, Any]:
    return {
        "id": feature_id,
        "label": label,
        "status": status,
        "reason": reason,
        "evidence": evidence or [],
        "visible": status in {"confirmed", "pending"},
    }


def _vin_year(vin: str) -> int | None:
    if len(vin) < 10:
        return None
    alphabet = "ABCDEFGHJKLMNPRSTVWXY123456789"
    try:
        year = 2010 + alphabet.index(vin[9].upper())
    except ValueError:
        return None
    current = datetime.now(timezone.utc).year
    return year - 30 if year > current + 1 else year


def vehicle_capability_profile(state: dict[str, Any], telemetry: dict[str, Any] | None = None) -> dict[str, Any]:
    """Build a conservative, per-VIN view from fields Tessie actually returned."""
    vehicle_state = state.get("vehicle_state") or {}
    vehicle_config = state.get("vehicle_config") or {}
    climate_state = state.get("climate_state") or {}
    charge_state = state.get("charge_state") or {}
    vin = str(state.get("vin") or "")
    car_type = str(vehicle_config.get("car_type") or "unknown").lower()

    features: dict[str, dict[str, Any]] = {}

    def add(item: dict[str, Any]) -> None:
        features[item["id"]] = item

    add(_feature("battery", "Batería y carga", "confirmed" if _present(charge_state, "battery_level") else "indeterminate", "Tessie entrega el estado de carga." if _present(charge_state, "battery_level") else "No se ha recibido el estado de carga.", ["charge_state.battery_level"] if _present(charge_state, "battery_level") else []))
    add(_feature("climate", "Climatización", "confirmed" if _present(climate_state, "inside_temp", "is_climate_on") else "indeterminate", "El vehículo publica el estado del climatizador." if climate_state else "No hay datos de climatización.", ["climate_state"] if climate_state else []))
    add(_feature("security", "Cierres y seguridad", "confirmed" if "locked" in vehicle_state else "indeterminate", "El vehículo publica el estado de los cierres." if "locked" in vehicle_state else "No hay confirmación del estado de los cierres.", ["vehicle_state.locked"] if "locked" in vehicle_state else []))

    tpms_keys = ("tpms_pressure_fl", "tpms_pressure_fr", "tpms_pressure_rl", "tpms_pressure_rr")
    tpms_values = [vehicle_state.get(key) for key in tpms_keys]
    add(_feature("tpms", "Presión de neumáticos", "confirmed" if any(value is not None for value in tpms_values) else "indeterminate", "Hay presiones individuales disponibles." if any(value is not None for value in tpms_values) else "Tessie no ha entregado presiones individuales para esta unidad.", [key for key in tpms_keys if vehicle_state.get(key) is not None]))

    air = vehicle_config.get("has_air_suspension")
    add(_feature("air_suspension", "Suspensión neumática", "confirmed" if air is True else "unsupported" if air is False else "indeterminate", "Equipamiento declarado por el vehículo." if air is not None else "El equipamiento no lo confirma.", ["vehicle_config.has_air_suspension"] if air is not None else []))

    sentry = vehicle_state.get("sentry_mode_available")
    add(_feature("sentry", "Modo Centinela", "confirmed" if sentry is True else "unsupported" if sentry is False else "indeterminate", "Compatibilidad indicada explícitamente por el vehículo." if sentry is not None else "No existe un indicador de compatibilidad.", ["vehicle_state.sentry_mode_available"] if sentry is not None else []))

    sunroof = vehicle_config.get("sun_roof_installed")
    add(_feature("sunroof", "Techo solar", "confirmed" if isinstance(sunroof, (int, float)) and sunroof > 0 else "unsupported" if sunroof == 0 else "indeterminate", "Configuración de fábrica o retrofit publicada por el vehículo." if sunroof is not None else "El vehículo no publica este equipamiento.", ["vehicle_config.sun_roof_installed"] if sunroof is not None else []))

    heating_keys = tuple(key for key in climate_state if key.startswith("seat_heater_"))
    add(_feature("seat_heating", "Calefacción de asientos", "confirmed" if heating_keys else "indeterminate", "Hay controles de calefacción de asiento en el estado." if heating_keys else "No se han publicado controles de asiento.", [f"climate_state.{key}" for key in heating_keys]))

    cooling = vehicle_config.get("has_seat_cooling")
    add(_feature("seat_cooling", "Refrigeración de asientos", "confirmed" if cooling is True else "unsupported" if cooling is False else "indeterminate", "Equipamiento declarado por el vehículo." if cooling is not None else "El equipamiento no lo confirma.", ["vehicle_config.has_seat_cooling"] if cooling is not None else []))

    homelink_count = vehicle_state.get("homelink_device_count")
    add(_feature("homelink", "HomeLink", "confirmed" if isinstance(homelink_count, (int, float)) and homelink_count > 0 else "unsupported" if homelink_count == 0 else "indeterminate", "Número de dispositivos publicado por el vehículo." if homelink_count is not None else "No hay confirmación de HomeLink.", ["vehicle_state.homelink_device_count"] if homelink_count is not None else []))

    mapping = (
        ("dashcam", "Dashcam", vehicle_state.get("dashcam_clip_save_available"), "vehicle_state.dashcam_clip_save_available"),
        ("navigation", "Envío a navegación", vehicle_config.get("can_accept_navigation_requests"), "vehicle_config.can_accept_navigation_requests"),
        ("smart_summon", "Smart Summon", vehicle_state.get("smart_summon_available"), "vehicle_state.smart_summon_available"),
        ("rear_trunk", "Portón trasero motorizado", vehicle_config.get("can_actuate_trunks"), "vehicle_config.can_actuate_trunks"),
        ("motorized_charge_port", "Puerto de carga motorizado", vehicle_config.get("motorized_charge_port"), "vehicle_config.motorized_charge_port"),
    )
    for feature_id, label, value, source in mapping:
        add(_feature(feature_id, label, "confirmed" if value is True else "unsupported" if value is False else "indeterminate", "Compatibilidad indicada explícitamente por el vehículo." if value is not None else "No hay un indicador explícito.", [source] if value is not None else []))

    # No public Tessie field is treated as proof of LV battery health.
    add(_feature("aux_battery", "Batería auxiliar", "indeterminate", "No se recibió una señal remota verificable de tensión o salud.", []))

    if telemetry is None:
        add(_feature("fleet_telemetry", "Fleet Telemetry", "indeterminate", "La configuración de telemetría no se ha podido verificar.", []))
    elif telemetry.get("synced") is True:
        fields = list((telemetry.get("config") or {}).get("fields", {}))
        add(_feature("fleet_telemetry", "Fleet Telemetry", "confirmed", f"Configuración sincronizada con {len(fields)} señales.", ["fleet_telemetry_config.synced", *[f"telemetry.{field}" for field in fields[:8]]]))
    else:
        add(_feature("fleet_telemetry", "Fleet Telemetry", "pending", "Tessie responde al inventario, pero la configuración no está sincronizada.", ["fleet_telemetry_config.synced"]))

    windows = _present(vehicle_state, "fd_window", "fp_window", "rd_window", "rp_window")
    steering = "steering_wheel_heater" in climate_state
    overheat = _present(climate_state, "allow_cabin_overheat_protection", "cabin_overheat_protection")
    bioweapon = "bioweapon_mode" in climate_state
    climate_keeper = "climate_keeper_mode" in climate_state
    speed_limit = "speed_limit_mode" in vehicle_state
    pws = vehicle_config.get("pws") is True

    requirement_map = {
        "enable_sentry": "sentry", "disable_sentry": "sentry",
        "vent_sunroof": "sunroof", "close_sunroof": "sunroof",
        "set_seat_heat": "seat_heating", "set_seat_cool": "seat_cooling",
        "trigger_homelink": "homelink", "share": "navigation",
        "activate_rear_trunk": "rear_trunk", "close_charge_port": "motorized_charge_port",
    }
    control_rows: list[dict[str, Any]] = []
    for spec in COMMAND_CAPABILITIES:
        status = "expected"
        reason = "Comando documentado por Tessie; se confirmará al solicitarlo."
        feature_id = requirement_map.get(spec.action)
        if feature_id:
            feature_status = features[feature_id]["status"]
            status = "confirmed" if feature_status == "confirmed" else "unsupported" if feature_status == "unsupported" else "indeterminate"
            reason = features[feature_id]["reason"]
        elif spec.action in {"open_tonneau", "close_tonneau"}:
            status = "confirmed" if car_type == "cybertruck" else "unsupported"
            reason = "La cubierta de caja solo corresponde a vehículos equipados con ella."
        elif spec.action in {"vent_windows", "close_windows"}:
            status = "confirmed" if windows else "indeterminate"
            reason = "Se publican estados individuales de ventanillas." if windows else "No hay evidencia de control remoto de ventanillas."
        elif spec.action in {"start_steering_wheel_heater", "stop_steering_wheel_heater"}:
            status = "confirmed" if steering else "indeterminate"
            reason = "El estado incluye calefacción de volante." if steering else "No se ha confirmado volante calefactado."
        elif spec.action in {"set_cabin_overheat_protection", "set_cop_temp"}:
            status = "confirmed" if overheat else "indeterminate"
            reason = "El estado publica protección de sobretemperatura." if overheat else "No se ha confirmado esta función."
        elif spec.action == "set_bioweapon_mode":
            status = "confirmed" if bioweapon else "unsupported" if car_type == "models" else "indeterminate"
            reason = "La función aparece en el estado del climatizador." if bioweapon else "No se ha detectado esta función."
        elif spec.action == "set_climate_keeper_mode":
            status = "confirmed" if climate_keeper else "indeterminate"
            reason = "El estado publica modos de conservación del clima." if climate_keeper else "No se ha confirmado esta función."
        elif spec.action in {"set_speed_limit", "enable_speed_limit", "disable_speed_limit", "clear_speed_limit_pin"}:
            status = "confirmed" if speed_limit else "indeterminate"
            reason = "El vehículo publica el modo de límite de velocidad." if speed_limit else "No se ha confirmado esta función."
        elif spec.action == "remote_boombox":
            status = "confirmed" if pws else "unsupported"
            reason = "Se requiere un altavoz exterior compatible."
        elif spec.action in {"start_climate", "stop_climate", "set_temperatures", "start_max_defrost", "stop_max_defrost"}:
            status = "confirmed" if features["climate"]["status"] == "confirmed" else "indeterminate"
            reason = features["climate"]["reason"]
        elif spec.action in {"start_charging", "stop_charging", "set_charge_limit", "set_charging_amps", "open_charge_port", "set_scheduled_charging", "set_scheduled_departure"}:
            status = "confirmed" if features["battery"]["status"] == "confirmed" else "indeterminate"
            reason = features["battery"]["reason"]
        elif spec.action in {"lock", "unlock", "enable_valet", "disable_valet", "remote_start"}:
            status = "confirmed" if features["security"]["status"] == "confirmed" else "indeterminate"
            reason = features["security"]["reason"]

        row = spec.public()
        row.update({"compatibility": status, "compatibility_reason": reason, "visible": status in {"confirmed", "expected"}})
        control_rows.append(row)

    counts = {name: sum(1 for item in features.values() if item["status"] == name) for name in ("confirmed", "pending", "unsupported", "indeterminate")}
    return {
        "vin": vin,
        "model_year": _vin_year(vin),
        "car_type": car_type,
        "trim": vehicle_config.get("trim_badging"),
        "firmware": vehicle_state.get("car_version"),
        "option_codes_present": bool(state.get("option_codes")),
        "features": list(features.values()),
        "controls": control_rows,
        "visible_controls": [item for item in control_rows if item["visible"]],
        "unconfirmed_controls": [item for item in control_rows if item["compatibility"] == "indeterminate"],
        "counts": counts,
        "rule": "Lo incompatible se oculta; lo no confirmado solo puede ofrecerse como prueba manual bajo responsabilidad del usuario.",
    }
