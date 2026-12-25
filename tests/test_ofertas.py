"""Memoria inmediata y oferta del asiento (prex_ofertas.py). Cada perfil es independiente."""
import pytest

from app import prex_avisos_ruta as a
from app import prex_ofertas as o


def C(**kw):
    """Campos de la fusión, todos frescos salvo que se indique (valor, edad)."""
    return {k: ({"v": v[0], "age": v[1]} if isinstance(v, tuple) else {"v": v, "age": 1}) for k, v in kw.items()}


def foto(can_ok=True, **kw):
    return {"campos": C(**kw), "fuentes": {"can": {"ok": can_ok, "age": 0.1}}}


@pytest.mark.parametrize("texto,esperado", [
    ("Sí", {"si": True, "nivel": 3, "quien": None}),
    ("sí, al dos", {"si": True, "nivel": 2, "quien": None}),
    ("Vale, a tope", {"si": True, "nivel": 3, "quien": None}),
    ("al uno", {"si": True, "nivel": 1, "quien": None}),
    ("los dos", {"si": True, "nivel": 3, "quien": "ambos"}),
    ("solo el mío", {"si": True, "nivel": 3, "quien": "conductor"}),
    ("el del copiloto al 2", {"si": True, "nivel": 2, "quien": "copiloto"}),
    ("No, gracias", {"si": False}),
    ("déjalo", {"si": False}),
    ("no, así está bien", {"si": False}),
])
def test_respuestas_cortas(texto, esperado):
    assert o.respuesta(texto) == esperado


@pytest.mark.parametrize("texto", ["a qué hora llegamos", "pon música", "No sé, qué temperatura hace",
                                   "sí, y ponme algo de Queen", "¿Cuánta batería queda?"])
def test_otras_frases_no_son_respuesta(texto):
    assert o.respuesta(texto) is None


def test_la_oferta_es_solo_del_perfil_que_la_oyo():
    hechos = []
    poner = lambda asiento, nivel: hechos.append((asiento, nivel))
    o.ofrecer("kitt", {"tipo": "asiento", "asientos": ["conductor"]}, now=100)
    assert o.resolver("karr", "sí", poner, now=110) is None          # KARR no sabe lo que preguntó KITT
    assert o.resolver("kitt", "sí, al dos", poner, now=110) == "Hecho: tu asiento al 2."
    assert hechos == [("conductor", 2)]
    assert o.resolver("kitt", "sí", poner, now=111) is None           # ya resuelta


def test_caduca_y_otra_frase_la_descarta():
    poner = lambda *x: pytest.fail("no debía encender nada")
    o.ofrecer("prex", {"tipo": "asiento", "asientos": ["conductor"]}, now=0)
    assert o.resolver("prex", "sí", poner, now=o.VIGENCIA_S + 1) is None
    o.ofrecer("prex", {"tipo": "asiento", "asientos": ["conductor"]}, now=0)
    assert o.resolver("prex", "pon música", poner, now=5) is None
    assert o.pendiente("prex", now=6) is None
    o.ofrecer("prex", {"tipo": "asiento", "asientos": ["conductor"]}, now=0)
    assert "apagado" in o.resolver("prex", "no", poner, now=5)


def test_los_dos_y_el_error_se_dicen():
    hechos = []
    o.ofrecer("prex", {"tipo": "asiento", "asientos": ["conductor", "copiloto"]}, now=0)
    assert o.resolver("prex", "sí, al uno", lambda s, n: hechos.append((s, n)), now=1) == "Hecho: los asientos al 1."
    assert hechos == [("conductor", 1), ("copiloto", 1)]

    def falla(s, n):
        raise RuntimeError("el grupo asientos no está permitido")
    o.ofrecer("prex", {"tipo": "asiento", "asientos": ["conductor"]}, now=0)
    assert o.resolver("prex", "sí", falla, now=1).startswith("No he podido")


def test_vigia_una_vez_por_viaje_y_solo_con_frio():
    v = o.VigiaAsiento()
    assert v.tick(foto(cabin=12, seatL=0), now=0) is None               # 12 °C: no
    v = o.VigiaAsiento()
    r = v.tick(foto(cabin=9.6, seatL=0), now=0)
    assert r["asientos"] == ["conductor"] and "10 grados" in r["textos"]["kitt"]
    assert v.tick(foto(cabin=9.6, seatL=0), now=10) is None             # una vez por viaje
    v2 = o.VigiaAsiento()
    v2.tick(foto(cabin=9, seatL=0), now=0)
    v2.tick(foto(can_ok=False), now=100)
    assert v2.tick(foto(cabin=9, seatL=0), now=100 + o.VIAJE_GAP_S + 1) is not None   # viaje nuevo, otra vez


