"""La zona la elige cada casa: fuera de Cataluña no se usan sus fuentes ni se inventa lo que no hay."""
import importlib

import pytest

from app import prex_avisos_ruta, prex_casa, prex_iniciativas, prex_trafico, prex_zona


@pytest.fixture
def zona(monkeypatch):
    def poner(datos):
        monkeypatch.setitem(prex_casa.CASA, "zona", prex_casa._zona(datos))
        importlib.reload(prex_zona)
    yield poner
    monkeypatch.undo()
    importlib.reload(prex_zona)


def test_cataluna_como_siempre(zona):
    zona({"id": "cataluna", "pais": "es", "iso": ["ES-CT"], "nombre": "Cataluña"})
    assert prex_zona.CATALUNA and prex_zona.paises() == "es" and prex_zona.paises(direccion=True) == "es,ad"


def test_italia(zona, monkeypatch, tmp_path):
    zona({"id": "nord-ovest", "pais": "it", "iso": ["IT-25", "IT-21", 'x"];out;'], "nombre": "Norte de Italia"})
    assert not prex_zona.CATALUNA and prex_zona.paises(direccion=True) == "it"
    assert prex_zona.areas_overpass() == '(area["ISO3166-2"="IT-25"];area["ISO3166-2"="IT-21"];)->.c;'
    monkeypatch.setattr(prex_avisos_ruta, "DATA", tmp_path)
    monkeypatch.setattr(prex_avisos_ruta.requests, "get", lambda *a, **k: pytest.fail("no toca la fuente catalana"))
    monkeypatch.setattr("app.prex_places._overpass", lambda q, t, mirrors=True: [
        {"type": "node", "id": 1, "lat": 45.0, "lon": 9.0, "tags": {"maxspeed": "90", "ref": "SS36"}},
        {"type": "node", "id": 2, "lat": 45.1, "lon": 9.1}])
    assert prex_avisos_ruta.fixed_radars() == [
        {"via": "SS36", "limite": 90, "lat": 45.0, "lon": 9.0, "tipo": "fijo"},
        {"via": "", "limite": None, "lat": 45.1, "lon": 9.1, "tipo": "fijo"}]
    assert prex_trafico.incidents() == []
    assert "Norte de Italia" in prex_trafico.get_traffic(carretera="A4")["frase"]
    monkeypatch.setattr(prex_iniciativas, "_guardar", lambda *a: None)
    monkeypatch.setattr(prex_iniciativas, "_agenda", lambda *a, **k: pytest.fail("la agenda es de Cataluña"))
    assert prex_iniciativas.actualizar_fiestas() == []


def test_sin_zona_no_se_supone_nada(zona):
    zona({})
    assert prex_zona.paises() is None and prex_zona.areas_overpass() == "" and prex_avisos_ruta.fixed_radars() == []


def test_sin_mapas_propios_se_pregunta_poco(monkeypatch):
    preguntas = []
    monkeypatch.setattr("app.prex_places._overpass", lambda q, t, mirrors=True: preguntas.append(q) or [])
    def recorrido():
        preguntas.clear(); prex_avisos_ruta._limit_cache.update(at=0.0, pos=None, value=None)
        for s in range(0, 60):   # un minuto a unos 100 km/h
            prex_avisos_ruta.road_limit(41.0 + s * 0.00025, 2.0, 0.0, now=100.0 + s)
        return len(preguntas)
    monkeypatch.setenv("PREX_OVERPASS_URL", "")
    publicas = recorrido()
    monkeypatch.setenv("PREX_OVERPASS_URL", "http://mapas:18081")
    assert publicas <= 8 < recorrido()
