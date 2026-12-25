"""Crucero adaptativo de PrexPilot por voz. Solo mira."""
import pytest

from app.prex_realtime import _direct_voicebox_button, _prexpilot_cruise


@pytest.mark.parametrize("text,on", [
    ("Activa el crucero adaptativo", True), ("activa crucero adaptativo.", True), ("PREX, pon el crucero adaptativo", True),
    ("Activa el control de crucero adaptativo", True), ("Crucero adaptativo", True),
    ("Desactiva el crucero adaptativo", False), ("Quita el crucero adaptativo", False), ("para el crucero adaptativo", False),
    ("apaga el control de crucero adaptativo", False), ("cancela el crucero adaptativo", False),
])
def test_orden(text, on):
    assert _prexpilot_cruise(text) is on


@pytest.mark.parametrize("text", [
    "¿Podremos activar el crucero adaptativo?", "no actives el crucero adaptativo", "activa crucero automático", "pon crucero normal",
    "activa ACC", "el crucero adaptativo de los Mercedes va muy bien", "activa el crucero", "¿qué tal el crucero adaptativo?",
])
def test_no_es_orden(text):
    assert _prexpilot_cruise(text) is None


def test_acc_sigue_siendo_el_boton():
    assert _direct_voicebox_button("activa ACC") == "acc"


@pytest.mark.parametrize("text,action", [("Activa el crucero adaptativo", "cruise_on"), ("Desactiva el crucero adaptativo", "cruise_off")])
def test_ruta_sin_llm(client, monkeypatch, text, action):
    from app import prex_realtime
    monkeypatch.setattr(prex_realtime, "_lmstudio_completion", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no debe usar el LLM")))
    r = client.post('/api/lmstudio/chat', json={'text': text, 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "prexpilot", "action": action}]