def test_vigia_copiloto_y_asiento_ya_encendido():
    v = o.VigiaAsiento()
    r = v.tick(foto(cabin=5, seatL=0, seatR=0, beltPassenger=True), now=0)
    assert r["asientos"] == ["conductor", "copiloto"] and "copiloto" in r["textos"]["prex"]
    v = o.VigiaAsiento()
    assert v.tick(foto(cabin=5, seatL=2, seatR=0, beltPassenger=False), now=0) is None   # ya calienta y no hay nadie
    v = o.VigiaAsiento()
    v = o.VigiaAsiento()
    v.tick(foto(can_ok=True), now=0)                                     # empieza sin dato de temperatura
    assert v.tick(foto(cabin=5, seatL=0), now=o.OFERTA_PLAZO_S + 1) is None   # pasado el plazo, ya no


def test_ahora_solo_lo_fresco():
    s = o.ahora(C(speedShown=87.4, gear="D", beltDriver=True, beltPassenger=True, cabin=(9.4, 300), seatL=0,
                  batt=(80, 60)))
    assert s == ("velocidad 87 km/h, marcha D, Alex con cinturón, copiloto con cinturón (hay alguien al lado), "
                 "dentro 9 °C, asiento de Alex apagado, batería 80 %")
    assert o.ahora(C(speedShown=(50, 60), cabin=(9, 3600))) == ""


def test_ahora_dice_si_prexpilot_dirige():
    assert o.ahora(C(speedShown=100, steerAuto=True)) == "velocidad 100 km/h, modo AUTO activo: PrexPilot lleva el volante"
    assert o.ahora(C(speedShown=100, steerAuto=False)) == "velocidad 100 km/h, modo AUTO apagado: PrexPilot no toca el volante, lo lleva Alex"
    assert o.ahora(C(speedShown=100, steerAuto=(True, 30))) == "velocidad 100 km/h"   # dato viejo: no se dice


def test_ahora_resto_del_salpicadero():
    s = o.ahora(C(speed=110, range=210, cruise=True, cruiseState=2, cruiseSet=110, visionFrozen=True, planValid=False, calStatus=1,
                  calPct=100, locked=False, door=True, tpmsMin=2.45, low12v=True))
    assert s == ("velocidad 110 km/h, autonomía 210 km, velocidad: la lleva el coche con el crucero a 110 km/h, no Alex, AVISO: cámara de PrexPilot congelada, "
                 "AVISO: PrexPilot sin plan, coche abierto, AVISO: puerta o maletero abierto, "
                 "presión mínima de rueda 2.5 bar (BAJA), AVISO: batería de 12 V baja")
    assert o.ahora(C(charging=True, chargeKw=7.2, locked=True, sentry=True, cruise=False, visionFrozen=False,
                     low12v=False, door=False)) == "cargando a 7.2 kW, coche cerrado, modo centinela puesto"


def test_aviso_con_pregunta_queda_pendiente_para_el_perfil_que_lo_oye():
    a._queue.clear()
    o.olvidar("karr")
    a.announce({"prex": "p", "kitt": "k", "karr": "r"}, now=100.0, oferta={"tipo": "asiento", "asientos": ["conductor"]})
    got = a.pending(0, now=101.0, perfil="karr")
    assert got == [{"id": got[0]["id"], "texto": "r", "pregunta": True}]
    assert o.pendiente("karr", now=102.0)["asientos"] == ["conductor"]
    assert o.pendiente("kitt", now=102.0) is None
    a._queue.clear()


def test_ahora_quien_lleva_la_velocidad():
    assert o.ahora(C(cruiseState=1, cruiseSet=120)) == "velocidad: la lleva Alex (crucero apagado, último fijado a 120 km/h)"
    assert o.ahora(C(cruiseState=0)) == "velocidad: la lleva Alex (crucero apagado)"
    assert o.ahora(C(cruiseState=4, cruiseSet=100)) == "velocidad: la lleva Alex con el acelerador; el crucero sigue puesto a 100 km/h y vuelve cuando suelte"
    # El pedal del CAN es lo que pide el crucero, no el pie del conductor: no cambia nada
    assert o.ahora(C(cruiseState=2, cruiseSet=100, pedal=20)).startswith("velocidad: la lleva el coche")
    # Acelerando por encima, el coche sigue en estado 2
    assert o.ahora(C(cruiseState=2, cruiseSet=95, speedShown=115)).endswith(
        "velocidad: la lleva Alex con el acelerador; el crucero sigue puesto a 95 km/h y vuelve cuando suelte")
    assert "la lleva el coche" in o.ahora(C(cruiseState=2, cruiseSet=100, speedShown=102))
    assert o.ahora(C(cruiseState=3, cruiseSet=60)) == "velocidad: la lleva el coche con el crucero a 60 km/h, no Alex (parado detrás de otro)"
