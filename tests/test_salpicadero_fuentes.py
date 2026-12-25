"""Dashboard sources: chassis CAN, Scan My Tesla's powertrain CAN and Tessie, merged field by field."""
from app import prex_salpicadero as sp
from app.prex_salpicadero_fuentes import Chasis, Traccion, decodificar
from app.prex_salpicadero_fusion import Fusion

# Real frames from the driver's trip 4, with the values cantools gives with NAP's tesla_preap DBC.
SPEED = (0x155, "6b61316252138e03")      # ESP_vehicleSpeed 50.06
MOTOR = (0x108, "03810201e8032ba4")      # DI_motorRPM 1000, DI_torqueMotor 64.5
CRUISE = (0x368, "8428e9b364e06448")     # DI_cruiseState 2, DI_digitalSpeed 100, DI_analogSpeed 100.1
WHEEL = (0x0E, "1fe03fff08ffb0e3")       # StW_AnglHP -3.2
CARSTATE = (0x318, "9a0b311008120000")   # 49 UTC, low beams off


def frame(f):
    return f[0], bytes.fromhex(f[1])


def test_chassis_signals_match_the_dbc():
    assert round(decodificar(*frame(SPEED))["ESP_vehicleSpeed"], 2) == 50.06
    m = decodificar(*frame(MOTOR))
    assert (m["DI_motorRPM"], m["DI_torqueMotor"]) == (1000, 64.5)
    c = decodificar(*frame(CRUISE))
    assert (c["DI_cruiseState"], c["DI_digitalSpeed"], round(c["DI_analogSpeed"], 1)) == (2, 100, 100.1)
    assert round(decodificar(*frame(WHEEL))["StW_AnglHP"], 1) == -3.2


def test_chassis_fields_for_the_panels():
    c = Chasis()
    assert c.feed(10.0, *frame(SPEED))["speed"] == 50.1
    f = c.feed(10.01, *frame(MOTOR))
    assert f["rpm"] == 1000 and f["torque"] in (64, 65)
    assert f["power"] == round(64.5 * 1000 * 2 * 3.141592653589793 / 60 / 1000, 1)
    f = c.feed(10.02, *frame(CRUISE))
    assert f["cruise"] is True and f["cruiseSet"] == 100 and f["speedShown"] == 100.1
    assert c.feed(10.03, *frame(WHEEL))["steer"] == -3.2
    f = c.feed(10.04, *frame(CARSTATE))
    assert f["clock"] == 1794154729 and f["lo"] is False and f["door"] is False
    # Trip distance from the speed: 1 s at 50.06 km/h.
    assert c.feed(11.0, *frame(SPEED))["km"] == round(50.06 / 3600, 3)
    assert c.feed(11.0, 0x7FF, b"\x00" * 8) == {}   # not a frame the panels use


def test_tyres_from_the_chassis_bus():
    f = Chasis().feed(1.0, 0x31F, bytes([83, 0, 84, 0, 0xFE, 0, 0, 0]))
    assert f == {"tpmsMin": round(83 / 2.755 * 0.0689476, 2)}


def _modulos(idx, raw4):
    """A 0x6F2 frame (OVMS layout) carrying four 14-bit values."""
    v1, v2, v3, v4 = raw4
    d = [idx, v1 & 0xFF, (v1 >> 8) & 0x3F | (v2 & 0x03) << 6, (v2 >> 2) & 0xFF, (v2 >> 10) & 0x0F | (v3 & 0x0F) << 4,
         (v3 >> 4) & 0xFF, (v3 >> 12) & 0x03 | (v4 & 0x3F) << 2, (v4 >> 6) & 0xFF]
    return bytes(d)


