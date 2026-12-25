"""Data for the KITT dashboard panels (/api/salpicadero).

Phase 3: what PREX already reads from Tessie. modular, any subset of three sources (whoever has only the CAN, only
Tessie or only Scan My Tesla fills as many fields as that source gives; with several, the fastest wins), merged field
by field in prex_salpicadero_fusion.py:
- tessie: read here, cached /state and /battery, at most once a minute however many screens poll; never wakes the car.
- can / smt: sent by whatever reads them (laptop or phone with the panda, phone with the OBDLink) to
  POST /api/salpicadero/fuente/<can|smt> as raw frames, decoded here (prex_salpicadero_fuentes.py); or any source as
  already-named fields. The sender authenticates like the app (paired device token).
GET keeps the old "tessie" block for pages built before this change. Read only: nothing here sends a command to the car.
"""
import datetime
import json
import logging
import re
import threading
import time
from pathlib import Path

from app.prex_averias import averias, register_averias_routes
from app.prex_celdas import CELDAS
from app.prex_ultimo_viaje import VIVO, km_nap_por_dia, textos_salpicadero

from app.prex_commands import TessieError, _request
from app.prex_salpicadero_fuentes import MODELO_DEFECTO, MODELOS, Chasis, Traccion, de_tessie
from app.prex_salpicadero_fusion import Fusion
from .debug import logger

REFRESH_S = 60
MAX_TRAMAS = 5000        # per request: 10 Hz batches of the ids the panels use are a few hundred
MAX_CAMPOS = 200
_NOMBRE = re.compile(r"^[a-z0-9_]{1,16}$")
_CAMPO = re.compile(r"^[A-Za-z0-9_]{1,32}$")

_lock = threading.Lock()
_cache = {"fetched": 0.0, "tessie": None, "error": None}
FUSION = Fusion()
_DECOD = {"can": Chasis(), "smt": Traccion()}
_vistos, _vistos_log = {}, {}
_decod_lock = threading.Lock()
_ultimo_estado = {}


class ContadorAuto:
    """Km driven with PrexPilot steering (the EPAS in EAC_ACTIVE), for all time, kept on disk. Live it only grows while
    the chassis CAN reaches this server. With bad coverage many km were lost that way. The live km are kept by day
    (the day the trip started, as the phone's recordings are named) and, when the pilot's phone is connected at home,
    its report says that day's real figure (conciliar): what is missing is added, once. Never subtracts."""
    BASE_KM = 0.0

    def __init__(self, path, now=time.time):
        self.path, self.now = path, now
        self._lock = threading.Lock()
        self.total, self._guardado = self.BASE_KM, 0.0
        self.dias, self.desde = {}, ""   # km counted per day; days before «desde» are already inside the total
        try:
            d = json.loads(self.path.read_text())
            self.total = float(d["km"])
            if isinstance(d.get("dias"), dict):
                self.dias = {str(k): float(v) for k, v in d["dias"].items()}
                self.desde = str(d.get("desde") or "")
            else:   # an old file: nobody knows how it splits by day, so past reports must not be added
                self.desde = self._dia(self.now() + 86400)
        except (OSError, ValueError, KeyError, TypeError):
            pass

    @staticmethod
    def _dia(t):
        return datetime.datetime.fromtimestamp(t).strftime("%Y-%m-%d")

    def sumar(self, km, inicio=None):
        if not 0 < km < 1:   # one batch is at most a few seconds of driving
            return
        with self._lock:
            self.total += km
            d = self._dia(self.now() if inicio is None else inicio)
            self.dias[d] = self.dias.get(d, 0.0) + km
            if self.now() - self._guardado >= 30:
                self._guardar()

    def conciliar(self, informes):
        """informes: {"AAAA-MM-DD": km} from the phone's recordings. Returns the km added."""
        extra = 0.0
        with self._lock:
            for d, km in (informes or {}).items():
                falta = km - self.dias.get(d, 0.0)
                if d >= self.desde and 0.05 < falta < 1500:
                    self.total += falta
                    self.dias[d] = km
                    extra += falta
            if extra:
                self._guardar()
        if extra:
            logger.info("Salpicadero: km en AUTO, %.1f recuperados de las grabaciones del P30 (total %.1f)", extra, self.total)
        return extra

    def _guardar(self):
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps({"km": round(self.total, 3), "actualizado": round(self.now()), "desde": self.desde,
                                       "dias": {k: round(v, 3) for k, v in sorted(self.dias.items())[-60:]}}))
            tmp.replace(self.path)
            self._guardado = self.now()
        except OSError as exc:
            logger.warning("Salpicadero: no pude guardar los km en AUTO (%s)", exc)


