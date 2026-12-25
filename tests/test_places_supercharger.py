from app import prex_places as places


def test_supercharger_named_after_town_comes_first(monkeypatch):
    # «supercargadores» crashed with NameError (unicodedata not imported) on every Tesla search.
    monkeypatch.setattr(places, '_request', lambda *a, **k: {'latitude': 41.47, 'longitude': 2.08})
    found = [{'nombre': "Tesla Supercharger L'Illa Diagonal", 'distancia_km': 9.0},
             {'nombre': 'Tesla Supercharger Sant Cugat', 'distancia_km': 12.0}]
    monkeypatch.setattr(places, 'tesla_superchargers', lambda lat, lon: list(found))
    monkeypatch.setattr(places, 'with_road', lambda lat, lon, sites: sites)
    result = places._search_places('el supercharger de Sant Cugat')
    assert result['sitios'][0]['nombre'] == 'Tesla Supercharger Sant Cugat'
    assert result['frase'].startswith('Supercargadores Tesla: Tesla Supercharger Sant Cugat')