def test_powertrain_module_temperatures_and_cells():
    s = Traccion()
    t = round(25 / 0.0122)                                   # 25 degC
    f = s.feed(1.0, 0x6F2, _modulos(24, [t, t + 82, t, t]))  # module 1: 25 and 26 degC; module 2: 25 and 25
    assert f["cells"][0] == round((25 * 0 + t * 0.0122 + (t + 82) * 0.0122) / 2, 1) and f["cells"][1] == round(t * 0.0122, 1)
    assert f["cells"][2] is None and f["modMin"] == f["cells"][1] and f["modMax"] == f["cells"][0]
    v = round(3.9 / 0.000305)
    f = s.feed(1.1, 0x6F2, _modulos(0, [v, v, v + 100, v]))
    assert f["cellVMin"] == round(v * 0.000305, 3) and f["cellVMax"] == round((v + 100) * 0.000305, 3)
    # Every cell, in brick order, None where none has arrived yet.
    assert len(f["cellsV"]) == 96 and f["cellsV"][2] == f["cellVMax"] and f["cellsV"][4] is None
    assert s.feed(1.2, 0x6F2, _modulos(0, [0x3FFF, v, v, v])) == {}   # no data marker
    assert s.feed(1.3, 0x302, bytes([0, 0x2C << 2 & 0xFF, 0x03, 0, 0, 0, 0, 0]))["batt"] == round(((0x2C << 2 & 0xFF) >> 2 | 3 << 6) / 10, 1)


def test_the_fastest_fresh_source_wins_and_old_values_drop_out():
    clock = [1000.0]
    fu = Fusion(now=lambda: clock[0])
    for k in range(5):                       # Tessie once a minute
        fu.entrada("tessie", {"batt": 70 + k, "range": 300}, 1000 - 240 + 60 * k)
    for k in range(20):                      # OBDLink ten times a second
        fu.entrada("smt", {"batt": 71.5}, 998 + 0.1 * k)
    c = fu.foto()["campos"]
    assert c["batt"]["src"] == "smt" and c["batt"]["v"] == 71.5
    assert c["range"]["src"] == "tessie"     # only Tessie gives it: still there
    clock[0] += 130                          # the OBDLink stops (battery % keeps 2 min): back to Tessie
    c = fu.foto()["campos"]
    assert c["batt"]["src"] == "tessie" and c["batt"]["v"] == 74
    clock[0] += 7 * 3600                     # and after hours, nothing: the page draws dashes
    assert fu.foto()["campos"] == {}


def test_only_one_source_still_fills_everything_it_has():
    fu = Fusion(now=lambda: 50.0)
    fu.entrada("can", {"speed": 80.0, "rpm": 6000}, 49.9)
    f = fu.foto()
    assert set(f["campos"]) == {"speed", "rpm"} and f["fuentes"]["can"]["ok"] is True


def _post(client, fuente, body):
    return client.post(f"/api/salpicadero/fuente/{fuente}", json=body, headers={"Origin": "http://localhost"})


def test_frames_posted_by_the_panda_reader_reach_the_page(client, monkeypatch):
    monkeypatch.setattr(sp, "FUSION", Fusion())
    monkeypatch.setitem(sp._DECOD, "can", Chasis())
    monkeypatch.setitem(sp._cache, "fetched", 1e18)   # no Tessie read in this test
    r = _post(client, "can", {"ahora": 500.0, "tramas": [[499.9, SPEED[0], SPEED[1]], [499.95, MOTOR[0], MOTOR[1]],
                                                        [499.96, 0x7FF, "00"], ["x"]]})
    assert r.status_code == 200 and r.get_json()["tramas"] == 2
    c = client.get("/api/salpicadero").get_json()["campos"]
    assert c["speed"]["v"] == 50.1 and c["speed"]["src"] == "can" and c["rpm"]["v"] == 1000


def test_already_named_fields_from_any_source(client, monkeypatch):
    monkeypatch.setattr(sp, "FUSION", Fusion())
    monkeypatch.setitem(sp._cache, "fetched", 1e18)
    assert _post(client, "prexpilot", {"campos": {"calPct": 100, "planValid": True, "bad name!": 1,
                                                  "obj": {"x": 1}}}).get_json()["campos"] == 2
    c = client.get("/api/salpicadero").get_json()["campos"]
    assert c["calPct"]["v"] == 100 and "obj" not in c


def test_bad_batches_are_refused(client):
    assert _post(client, "Bad-Name", {"campos": {}}).status_code == 400
    assert _post(client, "tessie", {"tramas": []}).status_code == 400      # Tessie is read here, not sent frames
    assert _post(client, "can", {"tramas": [[0, 1, "00"]] * (sp.MAX_TRAMAS + 1)}).status_code == 400
    assert _post(client, "can", {}).status_code == 400


def test_sending_needs_login(monkeypatch):
    from app.main import app as flask_app
    r = flask_app.test_client().post("/api/salpicadero/fuente/can", json={"tramas": []}, headers={"Origin": "http://localhost"})
    assert r.status_code in (302, 401)