AUTO = ContadorAuto(Path(__file__).resolve().parents[2] / "server-data" / "km_auto.json")


def _read_tessie():
    st = _request("GET", "/state", params={"use_cache": "true"})
    bt = _request("GET", "/battery")
    campos, at = de_tessie(st, bt)
    return dict(campos, at=at)


# Panel 4 «COCHE»/«TERMICO»: Guardian's findings as zones of the drawing. Only amber (trend) and red
# (serious), Guardian's own levels; green is not shown.
_RULE_ZONES = {"hv_temperature_spread": ["pack"], "range_trend": ["pack"], "phantom_drain": ["pack"],
               "standby_drain": ["pack"], "standby_outlier": ["pack"], "charge_transfer_outlier": ["carga"],
               "charging_power": ["carga"], "charger_power": ["carga"]}
_WHEEL_ZONE = {"fl": "rueda_di", "fr": "rueda_dd", "rl": "rueda_ti", "rr": "rueda_td"}
_guardian_cache = {"at": 0.0, "value": []}


def _corto(texto, n=110):
    """Upper case, cut at a word, never inside one."""
    t = " ".join(str(texto or "").split())
    if len(t) > n:
        t = t[:n].rsplit(" ", 1)[0] + "…"
    return t.upper()


def _cifra(v, d=1):
    return f"{float(v):.{d}f}".replace(".", ",")


def _ultima(regla, ev):
    """The last atypical session in words, from Guardian's own evidence. None when the figures are not there."""
    u = ev.get("última_atípica") or {}
    try:
        cuando = time.strftime("%d/%m", time.localtime(float(u["started_at"])))
        if regla == "standby_outlier":
            return (f"Última, el {cuando}: {_cifra(u['duration_hours'], 0)} h aparcado, bajó un {_cifra(u['battery_drop_percent'], 0)} %"
                    f" ({_cifra(u['drop_percent_per_day'])} % al día). Lo normal en tu coche: {_cifra(ev['típica_por_24h'])} % al día.")
        if regla == "charge_transfer_outlier":
            minutos = float(u["duration_seconds"]) / 60
            return (f"Última, el {cuando}: carga de {_cifra(minutos, 0)} min, entraron {_cifra(u['energy_added_kwh'], 2)} kWh"
                    f" de {_cifra(u['energy_used_kwh'], 2)} kWh ({_cifra(u['transfer_efficiency_percent'], 0)} %)."
                    f" Lo normal: {_cifra(ev['eficiencia_típica'], 0)} %.")
    except (KeyError, TypeError, ValueError):
        return None
    return None


def _detalle(f):
    """What the panel shows when the driver taps a zone or a finding («que al pulsar te explique por qué está en
    amarillo»). Only Guardian's own words and figures; nothing is made up here."""
    ev = f.get("evidencia") or {}
    d = {"por_que": str(f.get("inferencia") or "")[:300], "ultima": _ultima(f.get("regla"), ev),
         "que_hacer": str(f.get("acción_recomendada") or "")[:300]}
    if ev.get("sesiones_atípicas") is not None and ev.get("comparables") is not None:
        d["cuantas"] = f"{ev['sesiones_atípicas']} de {ev['comparables']} sesiones comparables"
    return {k: v for k, v in d.items() if v}


