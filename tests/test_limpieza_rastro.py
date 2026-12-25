"""Limpieza 7: los extras opcionales que fallan dejan rastro y siguen sin ellos."""
import logging


def test_opiniones_sin_pueblo_sigue(monkeypatch, caplog):
    from app import prex_places
    monkeypatch.setattr(prex_places, "_request", lambda *a, **k: (_ for _ in ()).throw(RuntimeError("sin coche")))
    vistas = []
    monkeypatch.setattr(prex_places, "search_web", lambda q: vistas.append(q) or {"resultados": []})
    with caplog.at_level(logging.DEBUG):
        prex_places.place_reviews("Bar Pepe")
    assert vistas == ["Bar Pepe opiniones"]
    assert any("sin pueblo actual" in r.getMessage() for r in caplog.records)


def test_trafico_sin_posicion_sigue(monkeypatch):
    from app import prex_trafico, prex_salpicadero, prex_commands
    class Rota:
        def foto(self):
            raise RuntimeError("sin fusión")
    monkeypatch.setattr(prex_salpicadero, "FUSION", Rota())
    monkeypatch.setattr(prex_trafico, "_route", {})
    monkeypatch.setattr(prex_commands, "_request", lambda *a, **k: (_ for _ in ()).throw(RuntimeError("sin red")))
    assert prex_trafico.car_position() is None
