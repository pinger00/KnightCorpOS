"""El último viaje de PrexPilot: PREX lo cuenta si se lo preguntan y el salpicadero lo enseña en el recuadro de
la fecha. Lo escribe prexpilot-build/viajes/informe_viaje.py cuando el P30 del piloto se conecta al PC
(viaje-auto.sh); aquí solo se lee, sin inventar nada que no esté en el fichero."""
import datetime
import json
import threading
import time
from pathlib import Path

FICHERO = Path(__file__).resolve().parents[2] / "server-data" / "ultimo_viaje.json"
HORAS_SALPICADERO = 36   # el recuadro lo enseña hasta el día siguiente; luego vuelve a ser solo la fecha


def _leer(fichero=None):
    try:
        return json.loads(Path(fichero or FICHERO).read_text())
    except (OSError, ValueError):
        return None


_informes = {"mtime": None, "dias": {}}


def km_nap_por_dia(fichero=None):
    """{día: km con PrexPilot dirigiendo} de los informes del P30 (informe_viaje.py, «dias_nap»). Relee solo si cambia."""
    p = Path(fichero or FICHERO)
    try:
        m = (str(p), p.stat().st_mtime_ns)
    except OSError:
        return {}
    if m != _informes["mtime"]:
        d = _leer(p) or {}
        dias = d.get("dias_nap") if isinstance(d.get("dias_nap"), dict) else {}
        _informes.update(mtime=m, dias={str(k): float(v) for k, v in dias.items() if isinstance(v, (int, float))})
    return _informes["dias"]


class ViajeVivo:
    """El viaje en curso contado en directo con el CAN que el P30 manda al servidor. Mismos criterios que informe_viaje.py: km
    con EPAS_eacStatus 2, toma = deja de dirigir a >10 km/h, causa freno o intermitente en ±1,5 s, si no «volante u otra».
    Llega a 1–4 tramas/s y se corta sin cobertura: es un avance; el informe al conectar el P30 al PC es el completo y lo
    sustituye."""
    HUECO_S = 15 * 60

    def __init__(self, path=None, now=time.time):
        self.path, self.now = Path(path) if path else FICHERO.with_name("viaje_vivo.json"), now
        self._lock = threading.Lock()
        self.v, self._est, self._km, self._pend, self._guardado = None, {}, None, [], 0.0
        try:
            self.v = json.loads(self.path.read_text())
        except (OSError, ValueError):
            pass

    def trama(self, t, campos, km, km_auto):
        with self._lock:
            v = self.v
            if v is None or t - v["ultimo"] > self.HUECO_S:
                self._cerrar_pendientes()
                v = self.v = {"inicio": t, "ultimo": t, "km": 0.0, "km_nap": 0.0, "enganches": 0, "tomas": 0, "causas": {}}
                self._est, self._km, self._pend = {}, None, []
            if t < v["ultimo"] - 5:   # lote atrasado de otro reloj: no mezclar
                return
            v["ultimo"] = max(v["ultimo"], t)
            if self._km is not None:
                d, da = km - self._km[0], km_auto - self._km[1]
                if 0 <= d < 1:
                    v["km"] += d
                if 0 <= da < 1:
                    v["km_nap"] += da
            self._km = (km, km_auto)
            e = self._est
            for k, kk in (("speed", "speed"), ("auto", "steerAuto"), ("brake", "brake"), ("left", "left"), ("right", "right")):
                if kk in campos:
                    previo = e.get(k)
                    e[k] = campos[kk]
                    if k == "auto" and previo is not None and previo != e[k]:
                        if e[k]:
                            v["enganches"] += 1
                        elif e.get("speed", 0) > 10:
                            self._pend.append({"t": t, "causa": None})
            freno, inter = e.get("brake"), e.get("left") or e.get("right")
            for p in self._pend:   # el estado al soltar (lo último que se sabía) y lo que llega en los 1,5 s siguientes
                if p["causa"] is None and abs(t - p["t"]) <= 1.5 and (freno or inter):
                    p["causa"] = "freno" if freno else "intermitente"
            listos = [p for p in self._pend if t - p["t"] > 1.5]
            self._pend = [p for p in self._pend if t - p["t"] <= 1.5]
            for p in listos:
                self._contar(p)
            if self.now() - self._guardado >= 30:
                self._guardar()

    def _contar(self, p):
        c = p["causa"] or "volante u otra"
        self.v["tomas"] += 1
        self.v["causas"][c] = self.v["causas"].get(c, 0) + 1

    def _cerrar_pendientes(self):
        for p in self._pend:
            self._contar(p)
        self._pend = []
        if self.v:
            self._guardar()

    def _guardar(self):
        try:
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.v))
            tmp.replace(self.path)
            self._guardado = self.now()
        except OSError:
            pass

    def km_viaje(self):
        """Km del viaje en curso (uno nuevo tras HUECO_S sin datos)."""
        with self._lock:
            return round(self.v["km"], 3) if self.v else None

    def inicio(self):
        with self._lock:
            return self.v["inicio"] if self.v else None

    def foto(self):
        with self._lock:
            return dict(self.v, causas=dict(self.v["causas"])) if self.v else None


