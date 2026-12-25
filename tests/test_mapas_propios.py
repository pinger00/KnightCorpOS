"""Los mapas de la casa: lo escrito en .env manda; si no, el módulo de mapas de aquí o el de otro equipo."""
import pytest

from app import prex_mapas as m


@pytest.fixture(autouse=True)
def limpio(monkeypatch):
    m._visto.clear()
    for k in m.PUERTOS:
        monkeypatch.delenv(f"PREX_{k}_URL", raising=False)
    monkeypatch.setenv("PREX_MAPAS_AUTO", "true")
    yield
    m._visto.clear()


def test_lo_escrito_manda_y_no_pregunta(monkeypatch):
    monkeypatch.setenv("PREX_OSRM_URL", "http://mapas:18082/")
    monkeypatch.setattr(m, "_responde", lambda u: pytest.fail("no hacía falta preguntar"))
    assert m.propio("OSRM") == "http://mapas:18082"


def test_aqui_antes_que_en_otro_equipo(monkeypatch):
    monkeypatch.setattr(m, "_responde", lambda u: True)
    assert m.propio("OVERPASS") == "http://127.0.0.1:18081"
    m._visto.clear()
    monkeypatch.setattr(m, "_responde", lambda u: ":28081" in u)
    assert m.propio("OVERPASS") == "http://127.0.0.1:28081"


def test_sin_mapas_se_recuerda_cinco_minutos(monkeypatch):
    veces = []
    monkeypatch.setattr(m, "_responde", lambda u: veces.append(u) or False)
    assert [m.propio("NOMINATIM", now=t) for t in (10, 20, 300)] == ["", "", ""] and len(veces) == 2
    m.propio("NOMINATIM", now=400)
    assert len(veces) == 4


def test_se_puede_apagar(monkeypatch):
    monkeypatch.setenv("PREX_MAPAS_AUTO", "false")
    monkeypatch.setattr(m, "_responde", lambda u: True)
    assert m.propio("OSRM") == ""
