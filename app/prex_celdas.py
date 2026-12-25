"""Guarda las tensiones de celda leídas en reposo por cualquier lector OBD, para que Guardián vea si una se queda atrás.
Tessie no las da. En marcha o cargando la diferencia es mayor y engaña, así que solo cuenta el coche quieto: sin
velocidad, sin potencia y sin cargar durante REPOSO_S, y con todas las celdas leídas dentro de ese rato. En un
Supercharger el OBD no ve la carga (0x222 es el cargador de a bordo) y se guardaron cinco lecturas cargando a 24-50 kW.
Ahora también cuenta como carga que el porcentaje suba estando quieto, y tras cargar se espera media hora. Vale para
cualquier modelo cuyo descodificador dé «cellsV» (tramas) o para quien mande ese campo ya hecho. Solo escribe en la
base local de Guardián; al coche no le envía nada."""
import os
import sqlite3
import threading
import time

REPOSO_S = 300          # quieto desde que se le vio parar (a 5 kW el porcentaje tarda unos 3 min en subir SUBE)
TRAS_CARGA_S = 1800     # las celdas tardan en asentarse después de cargar
SUBE = 0.3              # % de batería que solo puede subir cargando
TRAS_NOCHE_S = 30       # si llevaba más de media hora sin dar señales, ya estaba en reposo
HUECO_S, NOCHE_S = 60, 1800
CADA_S = 20 * 60        # una lectura cada 20 minutos basta


def _guardar(muestra, t):
    from app.prex_diagnostico import _db_path
    from guardian.tessie_mcp.storage import HistoryStore
    store = HistoryStore(str(_db_path()))
    vin = os.getenv("VIN", "").strip()
    if not vin:
        with store.connect() as con:
            fila = con.execute("SELECT vin FROM snapshots ORDER BY captured_at DESC LIMIT 1").fetchone()
        vin = fila[0] if fila else "OBD"
    store.save(vin, "cells", muestra, int(t))


class Celdas:
    def __init__(self, guardar=_guardar, now=time.time):
        self.guardar, self.now = guardar, now
        self._lock = threading.Lock()
        self.desde = self.ultimo = None     # quieto desde / último dato recibido
        self.minimo = REPOSO_S
        self.guardada = 0.0
        self.batt_min = None                # % más bajo desde que está quieto
        self.s = {}

    def dato(self, t, campos, tiempos=None):
        with self._lock:
            self._dato(t, campos, tiempos)

    def _dato(self, t, campos, tiempos):
        if t < self.now() - HUECO_S:   # la app reenvía la última trama aunque sea vieja
            return
        if self.ultimo is None or t - self.ultimo > HUECO_S:
            # Sin datos un rato: no se sabe si se movió o cargó. Tras una noche entera, el reposo ya está hecho.
            self.minimo = TRAS_NOCHE_S if self.ultimo is not None and t - self.ultimo > NOCHE_S else REPOSO_S
            self.desde, self.batt_min = t, None
        self.ultimo = max(self.ultimo or t, t)
        for k in ("batt", "modMin", "modMax"):
            if isinstance(campos.get(k), (int, float)):
                self.s[k] = (campos[k], t)
        n = lambda k: abs(campos[k]) if isinstance(campos.get(k), (int, float)) else 0
        # gpsSpeed: with the OBD unplugged only the phone's or the car's GPS says it is moving (a still GPS drifts up to ~3 km/h)
        if n("speed") > 0.5 or n("speedShown") > 0.5 or n("gpsSpeed") > 5 or n("power") > 1 or campos.get("charging") is True:
            self.desde, self.batt_min = t, None
            self.minimo = TRAS_CARGA_S if campos.get("charging") is True else max(REPOSO_S, self.minimo if self.minimo == TRAS_CARGA_S and not n("speed") and not n("speedShown") else 0)
            return
        batt = campos.get("batt")
        if isinstance(batt, (int, float)):
            if self.batt_min is None or batt < self.batt_min:
                self.batt_min = batt
            elif batt - self.batt_min >= SUBE:
                self.desde, self.batt_min, self.minimo = t, batt, TRAS_CARGA_S
                return
        v = campos.get("cellsV")
        if not isinstance(v, list) or t - self.desde < self.minimo or t - self.guardada < CADA_S:
            return
        while v and v[-1] is None:     # baterías con menos módulos
            v = v[:-1]
        inicio = self.desde + self.minimo / 2
        if len(v) < 8 or any(x is None for x in v) or (tiempos and any(x is None or x < inicio for x in tiempos[:len(v)])):
            return
        dato = lambda k: self.s[k][0] if k in self.s and t - self.s[k][1] < 600 else None
        muestra = {"v": [round(float(x), 4) for x in v], "soc": dato("batt"), "t_min": dato("modMin"), "t_max": dato("modMax"),
                   "rest_s": round(t - self.desde), "tras_parada_larga": self.minimo == TRAS_NOCHE_S}
        self.guardada = t
        try:
            self.guardar(muestra, t)
        except (sqlite3.Error, OSError):
            import logging
            logging.getLogger("app.debug").warning("Celdas: no pude guardar la lectura en Guardián")


CELDAS = Celdas()
