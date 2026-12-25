"""Tessie vehicle commands used by both the classic and Realtime interfaces."""

import requests
import os

from app.prex_config import tessie_api_key, vin
from .debug import logger


TESSIE_API_URL = "https://api.tessie.com"
TESSIE_TIMEOUT = (5, 50)


class TessieError(RuntimeError):
    """A Tessie request was rejected or did not complete successfully."""


def _credentials():
    if not tessie_api_key:
        raise TessieError("Falta configurar TESSIE_API_KEY")
    if not vin:
        raise TessieError("Falta configurar VIN")
    return {
        "accept": "application/json",
        "authorization": f"Bearer {tessie_api_key}",
    }


def _request(method, path, *, params=None, command=False):
    """Make one bounded Tessie request and validate its real outcome."""
    try:
        response = requests.request(
            method,
            f"{TESSIE_API_URL}/{vin}{path}",
            headers=_credentials(),
            params=params,
            timeout=TESSIE_TIMEOUT,
        )
        response.raise_for_status()
        data = response.json()
    except requests.Timeout as exc:
        raise TessieError("Tessie no respondio a tiempo") from exc
    except requests.RequestException as exc:
        status = getattr(exc.response, "status_code", None)
        detail = f" (HTTP {status})" if status else ""
        raise TessieError(f"No se pudo comunicar con Tessie{detail}") from exc
    except ValueError as exc:
        raise TessieError("Tessie devolvio una respuesta no valida") from exc

    if not isinstance(data, dict):
        raise TessieError("Tessie devolvio una respuesta inesperada")
    if command and data.get("result") is not True:
        message = data.get("error") or data.get("message") or "Tessie rechazo el comando"
        raise TessieError(str(message))
    return data


# Sending a destination to the car's navigation moves nothing: it works even with controls off.
_ALWAYS_ALLOWED = {"share"}


def _allowed_commands():
    """Commands the driver has enabled one by one (PREX_CONTROLES_PERMITIDOS=clima,claxon,luces) while the
    rest stay off (climate, horn and lights yes; trunks, doors and charge port not yet)."""
    groups = {"clima": {"start_climate", "stop_climate", "set_temperatures",
                        "set_climate_keeper_mode"},   # Acampada/perro/mantener (los dos funcionan en su S)
              "claxon": {"honk"},
              "luces": {"flash"}, "carga": {"start_charging", "stop_charging", "set_charge_limit"},
              "puerto_carga": {"open_charge_port"},
              "cierre": {"lock"},   # El conductor wants «cierra el coche»; unlocking stays off
              "ventanillas": {"vent_windows"},   # Entreabrir todas (Tessie)
              # Closing through Tessie does nothing on the driver's 2013 Model S; other Teslas may accept it,
              # so it is its own group for whoever enables it (PREX will be open source).
              "ventanillas_cerrar": {"close_windows"},
              # Tessie paths from developer.tessie.com (not every one tried on a 2013 S85).
              "maletero": {"activate_rear_trunk", "open_front_trunk"},
              "desempanar": {"start_max_defrost", "stop_max_defrost"},
              "asientos": {"set_seat_heat"}}
    allowed = set(_ALWAYS_ALLOWED)
    for g in os.getenv("PREX_CONTROLES_PERMITIDOS", "").lower().replace(" ", "").split(","):
        allowed |= groups.get(g, set())
    return allowed


def _command(name, *, params=None):
    if (name not in _allowed_commands()
            and os.getenv("CONTROL_ENABLED", "false").lower() != "true"):
        raise TessieError("Ese control está desactivado en la configuración de PREX")
    command_params = {
        "wait_for_completion": "true",
        "max_attempts": 3,
    }
    if params:
        command_params.update(params)
    return _request("POST", f"/command/{name}", params=command_params, command=True)


def start_charging():
    return _command("start_charging")


def stop_charging():
    return _command("stop_charging")


def unlock_car():
    return _command("unlock")


def lock_car():
    return _command("lock")


def open_charge_port():
    return _command("open_charge_port")


def activate_rear_trunk():
    return _command("activate_rear_trunk")


def open_front_trunk():
    """Opens the frunk (Tessie open_front_trunk; returns success if it is already open)."""
    return _command("open_front_trunk")


def start_max_defrost():
    """Max defrost: heat and fan to the windscreen (Tessie start_max_defrost)."""
    return _command("start_max_defrost")


def stop_max_defrost():
    return _command("stop_max_defrost")


SEATS = {"conductor": "front_left", "copiloto": "front_right", "trasero_izquierdo": "rear_left",
         "trasero_centro": "rear_center", "trasero_derecho": "rear_right"}


