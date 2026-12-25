"""Contador de km con PrexPilot dirigiendo (EPAS en EAC_ACTIVE) para el selector AUTO del salpicadero."""
import json

from app.prex_salpicadero import ContadorAuto
from app.prex_salpicadero_fuentes import Chasis


def _vel(kmh):   # ESP_B 0x155: ESP_vehicleSpeed Motorola, start 47, 16 bits, x0.01
    raw = round(kmh / 0.00999999978)
    d = bytearray(8); d[5] = raw >> 8; d[6] = raw & 0xFF
    return bytes(d)


def _eac(estado):   # EPAS_sysStatus 0x370: EPAS_eacStatus Motorola, start 55, 3 bits
    d = bytearray(8); d[6] = (estado & 7) << 5
    return bytes(d)


def test_chasis_cuenta_solo_con_la_epas_dirigiendo():
    c = Chasis()
    c.feed(0.0, 0x370, _eac(1)); c.feed(0.0, 0x155, _vel(72)); c.feed(1.0, 0x155, _vel(72))
    assert c.km_auto == 0 and abs(c.km - 0.02) < 1e-3
    c.feed(1.0, 0x370, _eac(2)); c.feed(2.0, 0x155, _vel(72))
    assert abs(c.km_auto - 0.02) < 1e-3 and abs(c.km - 0.04) < 1e-3


def test_contador_persiste_y_parte_de_la_base(tmp_path):
    p = tmp_path / "km_auto.json"
    t = [1000.0]
    a = ContadorAuto(p, now=lambda: t[0])
    assert a.total == ContadorAuto.BASE_KM
    a.sumar(0.5); t[0] += 31; a.sumar(0.25)
    assert json.loads(p.read_text())["km"] == ContadorAuto.BASE_KM + 0.75
    assert ContadorAuto(p).total == ContadorAuto.BASE_KM + 0.75
    a.sumar(-1); a.sumar(5)   # nada negativo ni saltos imposibles
    assert a.total == ContadorAuto.BASE_KM + 0.75


def test_recupera_lo_que_no_llego_en_directo(tmp_path):
    import datetime
    p = tmp_path / "km_auto.json"
    t = [datetime.datetime(2026, 12, 23, 10).timestamp()]
    a = ContadorAuto(p, now=lambda: t[0])
    a.sumar(0.5); a.sumar(0.5)                       # llegó 1 km en directo
    assert abs(a.conciliar({"2026-12-23": 12.4}) - 11.4) < 1e-6
    assert a.conciliar({"2026-12-23": 12.4}) == 0    # el mismo informe otra vez no suma
    assert abs(a.total - (ContadorAuto.BASE_KM + 12.4)) < 1e-6
    a.sumar(0.6)                                     # sigue conduciendo ese día
    assert abs(a.conciliar({"2026-12-23": 15.0}) - 2.0) < 1e-6
    assert a.conciliar({"2026-12-23": 3.0}) == 0     # nunca resta
    b = ContadorAuto(p, now=lambda: t[0])            # y sobrevive a un reinicio
    assert abs(b.total - (ContadorAuto.BASE_KM + 15.0)) < 1e-3 and b.conciliar({"2026-12-23": 15.0}) == 0


def test_viaje_que_cruza_la_medianoche_cuenta_en_su_dia(tmp_path):
    import datetime
    ini = datetime.datetime(2026, 12, 23, 23, 40).timestamp()
    a = ContadorAuto(tmp_path / "k.json", now=lambda: ini + 1800)
    a.sumar(0.9, ini)
    assert a.dias == {"2026-12-23": 0.9}


def test_fichero_antiguo_sin_dias_no_suma_informes_pasados(tmp_path):
    p = tmp_path / "km_auto.json"; p.write_text('{"km": 415.9}')
    a = ContadorAuto(p)
    import datetime
    hoy = datetime.date.today().isoformat()
    assert a.conciliar({"2026-12-20": 42.1, hoy: 10.0}) == 0 and a.total == 415.9


def test_km_nap_por_dia(tmp_path):
    from app.prex_ultimo_viaje import km_nap_por_dia
    p = tmp_path / "u.json"
    assert km_nap_por_dia(p) == {}
    p.write_text('{"dias_nap": {"2026-12-22": 43.8, "x": null}}')
    assert km_nap_por_dia(p) == {"2026-12-22": 43.8}


def test_trip_es_el_del_viaje_y_no_desde_que_arranco_prex(tmp_path, monkeypatch):
    from app import prex_salpicadero as s, prex_ultimo_viaje as u
    vivo = u.ViajeVivo(tmp_path / "v.json"); monkeypatch.setattr(s, "VIVO", vivo)
    monkeypatch.setattr(s, "AUTO", ContadorAuto(tmp_path / "k.json"))
    t = [2e9]; monkeypatch.setattr(s, "FUSION", s.Fusion(now=lambda: t[0])); monkeypatch.setitem(s._DECOD, "can", s.Chasis())
    trama = (10000).to_bytes(2, "big").hex()         # 100 km/h en los bytes 5-6 de 0x155
    def rodar(n):
        for _ in range(n):
            t[0] += 1
            s.recibir("can", {"tramas": [[t[0], 0x155, "0000000000" + trama + "00"]]}, now=lambda: t[0])
        return s.FUSION.foto()["campos"]["km"]["v"]
    uno = rodar(361); assert 9.5 < uno < 10.5, uno
    t[0] += 3600                                      # una hora parado: viaje nuevo
    dos = rodar(37); assert 0.5 < dos < 1.5, dos