def guardian_incidencias(now=time.time, snapshot=None, incidents=None):
    """[{"zonas": [...], "nivel": "warn"|"crit", "texto": "..."}] for panel 4, refreshed every 30 s."""
    if snapshot is None and now() - _guardian_cache["at"] < 30:
        return _guardian_cache["value"]
    try:
        if snapshot is None:
            from app.prex_integration import guardian_snapshot
            snapshot = guardian_snapshot() or {}
        if incidents is None:
            from app.prex_safety import open_incidents
            incidents = open_incidents()
    except Exception as exc:
        logger.info("Salpicadero: Guardian no disponible para el panel 4 (%s)", type(exc).__name__)
        return _guardian_cache["value"]
    out = [{"zonas": [], "nivel": "crit", "texto": _corto(i.get("hecho", "")),
            "detalle": {"por_que": str(i.get("hecho", ""))[:300]}} for i in incidents or []]
    for f in (snapshot.get("diagnostic") or {}).get("hallazgos") or []:
        nivel = {"rojo": "crit", "ámbar": "warn"}.get(f.get("nivel"))   # Guardian's own words (diagnostics.py)
        if not nivel or (f.get("regla") == "tire_alert_recent" and (f.get("resolucion_usuario") or {}).get("atendida")):
            continue
        regla, ev = f.get("regla"), f.get("evidencia") or {}
        zonas = [_WHEEL_ZONE[ev["rueda"]]] if ev.get("rueda") in _WHEEL_ZONE else list(_RULE_ZONES.get(regla, []))
        out.append({"zonas": zonas, "nivel": nivel, "texto": _corto(f.get("hecho_observado", "")), "detalle": _detalle(f)})
    _guardian_cache.update(at=now(), value=out)
    return out


def dashboard_data(now=time.time, ligero=False):
    """Merged fields plus the last Tessie reading, refreshed when older than a minute. On a Tessie failure the previous
    reading stays (with its own time) next to the error, so the page keeps what it had instead of blanking."""
    with _lock:
        if now() - _cache["fetched"] >= REFRESH_S:
            _cache["fetched"] = now()
            try:
                _cache["tessie"], _cache["error"] = _read_tessie(), None
                t = _cache["tessie"]
                FUSION.entrada("tessie", {k: v for k, v in t.items() if k != "at"}, t["at"] or now())
            except TessieError as exc:
                logger.warning("Salpicadero: Tessie no respondió (%s)", exc)
                _cache["error"] = str(exc)
        out = {"ok": True, "now": round(now()), "error": _cache["error"]}
        if not ligero:   # The full block, for older pages; the panels poll with ?ligero=1 (bad coverage)
            out["tessie"] = _cache["tessie"]
    out.update(FUSION.foto())
    AUTO.conciliar(km_nap_por_dia())
    out["campos"]["autoKm"] = {"v": round(AUTO.total, 1), "src": "prex", "age": 0.0}   # kept on disk: always shown
    out["guardian"] = guardian_incidencias(now)
    out["averias"] = averias()   # Avisos técnicos del coche sin resolver (panel 4, AVERIAS)
    out["viaje"] = textos_salpicadero()   # El último viaje de PrexPilot, en el recuadro de la fecha
    return out


def _valor_valido(v):
    if v is None or isinstance(v, (bool, int, float)) or (isinstance(v, str) and len(v) <= 64):
        return True
    return isinstance(v, list) and len(v) <= 128 and all(x is None or isinstance(x, (int, float)) for x in v)