def set_seat_heat(seat, level):
    """Seat heater 0-3 (0 = off). seat: conductor, copiloto, trasero_izquierdo, trasero_centro or trasero_derecho."""
    if seat not in SEATS:
        raise ValueError("Asiento desconocido: " + ", ".join(SEATS))
    value = int(round(float(level)))
    if not 0 <= value <= 3:
        raise ValueError("El nivel de los asientos va de 0 (apagado) a 3")
    return _command("set_seat_heat", params={"seat": SEATS[seat], "level": value})


# Tool name -> Tessie command, for deciding which physical tools are offered (was copied twice in prex_realtime).
TOOL_COMMANDS = {"honk_horn": "honk", "flash_lights": "flash", "start_climate": "start_climate",
                 "stop_climate": "stop_climate", "set_temperatures": "set_temperatures",
                 "start_charging": "start_charging", "stop_charging": "stop_charging",
                 "open_charge_port": "open_charge_port", "set_charge_limit": "set_charge_limit",
                 "lock_car": "lock", "vent_windows": "vent_windows", "close_windows": "close_windows",   # Only locking; unlock_car stays off
                 "activate_rear_trunk": "activate_rear_trunk", "open_front_trunk": "open_front_trunk",
                 "start_defrost": "start_max_defrost", "stop_defrost": "stop_max_defrost", "set_seat_heat": "set_seat_heat",
                 "set_climate_mode": "set_climate_keeper_mode"}


# (perro y acampada funcionan en su 2013 S85): modo de conservación del clima.
CLIMATE_MODES = {"apagado": 0, "mantener": 1, "perro": 2, "acampada": 3}


def set_climate_keeper(mode):
    """Tessie set_climate_keeper_mode: 0 apagado, 1 mantener clima, 2 perro, 3 acampada."""
    if mode not in CLIMATE_MODES:
        raise ValueError("Modo de clima desconocido: " + ", ".join(CLIMATE_MODES))
    return _command("set_climate_keeper_mode", params={"mode": CLIMATE_MODES[mode]})


def vent_windows():
    """All windows down a finger (Tessie vent_windows; the API cannot open them fully or one by one)."""
    return _command("vent_windows")


def close_windows():
    """All windows up (Tessie close_windows): the car's own anti-pinch still applies."""
    return _command("close_windows")


def flash_lights():
    return _command("flash")


def honk_horn():
    return _command("honk")


def set_charge_limit(percent):
    """Charge limit, 50-100 %."""
    value = int(round(float(percent)))
    if not 50 <= value <= 100:
        raise ValueError("El límite de carga tiene que estar entre 50 y 100 %")
    return _command("set_charge_limit", params={"percent": value})


def get_charging_status():
    """Read only: charge limit, whether it is charging, level, power and time to the limit (it could not tell the
    current limit)."""
    st = _request("GET", "/state", params={"use_cache": "true"})
    cs = st.get("charge_state") or {}
    states = {"Charging": "cargando", "Complete": "carga completada", "Disconnected": "sin cable conectado",
              "Stopped": "cable conectado pero sin cargar", "Starting": "empezando a cargar", "NoPower": "conectado sin corriente"}
    state = states.get(cs.get("charging_state"), "estado de carga desconocido")
    limit, level = cs.get("charge_limit_soc"), cs.get("battery_level")
    parts = [f"límite de carga al {limit} por ciento" if limit is not None else "límite de carga desconocido",
             f"batería al {level} por ciento" if level is not None else "nivel de batería desconocido", state]
    if cs.get("charging_state") == "Charging":
        if cs.get("charger_power"):
            parts.append(f"a {cs['charger_power']} kilovatios")
        if cs.get("minutes_to_full_charge"):
            parts.append(f"faltan unos {cs['minutes_to_full_charge']} minutos para llegar al límite")
    asleep = st.get("state") != "online"
    return {"limite_carga": limit, "bateria": level, "estado_carga": cs.get("charging_state"),
            "potencia_kw": cs.get("charger_power"), "minutos_hasta_limite": cs.get("minutes_to_full_charge"),
            "frase": ", ".join(parts) + (" (último dato conocido: el coche está dormido)." if asleep else ".")}


