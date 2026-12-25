import io
import threading

import pytest

from app import prex_parakeet as pk
from app import prex_realtime as rt


@pytest.mark.parametrize("heard,fixed", [
    ("Hola Git", "Hola KITT"), ("Kaititi, ¿estás ahí?", "KITT, ¿estás ahí?"), ("Hola kar", "Hola KARR"),
    ("Trae el kit de herramientas", "Trae el kit de herramientas"),
    ("Expilot está en desarrollo", "PrexPilot está en desarrollo"), ("el On Mask de Tesla", "el Elon Musk de Tesla"),
    ("cuánto tardamos hasta San Boy", "cuánto tardamos hasta Sant Boi"), ("porque Samboy lo escribe fatal", "porque Sant Boi lo escribe fatal"),
    ("Carre Alejandro Drá, Samboide Llobrega", "Carre Alejandro Drá, Sant Boi de Llobregat"), ("has hablado con Kid", "has hablado con KITT"), ("el Tex Pilot funciona", "el PrexPilot funciona"), ("temperatura de Plex pilot", "temperatura de PrexPilot"),
])
def test_names_parakeet_cannot_know(heard, fixed):
    assert pk.fix_names(heard) == fixed


def whisper_says(monkeypatch, text, gate=None):
    monkeypatch.setattr(rt, "_ensure_faster_whisper", lambda: True)
    monkeypatch.setattr(rt, "_whisper_remote_ok", False)

    class Reply:
        ok = True; status_code = 200; content = b"{}"
        def json(self): return {"text": text, "speech_duration": 1.0, "avg_logprob": -0.3}

    def post(*a, **k):
        if gate:
            gate.wait(5)
        return Reply()
    monkeypatch.setattr(rt.requests, "post", post)


def ask(client, monkeypatch, parakeet):
    monkeypatch.setattr(pk, "enabled", lambda: True)
    monkeypatch.setattr(pk, "transcribe_checked", lambda content, language="es": (parakeet, pk.good_enough(parakeet)))
    r = client.post("/api/local-stt", data={"provider": "local", "language": "es",
                                            "file": (io.BytesIO(b"audio"), "voice.webm")})
    return r.status_code, (r.json or {}).get("text")


def test_parakeet_answers_without_waiting_for_whisper(client, monkeypatch):
    gate = threading.Event()   # Whisper does not answer until the test lets it
    whisper_says(monkeypatch, "explicaré algo a Laura", gate)
    try:
        assert ask(client, monkeypatch, "Explícale algo a Laura") == (200, "Explícale algo a Laura")
    finally:
        gate.set()


@pytest.mark.parametrize("text,good", [
    ("No necesitamos nada, nos vamos hacia trabajo.", True), ("Ambar porque", False),
    ("No es importante y", False), ("salta igual que hacías tú en la", False), ("No.", False),
    ("We have that.", False), ("And out again.", False), ("Pon What is love de Haddaway", True),
    ("That's the same.", False), ("Palace for", False), ("Alright, easy.", False), ("Abre el maletero.", True),
    ("Siguiente canción", True), ("Ya he dicho que has hablado tú", True)])
def test_cut_sentences_wait_for_whisper(text, good):
    assert pk.good_enough(text) is good


@pytest.mark.parametrize("parakeet", ["", "No."])
def test_whisper_decides_when_parakeet_heard_too_little(client, monkeypatch, parakeet):
    whisper_says(monkeypatch, "¿Se está llamando? No. ¿No?")
    assert ask(client, monkeypatch, parakeet) == (200, "¿Se está llamando? No. ¿No?")


def test_catalan_goes_to_whisper_only(client, monkeypatch):
    whisper_says(monkeypatch, "Bon dia, com estàs?")
    monkeypatch.setattr(pk, "transcribe_checked", lambda content, language="es": pytest.fail("Parakeet no sabe catalán"))
    r = client.post("/api/local-stt", data={"provider": "local", "language": "ca",
                                            "file": (io.BytesIO(b"audio"), "voice.webm")})
    assert r.json["text"] == "Bon dia, com estàs?"


def test_second_pass_on_the_voice_alone(monkeypatch):
    """A soft «¿Estás ahí?» after a second of silence came back empty; the voice alone, louder, is heard."""
    import numpy as np
    from app import prex_parakeet as pk
    audio = np.concatenate([np.zeros(16000), 0.05 * np.sin(np.arange(12000) / 5), np.zeros(4000)]).astype(np.float32)
    heard = []

    def decode(a):
        heard.append(len(a))
        return "" if len(heard) == 1 else "¿Estás ahí?"
    monkeypatch.setattr(pk, "_decode", decode)
    monkeypatch.setattr("faster_whisper.audio.decode_audio", lambda *a, **k: audio)
    assert pk.transcribe_checked(b"webm") == ("¿Estás ahí?", True)
    assert len(heard) == 2                # a second pass, on the voice alone


def test_short_answers_only_when_short(monkeypatch):
    from app import prex_parakeet as pk
    assert pk.short_answer("Sí.", 0.4) and pk.short_answer("No", 1.0)
    assert not pk.short_answer("No.", 3.5)          # «¿Se está llamando? No.»
    assert not pk.short_answer("Coche", 0.5)


def test_names_heard_wrong_11_12():
    from app import prex_parakeet as pk
    assert pk.fix_names("Hola Plex, ¿estás ahí?") == "Hola PREX, ¿estás ahí?"
    assert pk.fix_names("¿Sigues ahí, Brex?") == "¿Sigues ahí, PREX?"
    assert pk.fix_names("piensa que TrexPylote eres tú") == "piensa que PrexPilot eres tú"
    assert pk.fix_names("un complejo plexiglás") == "un complejo plexiglás"


def test_english_is_not_filtered_as_foreign():
    """In English the anti-English filter of the Spanish rules must not send everything to Whisper."""
    assert pk.good_enough("Open the trunk, please.", "en") is True
    assert pk.good_enough("We have that.") is False             # still distrusted in Spanish
    assert pk.good_enough("Set the charge limit to", "en") is False
