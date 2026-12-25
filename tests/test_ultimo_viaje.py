import datetime
import json

from app import prex_ultimo_viaje as uv


def _escribir(tmp_path, horas):
    f = tmp_path / "ultimo_viaje.json"
    gen = datetime.datetime(2026, 12, 11, 12, 0) - datetime.timedelta(hours=horas)
    f.write_text(json.dumps({"generado": gen.isoformat(), "frase": "Último viaje: 32 km.",
                             "salpicadero": ["nap 16 de 32 km", "11 TOMAS 0 AVISOS Y MAS TEXTO"]}))
    return f


def test_sin_informe(tmp_path):
    r = uv.get_last_trip(tmp_path / "no.json")
    assert "Todavía no hay" in r["frase"]
    assert uv.textos_salpicadero(tmp_path / "no.json") == []


def test_reciente_y_viejo(tmp_path):
    ahora = datetime.datetime(2026, 12, 11, 12, 0)
    f = _escribir(tmp_path, 2)
    assert uv.get_last_trip(f)["frase"] == "Último viaje: 32 km."
    assert uv.textos_salpicadero(f, ahora) == ["NAP 16 DE 32 KM", "11 TOMAS 0 AVISOS "]   # mayúsculas y ≤ 18
    assert uv.textos_salpicadero(_escribir(tmp_path, 40), ahora) == []


def test_herramienta_registrada():
    from app import prex_tessie_tools as t
    assert any("get_last_trip" in json.dumps(x) for x in t.REALTIME_TESSIE_TOOLS)
    assert "frase" in t._TOOL_HANDLERS["get_last_trip"]({})


def test_viaje_en_directo(tmp_path):
    v = uv.ViajeVivo(tmp_path / "vivo.json", now=lambda: 0)
    km = [0.0, 0.0]

    def paso(t, **c):
        if c.get("speed"):
            km[0] += c["speed"] / 3600
            if c.get("steerAuto", v._est.get("auto")):
                km[1] += c["speed"] / 3600
        v.trama(t, c, km[0], km[1])

    t = 1_800_000_000.0
    for i in range(60):                                   # 1 min a 100 km/h, NAP engancha a los 10 s
        paso(t + i, speed=100.0, steerAuto=i >= 10, brake=False, left=False, right=False)
    paso(t + 60, speed=100.0, steerAuto=False)            # toma con el volante
    paso(t + 61, speed=100.0, steerAuto=True)
    paso(t + 62, speed=100.0, brake=True)
    paso(t + 62.5, speed=100.0, steerAuto=False)          # toma con el freno pisado
    paso(t + 63, speed=100.0, brake=False)
    paso(t + 65, speed=100.0)
    f = v.foto()
    assert f["enganches"] == 2 and f["tomas"] == 2
    assert f["causas"] == {"volante u otra": 1, "freno": 1}
    assert 1.7 < f["km"] < 1.9 and 1.3 < f["km_nap"] < 1.5
    r = uv.get_last_trip(tmp_path / "no.json", v, t + 70)
    assert r["en_directo"] and r["frase"].startswith("Viaje en curso")
    assert uv.textos_salpicadero(tmp_path / "no.json", datetime.datetime.fromtimestamp(t + 70), v) == ["NAP 1 DE 2 KM", "2 TOMAS"]
    paso(t + 3600, speed=50.0, steerAuto=False)           # una hora después: viaje nuevo
    assert v.foto()["tomas"] == 0 and v.foto()["inicio"] == t + 3600
