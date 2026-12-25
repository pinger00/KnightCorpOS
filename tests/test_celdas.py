from app.prex_celdas import CADA_S, Celdas

V = [3.8] * 95 + [3.79]


def _c():
    t, g = [1e9], []
    return Celdas(guardar=lambda m, x: g.append((m, x)), now=lambda: t[0]), t, g


def _pasa(c, t, n, campos, tiempos=True, paso=5):
    for _ in range(n):
        t[0] += paso
        c.dato(t[0], campos, [t[0] - 20] * 96 if tiempos else None)


def test_solo_en_reposo_y_con_todas_las_celdas_de_ese_rato():
    c, t, g = _c()
    _pasa(c, t, 20, {"cellsV": V, "speed": 50.0}); assert g == []
    _pasa(c, t, 50, {"cellsV": V, "speed": 0.0, "batt": 55.0}); assert g == []       # 250 s quieto: aún no
    _pasa(c, t, 15, {"cellsV": V, "speed": 0.0}); assert len(g) == 1
    m = g[0][0]; assert m["soc"] == 55.0 and m["rest_s"] >= 300 and len(m["v"]) == 96 and not m["tras_parada_larga"]
    _pasa(c, t, 100, {"cellsV": V, "speed": 0.0}); assert len(g) == 1                # una cada 20 min
    _pasa(c, t, CADA_S // 5, {"cellsV": V, "speed": 0.0}); assert len(g) == 2


def test_cargando_con_potencia_o_celdas_viejas_no_cuenta():
    for campos in ({"charging": True}, {"power": 12.0}):
        c, t, g = _c(); _pasa(c, t, 100, {"cellsV": V, **campos}); assert g == []
    c, t, g = _c()
    for _ in range(100):
        t[0] += 5; c.dato(t[0], {"cellsV": V, "speed": 0.0}, [1e9 - 900] * 96)
    assert g == []
    c, t, g = _c(); _pasa(c, t, 100, {"cellsV": [None] + V[1:], "speed": 0.0}); assert g == []


def test_por_la_manana_basta_medio_minuto_y_vale_otra_bateria():
    c, t, g = _c(); _pasa(c, t, 2, {"speed": 0.0}); t[0] += 8 * 3600
    _pasa(c, t, 9, {"cellsV": [3.7] * 84 + [None] * 12, "speed": 0.0}, tiempos=False)
    assert len(g) == 1 and len(g[0][0]["v"]) == 84 and g[0][0]["tras_parada_larga"]


def test_tramas_reenviadas_viejas_se_ignoran():
    c, t, g = _c(); t[0] += 1000
    for k in range(60):
        c.dato(1e9 + k * 5, {"cellsV": V, "speed": 0.0}, None)
    assert g == []


def test_llega_desde_las_tramas_del_obd(monkeypatch):
    from app import prex_salpicadero as s
    t, g = [2e9], []
    monkeypatch.setattr(s, "CELDAS", Celdas(guardar=lambda m, x: g.append(m), now=lambda: t[0])); monkeypatch.setitem(s._DECOD, "smt", s.Traccion())
    for ronda in range(12):
        tr = []
        for grupo in range(24):
            t[0] += 1.5; x = round(3.8 / 0.000305); v = x | x << 14 | x << 28 | x << 42
            tr.append([t[0], 0x6F2, (bytes([grupo]) + v.to_bytes(7, "little")).hex()])
        s.recibir("smt", {"tramas": tr}, now=lambda: t[0])
    assert g and abs(g[0]["v"][95] - 3.8) < 0.001


def test_sin_obd_el_gps_dice_que_se_mueve():
    c, t, g = _c(); _pasa(c, t, 70, {"cellsV": V, "gpsSpeed": 60.0}); assert g == []
    c, t, g = _c(); _pasa(c, t, 70, {"cellsV": V, "gpsSpeed": 2.0}); assert len(g) == 1


def test_supercharger_que_el_obd_no_ve_se_nota_en_el_porcentaje():
    c, t, g = _c(); soc = 40.0
    for i in range(400):                       # 5 kW, el final de una carga: +0,1 % por minuto
        if i % 12 == 0:
            soc = round(soc + 0.1, 1); _pasa(c, t, 1, {"batt": soc})
        _pasa(c, t, 1, {"cellsV": V, "speed": 0.0})
    assert g == []
    _pasa(c, t, 300, {"cellsV": V, "speed": 0.0, "batt": soc}); assert g == []       # 25 min tras cargar: aún no
    _pasa(c, t, 80, {"cellsV": V, "speed": 0.0, "batt": soc}); assert len(g) == 1