def recibir(fuente, body, now=time.time):
    """One batch from a source. Returns (reply, http status)."""
    if not _NOMBRE.match(fuente or ""):
        return {"ok": False, "error": "Fuente no válida"}, 400
    # The sender's clock may differ from this server's: with "ahora" (its clock when sending) times are shifted.
    shift = 0.0
    if isinstance(body.get("ahora"), (int, float)):
        shift = now() - float(body["ahora"])
    tramas = body.get("tramas")
    if tramas is not None:
        if fuente == "smt":
            # The car model the app reads (body "modelo"); a new model gets a fresh decoder of its own.
            modelo = body.get("modelo") if body.get("modelo") in MODELOS else MODELO_DEFECTO
            with _decod_lock:
                if getattr(_DECOD["smt"], "modelo", MODELO_DEFECTO) != modelo:
                    _DECOD["smt"] = MODELOS[modelo]()
                    _DECOD["smt"].modelo = modelo
        dec = _DECOD.get(fuente)
        if dec is None:
            return {"ok": False, "error": "Esta fuente no admite tramas"}, 400
        if not isinstance(tramas, list) or len(tramas) > MAX_TRAMAS:
            return {"ok": False, "error": "Lote de tramas no válido"}, 400
        n = 0
        with _decod_lock:
            auto0 = getattr(dec, "km_auto", 0.0)
            for tr in tramas:
                try:
                    t, ident, data = float(tr[0]) + shift, int(tr[1]), bytes.fromhex(tr[2])
                except (TypeError, ValueError, IndexError):
                    continue
                if ident not in dec.ids or len(data) > 8:
                    continue
                _vistos.setdefault(fuente, {}).setdefault(ident, 0)
                _vistos[fuente][ident] += 1
                campos = dec.feed(t, ident, data)
                if fuente == "can" and campos:   # El viaje en directo (prex_ultimo_viaje)
                    VIVO.trama(t, campos, dec.km, dec.km_auto)
                    if "km" in campos:   # TRIP = this trip, not everything since PREX started
                        campos["km"] = VIVO.km_viaje()
                if campos:
                    FUSION.entrada(fuente, campos, t)
                    CELDAS.dato(t, campos, getattr(dec, "volts_t", None))
                n += 1
            AUTO.sumar(getattr(dec, "km_auto", 0.0) - auto0, VIVO.inicio())
            # Which ids really arrive, once a minute per source (the gear never showed from the OBD).
            if now() - _vistos_log.get(fuente, 0) >= 60 and _vistos.get(fuente):
                logging.getLogger("app.debug").info("Salpicadero: tramas de %s en el último minuto: %s", fuente,
                    " ".join(f"{i:03X}x{c}" for i, c in sorted(_vistos[fuente].items())))
                _vistos[fuente] = {}
                _vistos_log[fuente] = now()
        return {"ok": True, "tramas": n}, 200
    campos = body.get("campos")
    if not isinstance(campos, dict) or len(campos) > MAX_CAMPOS:
        return {"ok": False, "error": "Faltan tramas o campos"}, 400
    limpios = {k: v for k, v in campos.items() if _CAMPO.match(str(k)) and _valor_valido(v)}
    # The phone's OBDLink reader says what it is doing: logged on change, so a refusing adapter is
    # diagnosed from here without a cable to the phone.
    estado = limpios.get("obdEstado")
    if fuente == "obd" and isinstance(estado, str) and estado != _ultimo_estado.get(fuente):
        _ultimo_estado[fuente] = estado
        logger.info("Salpicadero: OBDLink del teléfono: %s", estado)
    t = float(body["t"]) + shift if isinstance(body.get("t"), (int, float)) else now()
    # Each field may carry its own measurement time; a value resent without news keeps its old time and
    # expires, instead of borrowing the newest frame's time. Grouped by time, oldest first.
    tiempos = body.get("tiempos")
    if isinstance(tiempos, dict):
        grupos = {}
        for k, v in limpios.items():
            tk = tiempos.get(k)
            tk = float(tk) + shift if isinstance(tk, (int, float)) and not isinstance(tk, bool) else t
            grupos.setdefault(tk, {})[k] = v
        for tk in sorted(grupos):
            FUSION.entrada(fuente, grupos[tk], tk)
            CELDAS.dato(tk, grupos[tk])
    else:
        FUSION.entrada(fuente, limpios, t)
        CELDAS.dato(t, limpios)
    return {"ok": True, "campos": len(limpios)}, 200


def register_salpicadero_routes(app):
    from flask import jsonify, request

    register_averias_routes(app)

    @app.get("/api/salpicadero")
    def salpicadero_data():
        return jsonify(dashboard_data(ligero=request.args.get("ligero") == "1"))

    @app.post("/api/salpicadero/fuente/<fuente>")
    def salpicadero_fuente(fuente):
        body = request.get_json(silent=True)
        if not isinstance(body, dict):
            return jsonify({"ok": False, "error": "Se requiere un objeto JSON"}), 400
        reply, status = recibir(fuente, body)
        return jsonify(reply), status