def test_scan_my_tesla_log_export():
    from app.prex_salpicadero_fuentes import SmtCsv
    head = ["Time", "Speed", "R motor RPM", "BMS SOC UI", "DC-DC output voltage", "Cell temp min", "Cell temp max"] + \
           [f"Cell {k:2d} temp" for k in range(1, 33)]
    s = SmtCsv(head)
    t, f = s.fila(["600000", "99.3", "7432", "", "13.1", "", ""] + [""] * 32)
    assert t == 600.0 and f == {"speed": 99.3, "rpm": 7432, "v12": 13.1}
    t, f = s.fila(["600140", "", "", "88.2", "", "32.0", "33.0"] + ["32.0", "33.0"] + [""] * 30)
    assert f["batt"] == 88.2 and (f["modMin"], f["modMax"]) == (32.0, 33.0)
    assert f["cells"][0] == 32.5 and f["cells"][1] is None   # module 1 from sensors 1 and 2; the rest still unknown


def test_slow_fields_of_a_fast_source_keep_longer():
    clock = [100.0]
    fu = Fusion(now=lambda: clock[0])
    fu.entrada("smt", {"cells": [30.0] * 16, "speed": 50.0}, 100.0)
    clock[0] += 20
    c = fu.foto()["campos"]
    assert "cells" in c and "speed" not in c   # module temperatures come every ~30 s; speed many times a second


def _enviador(fallar=lambda body: False):
    import importlib.util, pathlib
    spec = importlib.util.spec_from_file_location("enviar_salpicadero", pathlib.Path(__file__).parents[1] / "tools" / "enviar_salpicadero.py")
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    enviados, clock = [], [0.0]

    def post(url, token, body):
        if fallar(body):
            raise OSError("sin cobertura")
        enviados.append(body["campos"])
    return m, m.Enviador("http://x", "t", post=post, reloj=lambda: clock[0]), enviados, clock


def test_sender_posts_values_changes_only_and_everything_each_second():
    m, e, enviados, clock = _enviador()
    e.poner({"speed": 50.0, "rpm": 3000, "lo": False}, 100.0)
    e.una_vez()                                   # first: everything
    e.poner({"speed": 51.0, "rpm": 3000}, 100.1)
    clock[0] += 0.25
    e.una_vez()                                   # then only what changed
    clock[0] += 0.25
    assert e.una_vez() is None                    # nothing new: nothing sent
    clock[0] += 0.6
    e.una_vez()                                   # a second after the last full one: everything again
    assert enviados == [{"speed": 50.0, "rpm": 3000, "lo": False}, {"speed": 51.0},
                        {"speed": 51.0, "rpm": 3000, "lo": False}]


def test_sender_never_queues_old_values_when_the_network_stalls():
    caido = [True]
    m, e, enviados, clock = _enviador(fallar=lambda body: caido[0])
    for k in range(50):                           # 50 updates while there is no coverage
        e.poner({"speed": float(k)}, 100 + k)
        e.una_vez()
        clock[0] += 0.25
    caido[0] = False
    e.poner({"rpm": 1}, 200)
    e.una_vez()                                   # back: one request with the newest of everything
    assert enviados == [{"speed": 49.0, "rpm": 1}] and e.errores == 50


def test_light_poll_leaves_out_the_old_tessie_block(client, monkeypatch):
    monkeypatch.setattr(sp, "FUSION", Fusion())
    monkeypatch.setitem(sp._cache, "fetched", 1e18)
    assert "tessie" not in client.get("/api/salpicadero?ligero=1").get_json()
    assert "tessie" in client.get("/api/salpicadero").get_json()


def test_obdlink_body_from_the_app(client, monkeypatch):
    """The exact body the phone app builds (ObdLinkTest.bodyIsWhatPrexTakes) is decoded as the «smt» source."""
    monkeypatch.setattr(sp, "FUSION", Fusion())
    monkeypatch.setitem(sp._DECOD, "smt", Traccion())
    monkeypatch.setitem(sp._cache, "fetched", 1e18)
    body = '{"ahora":1794300000.500,"tramas":[[1794300000.250,770,"002C030000000000"]]}'
    r = client.post("/api/salpicadero/fuente/smt", data=body, content_type="application/json", headers={"Origin": "http://localhost"})
    assert r.status_code == 200 and r.get_json()["tramas"] == 1
    esperado = Traccion().feed(1.0, 0x302, bytes.fromhex("002C030000000000"))["batt"]
    c = client.get("/api/salpicadero").get_json()["campos"]
    assert c["batt"]["v"] == esperado and c["batt"]["src"] == "smt"


