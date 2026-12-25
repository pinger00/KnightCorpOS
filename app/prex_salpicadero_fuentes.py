"""Car data sources for the KITT dashboard panels: each turns what it reads into the same named fields.

Three sources, any subset: whoever has only Tessie, only the panda (chassis CAN) or only Scan My Tesla's setup
(OBDLink on the powertrain CAN) gets every field that source can give; prex_salpicadero_fusion.py picks, field by
field, the source that updates fastest among those with a fresh value.

- Chasis: raw frames of the chassis bus (bus 0 of the panda on a pre-AP Model S). Signal positions generated from
  NAP's tesla_preap DBC (prexpilot-build/can-lectura, same set as serie_salpicadero.py) and checked against cantools
  on recorded trips (tests/test_salpicadero_fuentes.py). Plain Python, no cantools: it also has to run on a phone.
- Traccion: raw frames of the powertrain bus, as Scan My Tesla reads it through an OBDLink. Byte layouts from OVMS
  (vehicle_teslamodels.cpp, MIT), NOT yet checked against this car.
- Tessie: its cached /state and /battery (what PREX already reads; never wakes the car).
Field names are the panels' own (kpUpdate). Units: km, km/h, degC, kW, Nm, V. Nothing here sends anything to the car.
"""
import datetime
import math

MI_KM = 1.609344


