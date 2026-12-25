"""Aviso del puerto de carga abierto.

Al abrocharse el conductor (0x201, CAN de la panda) se mira la tapa del puerto de carga. Hoy la tapa solo la da Tessie
(charge_port_door_open, con cobertura); cuando se identifique en el CAN (sesión parado, PRUEBAS_PARADO.md 10b) se
cambia la fuente y deja de depender de internet.

- Abrocharse: el cinturón del conductor pasa de suelto a abrochado, o ya va abrochado al empezar el viaje (el P30
  tarda en arrancar). Una vez por abrochado.
- Tessie puede tardar: se espera hasta ESPERA_S a una lectura hecha DESPUÉS de abrocharse (más un margen), para no
  avisar con la foto de cuando aún estaba cargando.
- Abierta y con el cable puesto: «sigues enchufado» (el coche no saldrá de P, pero mejor saberlo antes de intentarlo).
"""
import time

from app.prex_ofertas import VIAJE_GAP_S, _fresco
from app.prex_casa import casa

ESPERA_S = 120        # lo que se espera a Tessie tras abrocharse
MARGEN_S = 30         # una lectura de Tessie de hasta este rato antes de abrocharse vale
FRESCO_S = 10


class VigiaPuerto:
    """Llamar cada segundo con la foto de la fusión. Devuelve {"prex", "kitt", "karr"} para decir, o None.
    `necesita_tessie` es True mientras espera una lectura (quien llama refresca Tessie entonces)."""

    def __init__(self):
        self.can_visto = None
        self.cinturon = None
        self.desde = None          # cuándo se abrochó (esperando a Tessie)
        self.necesita_tessie = False

    def tick(self, foto, now=None):
        now = time.time() if now is None else now
        campos = foto.get("campos", {})
        if (foto.get("fuentes", {}).get("can") or {}).get("ok"):
            if self.can_visto is None or now - self.can_visto > VIAJE_GAP_S:
                self.cinturon = False      # viaje nuevo: un abrochado ya puesto cuenta como abrocharse
            self.can_visto = now
            c = _fresco(campos, "beltDriver", FRESCO_S)
            if c is not None:
                if c and not self.cinturon:
                    self.desde = now
                self.cinturon = c
        if self.desde is None:
            self.necesita_tessie = False
            return None
        if now - self.desde > ESPERA_S:
            self.desde, self.necesita_tessie = None, False
            return None
        x = campos.get("portOpen")
        # La edad de la lectura es la del coche (timestamp de Tessie): tiene que ser posterior a abrocharse - MARGEN_S.
        if not (isinstance(x, dict) and x.get("v") is not None and now - x.get("age", 1e9) >= self.desde - MARGEN_S):
            self.necesita_tessie = True
            return None
        self.desde, self.necesita_tessie = None, False
        if not x["v"]:
            return None
        return textos(_fresco(campos, "plugged", ESPERA_S + MARGEN_S) is True)


def textos(enchufado=False):
    if enchufado:
        return {"prex": "Ojo: el coche sigue enchufado al cargador.",
                "kitt": casa("%CONDUCTOR%, antes de salir: seguimos conectados al cargador."),
                "karr": "¿Pensabas irte con el cable puesto? Sigues enchufado."}
    return {"prex": "Ojo: el puerto de carga se ha quedado abierto.",
            "kitt": casa("%CONDUCTOR%, el puerto de carga se ha quedado abierto. Convendría cerrarlo antes de salir."),
            "karr": "El puerto de carga está abierto. Si quieres ir enseñándolo por ahí, tú sabrás."}
