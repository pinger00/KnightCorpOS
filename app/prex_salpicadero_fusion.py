"""Field-by-field merge of the dashboard's car sources.

Each source (can, smt, tessie, or any other that gives the same field names) hands in values with the time they
were measured. For every field, among the sources whose value is still fresh, the one that updates fastest
wins; between equally fast ones, the newest value. A value older than its source's limit is not shown: the page
then draws dashes, never an old number as if current. Sources that never send anything simply never win, so any
subset works.
"""
import threading
import time

# How long a value from each source still counts, in seconds. CAN and the OBDLink stream several times a second;
# Tessie is asked once a minute and, with the car asleep, keeps the last thing the car said (shown with its time).
CADUCIDAD = {"can": 3.0, "smt": 3.0, "tessie": 6 * 3600.0}
CADUCIDAD_OTRA = 10.0
# Some fields change slowly and even a fast source sends them slowly: Scan My Tesla's log (the reference car) has
# the module temperatures every ~30 s and the battery % every ~20 s. A field keeps for the longer of the two
# limits.
CADUCIDAD_CAMPO = {"cells": 120.0, "modMin": 120.0, "modMax": 120.0, "cellVMin": 120.0, "cellVMax": 120.0, "cellsV": 120.0,
                   "batt": 120.0, "range": 120.0, "rangeIdeal": 120.0, "kwhLeft": 300.0, "odo": 600.0,
                   "cabin": 300.0, "outside": 300.0, "v12": 30.0, "invTemp": 120.0, "motorTemp": 120.0,
                   # A plain ELM327 reads one id at a time and comes round every few seconds; charging and pack
                   # voltage change slowly. Speed, rpm and gear stay strict.
                   "charging": 30.0, "chargeKw": 30.0, "packV": 10.0, "whPerKm": 30.0, "gear": 8.0}


class Fusion:
    def __init__(self, caducidad=None, now=time.time):
        self.cad = dict(CADUCIDAD if caducidad is None else caducidad)
        self.now = now
        self._lock = threading.Lock()
        self._v = {}        # field -> {source: (value, t_measured)}
        self._fuente = {}   # source -> {"ultimo": t, "periodo": s (moving average of the gap between updates), "n": count}

    def entrada(self, fuente, campos, t=None):
        """Values from one source, measured at t (epoch s; now if None)."""
        now = self.now()
        t = now if t is None else min(float(t), now)   # a sender's clock ahead of ours must not look fresher than now
        with self._lock:
            info = self._fuente.setdefault(fuente, {"ultimo": None, "periodo": None, "n": 0})
            if info["ultimo"] is not None and t > info["ultimo"]:
                gap = t - info["ultimo"]
                info["periodo"] = gap if info["periodo"] is None else 0.9 * info["periodo"] + 0.1 * gap
            if info["ultimo"] is None or t >= info["ultimo"]:
                info["ultimo"] = t
            info["n"] += len(campos)
            for k, v in campos.items():
                prev = self._v.setdefault(k, {}).get(fuente)
                if prev is None or t >= prev[1]:
                    self._v[k][fuente] = (v, t)

    def _limite(self, fuente, campo=None):
        return max(self.cad.get(fuente, CADUCIDAD_OTRA), CADUCIDAD_CAMPO.get(campo, 0.0))

    def foto(self):
        """{"campos": {field: {"v", "src", "age"}}, "fuentes": {source: {"ok", "age", "periodo"}}} at this moment."""
        now = self.now()
        with self._lock:
            periodo = {f: (i["periodo"] if i["periodo"] is not None else float("inf")) for f, i in self._fuente.items()}
            campos = {}
            for k, por_fuente in self._v.items():
                vivos = [(periodo.get(f, float("inf")), -t, f, v) for f, (v, t) in por_fuente.items()
                         if now - t <= self._limite(f, k)]
                if not vivos:
                    continue
                _, neg_t, f, v = min(vivos, key=lambda x: (x[0], x[1]))
                campos[k] = {"v": v, "src": f, "age": round(max(0.0, now + neg_t), 1)}
            fuentes = {f: {"ok": i["ultimo"] is not None and now - i["ultimo"] <= self._limite(f),
                           "age": None if i["ultimo"] is None else round(now - i["ultimo"], 1),
                           "periodo": None if i["periodo"] is None else round(i["periodo"], 3)}
                       for f, i in self._fuente.items()}
        return {"campos": campos, "fuentes": fuentes}
