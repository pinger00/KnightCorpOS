"""Casos reales de los logs del coche."""
import pytest

from app import prex_realtime as rt
from app.prex_config import personality_story


@pytest.mark.parametrize("text, payload", [
    ("Prex, KITT, EGT, ACC, FUEL, MPI, SATCOM, Voicebox", {"avg_logprob": -0.45, "no_speech_prob": 0.57}),
    ("PORTA, " * 30, {"avg_logprob": -0.13}),
    ("PEDRO, " * 25, {"avg_logprob": -0.15}),
    ("y", {"avg_logprob": -2.23, "speech_duration": 26.8}),
    ("A la", {"avg_logprob": -2.19}),
])
def test_whisper_inventions_are_discarded(text, payload):
    assert rt._stt_hallucination_reason(text, payload)


@pytest.mark.parametrize("text, payload", [
    ("Para música.", {"avg_logprob": -1.178}),
    ("Hola", {"avg_logprob": -0.4}),
    ("Oye, pon música.", {"avg_logprob": -0.3}),
    ("Activa modo de persecución", {}),
    ("Prex, activa el modo KITT", {}),
])
def test_real_orders_are_kept(text, payload):
    assert rt._stt_hallucination_reason(text, payload) is None


@pytest.mark.parametrize("text, profile", [
    ("Pásame con PREX.", "prex"),
    ("Quiero hablar con PREX", "prex"),
    ("ponme a KITT", "kitt"),
    ("quiero saber de kitt", None),
    ("háblame de KITT", None),
])
def test_profile_requests(text, profile):
    assert rt._requested_profile(text) == profile


@pytest.mark.parametrize("text, button", [
    ("Autocross", "auto_cruise"),
    ("ACTIVA AUTOCRUS", "auto_cruise"),
    ("DIBA AUTOCRUSH", "auto_cruise"),
    ("Vuelve al modo normal", "normal_cruise"),
    ("cambia a normal", "normal_cruise"),
    ("Destino casa", None),
])
def test_cruise_aliases(text, button):
    assert rt._direct_voicebox_button(text) == button


@pytest.mark.parametrize("text, expected", [
    ("Soy Michael, soy Alex.", False),
    ("Sí, digo que ya sé quién es Michael, no hace falta que me explique su historia.", False),
    ("¿Quién es Michael?", True),
])
def test_michael_lore_only_when_asked(text, expected):
    assert bool(rt._kitt_memory_answer(text, "es")) is expected


@pytest.mark.parametrize("answer, expected", [
    ("Reproduciendo una selección musical para su disfrute.", True),
    ("Bajando el volumen ahora mismo para que no moleste a nadie.", True),
    ("Modo normal restaurado. Asegúrate de mantener el control del vehículo.", True),
    ("Acceso concedido al canal de comunicación.", True),
    ("Entendido, conductor. Iniciamos la ruta hacia su domicilio.", True),
    ("Estoy aquí, Alex. ¿Qué necesitas?", False),
    ("Tienes el ochenta y uno por ciento.", False),
])
def test_unperformed_action_claims(answer, expected):
    assert rt._claims_unperformed_action(answer) is expected


def test_kitt_knows_the_driver_is_not_michael():
    story = personality_story("kitt", "es", include_lore=False)
    assert "Alex" in story
    assert "Nunca llames Michael al conductor" in story