def get_vehicle_status():
    """Read only: temperatures, climate, locks, doors, trunks, windows, sentry (nothing changes)."""
    st = _request("GET", "/state", params={"use_cache": "true"})
    cl, vs = st.get("climate_state") or {}, st.get("vehicle_state") or {}
    open_parts = [n for k, n in (("df", "puerta del conductor"), ("pf", "puerta del copiloto"), ("dr", "puerta trasera izquierda"),
                                 ("pr", "puerta trasera derecha"), ("ft", "maletero delantero"), ("rt", "maletero trasero"))
                  if vs.get(k)]
    windows = [n for k, n in (("fd_window", "conductor"), ("fp_window", "copiloto"), ("rd_window", "trasera izquierda"),
                              ("rp_window", "trasera derecha")) if vs.get(k)]
    # Tesla gives 1 for a window that did not close fully, 2 open.
    ajar = [n for k, n in (("fd_window", "conductor"), ("fp_window", "copiloto"), ("rd_window", "trasera izquierda"),
                           ("rp_window", "trasera derecha")) if vs.get(k) == 1]
    temp = lambda v: f"{float(v):.1f}".replace(".", ",").replace(",0", "") + " grados" if v is not None else "desconocida"
    parts = [f"Dentro {temp(cl.get('inside_temp'))}, fuera {temp(cl.get('outside_temp'))}",
             "clima encendido" + (f" a {temp(cl.get('driver_temp_setting'))}" if cl.get("driver_temp_setting") else "")
             if cl.get("is_climate_on") else "clima apagado",
             "cerrado con llave" if vs.get("locked") else "SIN cerrar con llave",
             ("abierto: " + ", ".join(open_parts)) if open_parts else "puertas y maleteros cerrados",
             ("ventanillas abiertas: " + ", ".join(f"{w} (sin cerrar del todo)" if w in ajar else w for w in windows))
             if windows else "ventanillas cerradas",
             "centinela activado" if vs.get("sentry_mode") else "centinela apagado"]
    # Tyre pressures come from Tessie; without them here the model would invent figures.
    tyres = [vs.get(f"tpms_pressure_{k}") for k in ("fl", "fr", "rl", "rr")]
    if all(t is not None for t in tyres):
        bar = lambda v: f"{float(v):.1f}".replace(".", ",")
        parts.append("ruedas: delantera izquierda {} bar, delantera derecha {}, trasera izquierda {}, trasera derecha {}".format(*map(bar, tyres)))
    asleep = st.get("state") != "online"
    return {"estado": st.get("state"), "temperatura_interior": cl.get("inside_temp"),
            "temperatura_exterior": cl.get("outside_temp"), "clima_encendido": cl.get("is_climate_on"),
            "cerrado": vs.get("locked"), "abierto": open_parts, "ventanillas": windows, "centinela": vs.get("sentry_mode"),
            "presion_ruedas_bar": dict(zip(("del_izq", "del_der", "tras_izq", "tras_der"), tyres)),
            "frase": "; ".join(parts) + (" (último dato conocido: el coche está dormido)." if asleep else ".")}


def get_weather():
    return _request("GET", "/weather")


def set_temperatures(driver_temp, passenger_temp=None):
    """Set cabin temperature; passenger_temp remains for legacy callers."""
    temperature = float(driver_temp)
    if not 15 <= temperature <= 28:
        raise ValueError("La temperatura debe estar entre 15 y 28 grados")
    if passenger_temp is not None and float(passenger_temp) != temperature:
        logger.info("Tessie aplica una unica temperatura de cabina; se usara %.1f", temperature)
    return _command("set_temperatures", params={"temperature": temperature})


def start_climate():
    return _command("start_climate")


def stop_climate():
    return _command("stop_climate")


def get_car_location():
    data = _request("GET", "/location")
    logger.info("Ubicacion del vehiculo recuperada")
    return data


def _battery():
    return _request("GET", "/battery")


def get_battery_percentage():
    data = _battery()
    if "battery_level" not in data:
        raise TessieError("Tessie no devolvio el nivel de bateria")
    return {
        "battery_level": data["battery_level"],
        "timestamp": data.get("timestamp"),
    }


def get_battery_range():
    data = _battery()
    try:
        range_miles = float(data["battery_range"])
    except (KeyError, TypeError, ValueError) as exc:
        raise TessieError("Tessie no devolvio la autonomia") from exc
    return {
        "battery_range": round(range_miles * 1.609344, 1),
        "unit": "km",
        "battery_range_miles": range_miles,
        "timestamp": data.get("timestamp"),
    }


def share_to_car(content):
    value = str(content).strip()
    if not value:
        raise ValueError("No hay contenido para compartir")
    if len(value) > 2000:
        raise ValueError("El contenido para compartir es demasiado largo")
    result = _command("share", params={"value": value, "locale": "es-ES"})
    logger.info("Contenido enviado correctamente al vehiculo")
    return result