def extraer(data, start, length, little, signed):
    """One signal from a CAN payload, as cantools reads a DBC signal (start bit in DBC numbering)."""
    n = len(data) * 8
    if little:
        raw = (int.from_bytes(data, "little") >> start) & ((1 << length) - 1)
    else:   # Motorola: start is the MSB in the DBC's sawtooth numbering
        msb = (start // 8) * 8 + (7 - start % 8)
        shift = n - (msb + length)
        if shift < 0:
            raise ValueError("signal outside the payload")
        raw = (int.from_bytes(data, "big") >> shift) & ((1 << length) - 1)
    if signed and raw & (1 << (length - 1)):
        raw -= 1 << length
    return raw


# Generated from the tesla_preap DBC: {frame id: (message, [(signal, start, length, little endian, signed, scale, offset)])}
TABLA_CHASIS = {14: ('STW_ANGLHP_STAT', [('StW_AnglHP', 5, 14, False, False, 0.1, -819.2)]),
 69: ('STW_ACTN_RQ', [('HiBmLvr_Stat', 18, 2, True, False, 1.0, 0.0)]),
 264: ('DI_torque1', [('DI_torqueMotor', 16, 13, True, True, 0.25, 0.0), ('DI_motorRPM', 32, 16, True, True, 1.0, 0.0)]),
 280: ('DI_torque2', [('DI_gear', 12, 3, True, False, 1.0, 0.0)]),
 341: ('ESP_B', [('ESP_vehicleSpeed', 47, 16, False, False, 0.00999999978, 0.0)]),
 522: ('BrakeMessage', [('driverBrakeStatus', 2, 2, True, False, 1.0, 0.0)]),
 792: ('GTW_carState',
       [('YEAR', 0, 7, True, False, 1.0, 2000.0),
        ('MONTH', 8, 4, True, False, 1.0, 0.0),
        ('DOOR_STATE_FL', 12, 2, True, False, 1.0, 0.0),
        ('DOOR_STATE_FR', 14, 2, True, False, 1.0, 0.0),
        ('SECOND', 16, 6, True, False, 1.0, 0.0),
        ('DOOR_STATE_RL', 22, 2, True, False, 1.0, 0.0),
        ('Hour', 24, 5, True, False, 1.0, 0.0),
        ('DOOR_STATE_RR', 29, 2, True, False, 1.0, 0.0),
        ('DAY', 32, 5, True, False, 1.0, 0.0),
        ('MINUTE', 40, 6, True, False, 1.0, 0.0),
        ('BOOT_STATE', 46, 2, True, False, 1.0, 0.0),
        ('BC_headLightLStatus', 55, 2, False, False, 1.0, 0.0),
        ('DOOR_STATE_FrontTrunk', 50, 2, True, False, 1.0, 0.0),
        ('BC_indicatorRStatus', 61, 2, False, False, 1.0, 0.0),
        ('BC_indicatorLStatus', 59, 2, False, False, 1.0, 0.0)]),
 824: ('UI_status',
       [('UI_cellConnected', 11, 1, True, False, 1.0, 0.0),
        ('UI_tegraCoreTemperature', 24, 8, True, False, 1.0, -64.0),
        ('UI_cellSignalBars', 50, 3, True, False, 1.0, 0.0)]),
 840: ('GTW_status', [('GTW_notEnough12VForDrive', 3, 1, False, False, 1.0, 0.0)]),
 872: ('DI_state',
       [('DI_regenLight', 8, 1, True, False, 1.0, 0.0),
        ('DI_cruiseState', 12, 4, True, False, 1.0, 0.0),
        ('DI_analogSpeed', 16, 12, True, False, 0.1, 0.0),
        ('DI_digitalSpeed', 48, 8, True, False, 1.0, 0.0)]),
 880: ('EPAS_sysStatus', [('EPAS_eacStatus', 55, 3, False, False, 1.0, 0.0)])}


GEARS = {1: "P", 2: "R", 3: "N", 4: "D"}
_CHASIS = {ident: [(s, st, ln, le, sg, k, o) for s, st, ln, le, sg, k, o in sigs] for ident, (_, sigs) in TABLA_CHASIS.items()}


def decodificar(ident, data, tabla=None):
    """{signal: physical value} of one chassis frame, or {} if it is not one the panels use."""
    out = {}
    for s, st, ln, le, sg, k, o in (tabla or _CHASIS).get(ident, ()):
        try:
            out[s] = extraer(data, st, ln, le, sg) * k + o
        except ValueError:
            pass
    return out


class Chasis:
    """Chassis CAN (panda bus 0). feed() takes one frame and returns the fields it changed."""
    nombre = "can"
    ids = frozenset(_CHASIS) | {0x31F, 0x3D8, 0x2F8, 0x201}

    def __init__(self):
        self.s = {}            # last value of each signal
        self.km, self._t_km = 0.0, None
        self.km_auto = 0.0     # Km with the EPAS steering by itself (EAC_ACTIVE), for the AUTO counter

    def feed(self, t, ident, data):
        data = bytes(data)
        if ident == 0x3D8 and len(data) == 8:
            # MCU_locationStatus (tesla_preap.dbc): the car's own GPS, 1 Hz. lat 0|28 signed, lon 28|29 signed
            # (1e-6 deg), accuracy 57|7 x0.2 m. For the radar warnings.
            v = int.from_bytes(data, "little")
            lat, lon = v & ((1 << 28) - 1), (v >> 28) & ((1 << 29) - 1)
            lat, lon = (lat - (1 << 28) if lat >> 27 else lat) * 1e-6, (lon - (1 << 29) if lon >> 28 else lon) * 1e-6
            if abs(lat) < 1e-3 and abs(lon) < 1e-3:
                return {}
            return {"lat": round(lat, 6), "lon": round(lon, 6), "gpsAcc": round(((v >> 57) & 0x7F) * 0.2, 1)}
        if ident == 0x2F8 and len(data) >= 5:
            # UI_gpsVehicleSpeed: heading 8|16 x1/128 deg, GPS speed 24|16 x1/256 km/h.
            v = int.from_bytes(data, "little")
            return {"heading": round(((v >> 8) & 0xFFFF) / 128, 1), "gpsSpeed": round(((v >> 24) & 0xFFFF) / 256, 1)}
        if ident == 0x201 and data:
            # SDM1 (tesla_preap.dbc): SDM_bcklDrivStatus 5|2, SDM_bcklPassStatus 3|2, Motorola, both in byte 0. 1 =
            # buckled, 0 = not (checked with recordings, with and without a passenger). 2/3 = fault / not
            # available: left out. There is no seat-weight signal on this bus, so «passenger» means a buckled front
            # passenger.
            out = {}
            for k, sh in (("beltDriver", 4), ("beltPassenger", 2)):
                b = (data[0] >> sh) & 3
                if b in (0, 1):
                    out[k] = b == 1
            return out
        if ident == 0x31F:     # tyre pressures (OVMS layout): d[0], d[2], d[4], d[6] / 2.755 psi; 0 or 0xFE = no data
            p = [data[i] / 2.755 * 0.0689476 for i in (0, 2, 4, 6) if i < len(data) and 0 < data[i] < 0xFE]
            return {"tpmsMin": round(min(p), 2)} if p else {}
        sig = decodificar(ident, data)
        if not sig:
            return {}
        self.s.update(sig)
        s, f = self.s, {}
        if "ESP_vehicleSpeed" in sig:
            spd = s["ESP_vehicleSpeed"]
            if self._t_km is not None and 0 < t - self._t_km < 5:
                d = spd * (t - self._t_km) / 3600
                self.km += d
                if s.get("EPAS_eacStatus") == 2:
                    self.km_auto += d
            self._t_km = t
            f.update(speed=round(spd, 1), km=round(self.km, 3))
        if "DI_analogSpeed" in sig:   # What the car's speedometer shows (1.02 x true speed on the reference car)
            f["speedShown"] = round(s["DI_analogSpeed"], 1)
        if "DI_motorRPM" in sig or "DI_torqueMotor" in sig:
            rpm, nm = s.get("DI_motorRPM"), s.get("DI_torqueMotor")
            if rpm is not None:
                f["rpm"] = round(rpm)
            if nm is not None:
                f["torque"] = round(nm)
            if rpm is not None and nm is not None:   # shaft power, not the battery's
                f["power"] = round(nm * rpm * 2 * math.pi / 60 / 1000, 1)
        if "DI_gear" in sig:
            f["gear"] = GEARS.get(int(s["DI_gear"]), "-")
        if "DI_cruiseState" in sig or "DI_digitalSpeed" in sig or "DI_regenLight" in sig:
            # DI_digitalSpeed (48|8) SÍ es la velocidad fijada: 0 sin crucero, y se queda en 88/95 mientras el coche va
            # a 100-115; los bits 32|9 son la velocidad real (= DI_analogSpeed). cruiseState: 0 OFF, 1 STANDBY, 2
            # ENABLED, 3 STANDSTILL, 4 OVERRIDE (en el Model S probado no sale: acelerando por encima sigue en 2), 5-7
            # fallos/cancelando.
            st = s.get("DI_cruiseState")
            f.update(cruise=st in (2, 3, 4), cruiseState=None if st is None else int(st),
                     cruiseSet=round(s.get("DI_digitalSpeed", 0)) if st in (1, 2, 3, 4) and s.get("DI_digitalSpeed") else None,
                     regen=s.get("DI_regenLight") == 1)
        if "driverBrakeStatus" in sig:
            f["brake"] = s["driverBrakeStatus"] == 2
        if "BC_headLightLStatus" in sig:
            f.update(lo=s["BC_headLightLStatus"] == 1, left=s.get("BC_indicatorLStatus") == 1,
                     right=s.get("BC_indicatorRStatus") == 1,
                     door=any(s.get(k) == 1 for k in ("DOOR_STATE_FL", "DOOR_STATE_FR", "DOOR_STATE_RL", "DOOR_STATE_RR",
                                                          "BOOT_STATE", "DOOR_STATE_FrontTrunk")))
            if s.get("DOOR_STATE_FR") in (0, 1):   # the passenger's door alone
                f["doorFR"] = s["DOOR_STATE_FR"] == 1
            try:
                utc = datetime.datetime(int(s["YEAR"]), int(s["MONTH"]), int(s["DAY"]), int(s["Hour"]), int(s["MINUTE"]),
                                        int(s["SECOND"]), tzinfo=datetime.timezone.utc)
                f["clock"] = round(utc.timestamp())
            except (KeyError, ValueError):
                pass
        if "GTW_notEnough12VForDrive" in sig:
            f["low12v"] = s["GTW_notEnough12VForDrive"] == 1
        if "HiBmLvr_Stat" in sig:
            f["hi"] = s["HiBmLvr_Stat"] == 1   # the stalk, not the lamp
        if "UI_cellSignalBars" in sig:
            f["bars"] = int(s["UI_cellSignalBars"]) if s.get("UI_cellConnected") else 0
            f["mcu"] = s.get("UI_tegraCoreTemperature")
        if "StW_AnglHP" in sig:
            f["steer"] = round(s["StW_AnglHP"], 1)
        if "EPAS_eacStatus" in sig:
            f["steerAuto"] = s["EPAS_eacStatus"] == 2   # EAC_ACTIVE: the EPAS itself is steering
        return f


def _u16(d, i):
    return d[i] | d[i + 1] << 8


class Traccion:
    """Powertrain CAN as Scan My Tesla reads it (OBDLink on the diagnostic connector). OVMS layouts, unchecked here."""
    nombre = "smt"
    ids = frozenset({0x102, 0x106, 0x116, 0x222, 0x256, 0x28C, 0x302, 0x306, 0x338, 0x5D8, 0x6F2})

    def __init__(self):
        self.temps = [None] * 32      # 2 sensors per module
        self.volts = [None] * 96
        self.volts_t = [None] * 96   # When each cell was read (prex_celdas.py: only readings taken at rest)
        self.charge_w = None   # until a 0x222 frame came: unknown, not «not charging»

    def feed(self, t, ident, data):
        d = bytes(data)
        if len(d) < 8 and ident not in (0x116, 0x222, 0x28C, 0x302, 0x306, 0x256):
            return {}
        if ident == 0x102:
            return {"packV": round(_u16(d, 0) / 100, 1)}
        if ident == 0x106:
            # DI_torque1 on the powertrain bus (BogGyver's tesla_powertrain.dbc): the same layout as 0x108 on the
            # chassis bus (checked on the reference car: rpm / speed = 74.6). DI_motorRPM 32|16 signed,
            # DI_torqueMotor 16|13 signed x0.25 Nm. Shaft power from both, as Chasis does.
            rpm = int.from_bytes(d[4:6], "little", signed=True)
            raw = (d[2] | d[3] << 8) & 0x1FFF
            nm = (raw - 0x2000 if raw & 0x1000 else raw) * 0.25
            # DI_pedalPos 48|8 x0.4 % (tesla_powertrain.dbc): the accelerator, also in P/N (the FUEL V8 revs).
            return {"rpm": rpm, "torque": round(nm), "power": round(nm * rpm * 2 * math.pi / 60 / 1000, 1),
                    "pedal": round(d[6] * 0.4, 1)}
        if ident == 0x116:
            return {"gear": {1: "P", 2: "R", 3: "N", 4: "D"}.get((d[1] & 0x70) >> 4, "-")}
        if ident == 0x222:
            self.charge_w = _u16(d, 0)
            return {}
        if ident == 0x28C:
            v = _u16(d, 0) / 256
            # An ELM327 reading one id at a time may never catch 0x222; «not charging» would then hide Tessie's
            # «charging, 13 kW» at a Supercharger. Without 0x222 this source says nothing about charging.
            if self.charge_w is None:
                return {}
            on = v != 0 and self.charge_w != 0
            # 0x222 is the onboard (AC) charger: at a Supercharger it reads 0 while the car charges on DC
            # («not charging» hid Tessie's «charging, 8 kW»). So this source only ever says «charging».
            return {"charging": True, "chargeKw": round(self.charge_w / 1000, 1)} if on else {}
        if ident == 0x256:
            v = ((d[3] & 0x0F) << 8 | d[2]) / 10
            return {"speedShown": round(v if d[3] & 0x80 else v * MI_KM, 1)}
        if ident == 0x302:
            return {"batt": round(((d[1] >> 2) + ((d[2] & 0x0F) << 6)) / 10, 1)}
        if ident == 0x306:
            return {"invTemp": d[1] - 40, "motorTemp": d[2] - 40}
        if ident == 0x338:
            return {"range": round(_u16(d, 2) * MI_KM), "rangeIdeal": round(_u16(d, 0) * MI_KM),
                    "whPerKm": round(_u16(d, 4) / MI_KM)}
        if ident == 0x5D8:
            return {"odo": round(int.from_bytes(d[0:4], "little") / 1000 * MI_KM)}
        if ident == 0x6F2:
            v = [(d[2] & 0x3F) << 8 | d[1], (d[4] & 0x0F) << 10 | d[3] << 2 | d[2] >> 6,
                 (d[6] & 0x03) << 12 | d[5] << 4 | d[4] >> 4, d[7] << 6 | d[6] >> 2]
            if any(x in (0, 0x3FFF) for x in v) or d[0] > 31:
                return {}
            if d[0] < 24:
                for j, x in enumerate(v):
                    self.volts[d[0] * 4 + j] = 0.000305 * x
                    self.volts_t[d[0] * 4 + j] = t
                ok = [x for x in self.volts if x is not None]
                # Each cell too, as Scan My Tesla shows them (96 bricks, 6 per module, in order).
                return {"cellVMin": round(min(ok), 3), "cellVMax": round(max(ok), 3),
                        "cellsV": [None if x is None else round(x, 3) for x in self.volts]} if ok else {}
            for j, x in enumerate(v):
                self.temps[(d[0] - 24) * 4 + j] = 0.0122 * ((x & 0x1FFF) - (x & 0x2000))
            mods = [None if a is None or b is None else round((a + b) / 2, 1)
                    for a, b in zip(self.temps[0::2], self.temps[1::2])]
            ok = [m for m in mods if m is not None]
            return {"cells": mods, "modMin": min(ok), "modMax": max(ok)} if ok else {"cells": mods}
        return {}


# Car models: the decoder of the powertrain frames the PREX app sends, by the key of its CarModel (app
# CarModel.kt). Same keys on both sides; an unknown or missing key is the Tesla Model S legacy, the only one so
# far (and what older apps send, without key).
MODELOS = {"tesla-s-legacy": Traccion}
MODELO_DEFECTO = "tesla-s-legacy"


def _num(v, k=1.0, digits=1):
    try:
        return round(float(v) * k, digits)
    except (TypeError, ValueError):
        return None


def de_tessie(st, bt):
    """Tessie's /state and /battery as fields, with the time the car reported them (epoch s)."""
    cs, cl, vs = st.get("charge_state") or {}, st.get("climate_state") or {}, st.get("vehicle_state") or {}
    stamps = [s for s in (cs.get("timestamp"), cl.get("timestamp"), vs.get("timestamp")) if isinstance(s, (int, float))]
    charging = cs.get("charging_state") == "Charging"
    campos = {"online": st.get("state") == "online", "batt": _num(cs.get("battery_level"), digits=0),
              "range": _num(cs.get("battery_range"), MI_KM, 0), "cabin": _num(cl.get("inside_temp")),
              "outside": _num(cl.get("outside_temp")), "locked": vs.get("locked"), "sentry": vs.get("sentry_mode"),
              "door": any(vs.get(k) for k in ("df", "pf", "dr", "pr", "ft", "rt")), "charging": charging,
              "chargeKw": _num(cs.get("charger_power"), digits=0) if charging else 0,
              "odo": _num(vs.get("odometer"), MI_KM, 0), "modMin": _num(bt.get("module_temp_min")),
              "modMax": _num(bt.get("module_temp_max")), "kwhLeft": _num(bt.get("energy_remaining")),
              # Heating the pack to charge, or for departure: a warm pack is then expected.
              "precond": bool(cl.get("is_preconditioning") or cl.get("battery_heater")),
              # Seat heaters 0-3 (the seat offer of prex_ofertas.py): None when Tessie does not say.
              "seatL": cl.get("seat_heater_left") if isinstance(cl.get("seat_heater_left"), int) else None,
              "seatR": cl.get("seat_heater_right") if isinstance(cl.get("seat_heater_right"), int) else None,
              # The charge port flap and the cable (prex_puerto_carga.py): None when Tessie does not say.
              "portOpen": cs.get("charge_port_door_open") if isinstance(cs.get("charge_port_door_open"), bool) else None,
              "plugged": (cs.get("charging_state") not in ("Disconnected", None)) if "charging_state" in cs else None}
    return campos, (round(max(stamps) / 1000) if stamps else None)


class SmtCsv:
    """A Scan My Tesla log export ("All_<date>.csv": Time in ms and one column per decoded signal, empty when that
    signal did not change). Its own decoding, already in the panels' units (km, km/h, degC), so it needs no frame
    layouts: checked with a real log (rpm / speed = 74.6, as the chassis CAN's 74.7)."""
    nombre = "smt"
    SIMPLE = {"BMS SOC UI": "batt", "Rated range": "range", "Ideal range": "rangeIdeal", "Battery voltage": "packV",
              "Battery power": "battKw", "R mech power": "power", "R torque": "torque", "R motor RPM": "rpm",
              "Speed": "speed", "Steering angle": "steerSmt", "Inside temp": "cabin", "Outside temp": "outside",
              "Odometer": "odo", "R inverter": "invTemp", "R Stator temp": "motorTemp", "DC-DC output voltage": "v12",
              "Nominal remaining": "kwhLeft", "Cell temp min": "modMin", "Cell temp max": "modMax",
              "Cell volt min": "cellVMin", "Cell volt max": "cellVMax"}

    def __init__(self, cabecera):
        self.ix = {n.strip(): i for i, n in enumerate(cabecera)}
        self.temps = [None] * 32

    def fila(self, row):
        """(t seconds, fields that changed) of one CSV row."""
        def val(n):
            i = self.ix.get(n)
            if i is None or i >= len(row) or row[i].strip() in ("", "inf", "-inf", "nan"):
                return None
            try:
                return float(row[i])
            except ValueError:
                return None
        t = val("Time")
        f = {}
        for col, campo in self.SIMPLE.items():
            v = val(col)
            if v is not None:
                f[campo] = round(v) if campo in ("rpm", "odo", "range", "rangeIdeal") else round(v, 2)
        nuevo = False
        for k in range(32):
            v = val(f"Cell {k + 1:2d} temp")
            if v is not None:
                self.temps[k], nuevo = v, True
        if nuevo:   # two sensors per module
            f["cells"] = [None if a is None or b is None else round((a + b) / 2, 1)
                          for a, b in zip(self.temps[0::2], self.temps[1::2])]
        return (None if t is None else t / 1000), f
