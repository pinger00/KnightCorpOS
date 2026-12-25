"""Dictated destinations."""
from app import prex_places as p


def _streets(monkeypatch, names, towns=("Sant Boi de Llobregat", "Sant Feliu de Llobregat", "Cornellà de Llobregat")):
    monkeypatch.setattr(p, "town_street_names", lambda town: names if town == "Sant Boi de Llobregat" else [])
    monkeypatch.setattr(p, "nearby_town_names", lambda: list(towns))


def test_misheard_street_and_town_are_fixed_against_the_map(monkeypatch):
    _streets(monkeypatch, ["Carrer d'Eduard Dato", "Carrer de Jaume I", "Avinguda de Catalunya", "Carrer del Doctor Fleming"])
    assert p.fix_address("Carre Eduardo Drá 7, Samboide Llobrega") == ("Carrer d'Eduard Dato", "7", "Sant Boi de Llobregat")


def test_no_guess_when_nothing_is_clearly_closest(monkeypatch):
    _streets(monkeypatch, ["Carrer d'Eduard Dato", "Carrer d'Eduard Toda"])
    assert p.fix_address("calle Eduard Dota, Sant Boi de Llobregat") is None   # two equally close: ask, do not pick
    assert p.fix_address("Sant Boi de Llobregat") is None                       # not an address


def test_destination_is_read_back_and_not_sent(monkeypatch):
    _streets(monkeypatch, ["Carrer d'Eduard Dato"])
    sent = []
    monkeypatch.setattr(p, "_share_in_background", sent.append)
    monkeypatch.setattr(p, "_address_target", lambda *a: "41.34,2.04")
    monkeypatch.setattr(p, "saved_places", lambda: {})
    r = p.navigate_to_place("Carrer Eduardo Dato 7, Sant Boi de Llobregat")
    assert r["enviado"] is False and r["confirmar"]["valor"] == "41.34,2.04"
    assert "Carrer d'Eduard Dato 7, Sant Boi de Llobregat" in r["frase"] and "Di sí" in r["frase"]
    assert sent == []                                                          # nothing reaches the car before «sí»


def test_saved_place_goes_at_once(monkeypatch):
    sent = []
    monkeypatch.setattr(p, "_share_in_background", sent.append)
    monkeypatch.setattr(p, "saved_places", lambda: {"casa": {"nombre": "Casa", "destino": "41.4,1.9"}})
    assert p.navigate_to_place("a casa")["enviado"] is True and sent == ["41.4,1.9"]


def test_whisper_is_awaited_for_destinations():
    from app.prex_realtime import _wants_destination
    assert _wants_destination("Llévame a Sant Boi") and _wants_destination("carrer Eduard Dato 7")
    assert not _wants_destination("Bueno va para música") and not _wants_destination("qué tiempo hace")