VIVO = ViajeVivo()
MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre",
         "diciembre"]


def _n(x):
    return f"{x:.1f}".replace(".", ",").replace(",0", "")


def _elegir(fichero=None, vivo=None, ahora=None):
    """(«informe», datos) o («vivo», viaje): el informe completo si cubre el viaje más reciente; si no, el directo."""
    d = _leer(fichero)
    v = vivo.foto() if vivo is not None else VIVO.foto()
    if v and v["km"] >= 0.5:
        fin_inf = None
        try:
            fin_inf = datetime.datetime.fromisoformat(d["viaje"]["fin"]).timestamp()
        except (TypeError, KeyError, ValueError):
            pass
        if fin_inf is None or fin_inf < v["ultimo"] - 300:
            return "vivo", v
    return ("informe", d) if d and d.get("frase") else (None, None)


def _frase_vivo(v, ahora):
    i, u = datetime.datetime.fromtimestamp(v["inicio"]), datetime.datetime.fromtimestamp(v["ultimo"])
    en_curso = ahora - v["ultimo"] < ViajeVivo.HUECO_S
    pct = round(100 * v["km_nap"] / v["km"]) if v["km"] else 0
    s = (f"Viaje en curso desde las {i:%H:%M}: " if en_curso else
         f"Último viaje, el {i.day} de {MESES[i.month - 1]} de {i:%H:%M} a {u:%H:%M}: ")
    s += f"{_n(v['km'])} km, {_n(v['km_nap'])} con NAP dirigiendo ({pct} %). "
    if v["tomas"]:
        partes = [f"{v['causas'][c]} con el {c}" for c in ("volante u otra", "freno", "intermitente") if v["causas"].get(c)]
        s += f"{v['enganches']} enganches y {v['tomas']} tomas de control: " + ", ".join(partes) + ". "
    elif v["enganches"]:
        s += f"{v['enganches']} enganches, sin tomas de control en marcha. "
    s += ("Contado en directo con lo que llega del coche; " if en_curso else "Es lo que llegó en directo; ") + \
         "el informe completo, con avisos y batería del móvil, sale al conectar el móvil del piloto al ordenador."
    return s


def get_last_trip(fichero=None, vivo=None, ahora=None):
    ahora = ahora or time.time()
    tipo, d = _elegir(fichero, vivo, ahora)
    if tipo == "vivo":
        return {"frase": _frase_vivo(d, ahora), "en_directo": True}
    if tipo == "informe":
        return {"frase": d["frase"], "informe_generado": d.get("generado")}
    return {"frase": "Todavía no hay informe de ningún viaje: se hace solo al conectar el móvil del piloto al ordenador de casa."}


def textos_salpicadero(fichero=None, ahora=None, vivo=None):
    """Los dos textos del recuadro mientras el viaje es reciente (en curso o de las últimas 36 h); [] si no."""
    ahora = ahora or datetime.datetime.now()
    tipo, d = _elegir(fichero, vivo, ahora.timestamp())
    if tipo == "vivo":
        if ahora.timestamp() - d["ultimo"] >= HORAS_SALPICADERO * 3600:
            return []
        return [f"NAP {round(d['km_nap'])} DE {round(d['km'])} KM", f"{d['tomas']} TOMAS"]
    if tipo != "informe":
        return []
    try:
        gen = datetime.datetime.fromisoformat(d["generado"])
    except (TypeError, KeyError, ValueError):
        return []
    if not 0 <= (ahora - gen).total_seconds() < HORAS_SALPICADERO * 3600:
        return []
    return [str(t).upper()[:18] for t in d.get("salpicadero", [])][:2]