def test_phone_obdlink_state_is_logged_on_change(client, monkeypatch, caplog):
    import logging
    monkeypatch.setattr(sp, "FUSION", Fusion())
    monkeypatch.setattr(sp, "_ultimo_estado", {})
    body = {"campos": {"obdEstado": "OBDLink: el OBDLink no admite filtros (STFAP 102,7FF)"}}
    with caplog.at_level(logging.INFO):
        for _ in range(3):
            assert _post(client, "obd", body).status_code == 200
    assert sum("no admite filtros" in r.getMessage() for r in caplog.records) == 1


def test_obd_without_0x222_says_nothing_about_charging():
    """An ELM327 by turns missed 0x222 and «not charging» hid Tessie's «charging» at a Supercharger."""
    from app.prex_salpicadero_fuentes import Traccion
    tr = Traccion()
    assert tr.feed(1.0, 0x28C, bytes.fromhex("0001000000000000")) == {}
    tr.feed(1.1, 0x222, bytes.fromhex("401f000000000000"))   # 8000 W
    assert tr.feed(1.2, 0x28C, bytes.fromhex("0001000000000000")) == {"charging": True, "chargeKw": 8.0}


def test_powertrain_0x106_gives_rpm_and_torque_like_the_chassis_0x108():
    """The OBD bus carries DI_torque1 as 0x106 with the chassis 0x108 layout (BogGyver's powertrain DBC)."""
    from app.prex_salpicadero_fuentes import Chasis, Traccion
    data = bytes.fromhex("0000900198200000")   # torque raw 0x190 = 400 -> 100 Nm, rpm 0x2098 = 8344
    tr = Traccion().feed(1.0, 0x106, data)
    ch = Chasis().feed(1.0, 0x108, data)
    assert tr["rpm"] == 8344 and tr["torque"] == 100
    assert ch.get("rpm") == tr["rpm"] and ch.get("torque") == tr["torque"]
    neg = Traccion().feed(1.0, 0x106, bytes.fromhex("0000F01F38FF0000"))   # -16 raw -> -4 Nm, rpm -200
    assert neg["rpm"] == -200 and neg["torque"] == -4


def test_a_stale_field_keeps_its_own_time_and_expires(client, monkeypatch):
    """The full resend carried every field with the newest frame's time, so an rpm that stopped coming looked
    current while other frames kept arriving. Now each field travels with its own time."""
    import time as _t
    bodies = []
    m, e, _, clock = _enviador()
    e.post = lambda url, token, body: bodies.append(body)
    now = _t.time()
    e.poner({"rpm": 2000}, now - 10)              # rpm last measured 10 s ago
    e.poner({"speed": 50.0}, now)                 # speed fresh
    e.una_vez()
    assert bodies[-1]["tiempos"] == {"rpm": now - 10, "speed": now}
    monkeypatch.setattr(sp, "FUSION", Fusion())
    r = client.post("/api/salpicadero/fuente/can", json=bodies[-1], headers={"Origin": "http://localhost"})
    assert r.status_code == 200
    foto = sp.FUSION.foto()["campos"]
    assert "speed" in foto and "rpm" not in foto      # CAN values last 3 s: the 10 s old rpm is not shown


def test_guardian_findings_become_panel4_zones():
    """Guardian's amber/red findings drawn on panel 4; green is not shown, wheels map to their zone. Levels exactly
    as Guardian writes them («ámbar»): the test used «amarillo» and hid that amber never showed."""
    snap = {"diagnostic": {"hallazgos": [
        {"nivel": "rojo", "regla": "hv_temperature_spread", "hecho_observado": "Diferencia entre módulos 6 °C"},
        {"nivel": "ámbar", "regla": "tire_pressure", "evidencia": {"rueda": "rr"}, "hecho_observado": "Rueda 2,4 bar"},
        {"nivel": "verde", "regla": "range_trend", "hecho_observado": "Autonomía estable"}]}}
    inc = sp.guardian_incidencias(now=lambda: 0.0, snapshot=snap, incidents=[{"hecho": "Golpe en la llanta"}])
    assert [(i["nivel"], i["zonas"]) for i in inc] == [("crit", []), ("crit", ["pack"]), ("warn", ["rueda_td"])]
    assert inc[1]["texto"] == "DIFERENCIA ENTRE MÓDULOS 6 °C"


