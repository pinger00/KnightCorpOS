"""El inglés: una tabla para la página y el informe; en castellano no interviene."""
import importlib

from tessie_mcp import idioma, reports


def test_castellano_intacto(monkeypatch):
    monkeypatch.setenv("PREX_DEFAULT_LANGUAGE", "es")
    assert idioma.traduce("Hay algo que vigilar") == "Hay algo que vigilar"
    assert reports._number(1234.5, 1) == "1.234,5"


def test_ingles(monkeypatch):
    monkeypatch.setenv("PREX_DEFAULT_LANGUAGE", "en")
    assert idioma.traduce("Hay algo que vigilar") == "Something to watch"
    assert idioma.traduce("<b>Qué hacer:</b> Dejarlo una noche sin nada enchufado y comparar.") == "<b>What to do:</b> Leave it one night with nothing plugged in and compare."
    assert idioma.traduce("La celda 43 (módulo 8) es casi siempre la más baja, 12 mV por debajo del resto") == "Cell 43 (module 8) is almost always the lowest, 12 mV below the rest"
    assert reports._number(1234.5, 1) == "1,234.5"


def test_mismos_huecos():
    exactas, moldes = idioma._tabla()
    assert len(exactas) + len(moldes) > 900
    assert all(m.groups == b.count("{}") for m, b in moldes)
