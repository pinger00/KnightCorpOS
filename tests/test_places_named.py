"""On the way to Madrid: place searches that name where they are must not be steered to the car's town."""
from app import prex_places as pp

ZARAGOZA = {"latitude": 41.65, "longitude": -0.88, "address": "Calle X 1, 50001 Zaragoza, Aragón"}


def _web(monkeypatch):
    asked = []
    monkeypatch.setattr(pp, "external_allowed", lambda: True)
    monkeypatch.setattr(pp, "_mark_external", lambda: None)
    monkeypatch.setattr(pp, "search_web", lambda q: (asked.append(q), {"resultados": [{"titulo": "t", "resumen": "x", "url": "u"}]})[1])
    return asked


def test_named_city_is_not_replaced_by_the_cars_town(monkeypatch):
    asked = _web(monkeypatch)
    r = pp._web_last_resort("cosas que visitar en Madrid", ZARAGOZA)
    assert "zaragoza" not in asked[0].lower() and "madrid" in asked[0].lower()
    assert "Zaragoza" not in r["frase"]


def test_near_a_named_landmark_counts_as_named():
    assert pp._names_place("museos y centros culturales cerca del Hospital Carlos III")
    assert pp._names_place("cosas que visitar en Madrid")
    assert not pp._names_place("una farmacia cerca")


def test_unnamed_search_still_uses_the_cars_town(monkeypatch):
    asked = _web(monkeypatch)
    pp._web_last_resort("lavadero de coches", ZARAGOZA)
    assert "zaragoza" in asked[0].lower()