def test_guardian_detail_for_a_tap():
    """Tapping an amber zone explains why. Text cut at a word; the detail uses Guardian's own inference, last
    session and recommended action."""
    f = {"nivel": "ámbar", "regla": "charge_transfer_outlier",
         "hecho_observado": "4 sesiones atípicas de transferencia energética frente a cargas del mismo tipo, con un texto largo que no cabe entero en el panel",
         "inferencia": "La relación entre energía añadida y usada fue baja.", "acción_recomendada": "Comparar otra carga.",
         "evidencia": {"sesiones_atípicas": 4, "comparables": 42, "eficiencia_típica": 98.73,
                       "última_atípica": {"started_at": 1793886408, "duration_seconds": 143, "energy_added_kwh": 0.11,
                                          "energy_used_kwh": 0.17, "transfer_efficiency_percent": 64.71}}}
    inc = sp.guardian_incidencias(now=lambda: 0.0, snapshot={"diagnostic": {"hallazgos": [f]}}, incidents=[])
    t = inc[0]["texto"]
    assert len(t) <= 111 and t.endswith("…") and "DEL MISMO TIPO" in t and not t[:-1].endswith(" CA")
    d = inc[0]["detalle"]
    assert d["por_que"].startswith("La relación") and d["que_hacer"] == "Comparar otra carga."
    assert d["cuantas"] == "4 de 42 sesiones comparables"
    assert "2 min" in d["ultima"] and "0,11 kWh de 0,17 kWh (65 %)" in d["ultima"] and "99 %" in d["ultima"]
    # Missing figures: no invented sentence, the rest still there.
    f["evidencia"] = {}
    d = sp.guardian_incidencias(now=lambda: 0.0, snapshot={"diagnostic": {"hallazgos": [f]}}, incidents=[])[0]["detalle"]
    assert "ultima" not in d and "cuantas" not in d and d["por_que"]


def test_cell_voltages_last_like_min_and_max():
    """The 96 cells vanished between the ELM327's turns (3 s) while min/max stayed (120 s)."""
    from app.prex_salpicadero_fusion import CADUCIDAD_CAMPO
    assert CADUCIDAD_CAMPO["cellsV"] == CADUCIDAD_CAMPO["cellVMin"] == CADUCIDAD_CAMPO["cellVMax"]


def test_cinturones_sdm1():
    """0x201 SDM1 byte 0 as real trips sent it: 0x10 driver only, 0x14 both, 0x04 passenger only, 0x00 none."""
    from app.prex_salpicadero_fuentes import Chasis
    c = Chasis()
    assert 0x201 in c.ids
    assert c.feed(0, 0x201, bytes.fromhex("10000012ff")) == {"beltDriver": True, "beltPassenger": False}
    assert c.feed(0, 0x201, bytes.fromhex("1400000000")) == {"beltDriver": True, "beltPassenger": True}
    assert c.feed(0, 0x201, bytes.fromhex("0400000000")) == {"beltDriver": False, "beltPassenger": True}
    assert c.feed(0, 0x201, bytes.fromhex("3c00000000")) == {}   # 3 = not available: nothing said


def test_crucero_fijado_y_estado():
    from app.prex_salpicadero_fuentes import Chasis
    # 09, coche de referencia acelerando a 115 con el crucero a 95 (trama real): la fijada es 48|8
    f = Chasis().feed(0, 0x368, bytes.fromhex("84287cb473805f86")) or {}
    assert f["cruise"] is True and f["cruiseState"] == 2 and f["cruiseSet"] == 95
    assert round(f["speedShown"]) == 115
    # 10:54:03 crucero en espera con 88 recordado, a 90
    f = Chasis().feed(0, 0x368, bytes.fromhex("841888b35bb05892")) or {}
    assert f["cruise"] is False and f["cruiseState"] == 1 and f["cruiseSet"] == 88
