from app.prex_ofertas import VIAJE_GAP_S
from app.prex_puerto_carga import ESPERA_S, VigiaPuerto
from app.prex_salpicadero_fuentes import de_tessie


def foto(cinturon=None, puerto=None, edad_tessie=5.0, enchufado=None, can=True):
    campos = {}
    if cinturon is not None:
        campos["beltDriver"] = {"v": cinturon, "age": 0.5}
    if puerto is not None:
        campos["portOpen"] = {"v": puerto, "age": edad_tessie}
    if enchufado is not None:
        campos["plugged"] = {"v": enchufado, "age": edad_tessie}
    return {"campos": campos, "fuentes": {"can": {"ok": can}}}


def test_se_abrocha_con_el_puerto_abierto():
    v = VigiaPuerto()
    t = 1000.0
    assert v.tick(foto(False), t) is None
    s = v.tick(foto(True, puerto=True, edad_tessie=2), t + 5)
    assert "abierto" in s["kitt"]
    assert v.tick(foto(True, puerto=True, edad_tessie=2), t + 10) is None   # una vez


def test_puerto_cerrado_no_dice_nada():
    v = VigiaPuerto()
    v.tick(foto(False), 1000.0)
    assert v.tick(foto(True, puerto=False, edad_tessie=1), 1005.0) is None
    assert not v.necesita_tessie


def test_espera_una_lectura_de_tessie_nueva():
    v = VigiaPuerto()
    t = 1000.0
    v.tick(foto(False), t)
    # Lectura de hace 10 min (cuando aún cargaba): no vale, pide Tessie.
    assert v.tick(foto(True, puerto=True, edad_tessie=600), t + 5) is None
    assert v.necesita_tessie
    s = v.tick(foto(True, puerto=True, edad_tessie=3), t + 40)
    assert s and not v.necesita_tessie


def test_sin_tessie_se_rinde():
    v = VigiaPuerto()
    t = 1000.0
    v.tick(foto(False), t)
    v.tick(foto(True), t + 5)
    assert v.necesita_tessie
    assert v.tick(foto(True), t + 5 + ESPERA_S + 1) is None
    assert not v.necesita_tessie


def test_ya_abrochado_al_empezar_el_viaje():
    v = VigiaPuerto()
    assert v.tick(foto(True, puerto=True, edad_tessie=1), 1000.0)


def test_otro_viaje_vuelve_a_mirar():
    v = VigiaPuerto()
    t = 1000.0
    assert v.tick(foto(True, puerto=False, edad_tessie=1), t) is None
    assert v.tick(foto(True, puerto=True, edad_tessie=1), t + VIAJE_GAP_S + 60)


def test_enchufado():
    v = VigiaPuerto()
    s = v.tick(foto(True, puerto=True, edad_tessie=1, enchufado=True), 1000.0)
    assert "enchufado" in s["prex"]


def test_tessie_da_la_tapa_y_el_cable():
    c, _ = de_tessie({"charge_state": {"charge_port_door_open": True, "charging_state": "Disconnected"}}, {})
    assert c["portOpen"] is True and c["plugged"] is False
    c, _ = de_tessie({"charge_state": {"charging_state": "Stopped"}}, {})
    assert c["portOpen"] is None and c["plugged"] is True
