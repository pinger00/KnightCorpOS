"""Fuzz the Whisper service: hostile uploads never crash it (no 500) and the shared key is enforced."""
import importlib
import io
import random

import pytest
from fastapi.testclient import TestClient


@pytest.fixture
def whisper(monkeypatch):
    monkeypatch.setenv("PREX_WHISPER_HOST", "100.64.0.9")
    monkeypatch.setenv("PREX_WHISPER_TOKEN", "k" * 32)
    from app import faster_whisper_server as fws
    fws = importlib.reload(fws)

    class Garbage:
        def transcribe(self, path, **options):
            data = open(path, "rb").read()
            if not data.startswith(b"RIFF"):
                raise RuntimeError("Invalid data found when processing input")  # like PyAV
            return iter(()), type("Info", (), {"language": "es", "duration": 0.0})()

    monkeypatch.setattr(fws, "get_model", lambda: Garbage())
    yield TestClient(fws.app)
    monkeypatch.delenv("PREX_WHISPER_HOST")
    importlib.reload(fws)


def test_key_is_required(whisper):
    files = {"file": ("a.webm", b"x" * 100, "audio/webm")}
    assert whisper.post("/transcribe", files=files).status_code == 401
    assert whisper.post("/transcribe", files=files, headers={"X-Prex-Token": "k" * 31}).status_code == 401
    assert whisper.get("/health").status_code == 200


def test_hostile_uploads_never_500(whisper):
    rng = random.Random("whisper-uploads")
    names = ["a.webm", "../../etc/passwd", "x" * 400, "a.webm/../b", "audio", ".hidden", "a.€xe", ""]
    for _ in range(200):
        payload = bytes(rng.randint(0, 255) for _ in range(rng.randint(0, 4096)))
        if rng.random() < 0.2:
            payload = b"RIFF" + payload
        response = whisper.post("/transcribe", headers={"X-Prex-Token": "k" * 32},
                                files={"file": (rng.choice(names), io.BytesIO(payload), "audio/webm")},
                                data={"language": rng.choice(["es", "ca", "zz", "", "../", "es" * 50]),
                                      "prompt": rng.choice(["", "PREX, KITT", "🙂" * 500])})
        assert response.status_code in (200, 400, 413, 422, 429), response.status_code


def test_unload_and_transcribe_cannot_deadlock(whisper, monkeypatch):
    """Unload and a first transcription must take the two locks in the same order."""
    import threading
    import time as _time
    from app import faster_whisper_server as fws
    fws = importlib.reload(fws)   # real get_model (takes _model_lock while loading)

    class SlowModel:
        def __init__(self, *a, **k):
            _time.sleep(0.05)     # loading takes a moment: widens the race window
        def transcribe(self, path, **options):
            return iter(()), type("Info", (), {"language": "es", "duration": 0.0})()

    monkeypatch.setattr(fws, "WhisperModel", SlowModel)
    whisper = TestClient(fws.app)
    fws._model = None
    results = []
    def transcribe():
        r = whisper.post("/transcribe", headers={"X-Prex-Token": "k" * 32},
                         files={"file": ("a.wav", b"RIFF" + b"\0" * 100, "audio/wav")})
        results.append(r.status_code)
    def unload():
        results.append(whisper.post("/unload", headers={"X-Prex-Token": "k" * 32}).status_code)
    threads = [threading.Thread(target=f) for f in (transcribe, unload, transcribe, unload) * 5]
    for t in threads: t.start()
    for t in threads: t.join(timeout=10)
    assert not any(t.is_alive() for t in threads), "deadlock"


def test_health_answers_during_a_long_transcription(whisper, monkeypatch):
    """A long phrase must not block /health (PREX polls it every minute to choose the laptop)."""
    import threading
    import time as _time
    from app import faster_whisper_server as fws

    class Slow:
        def transcribe(self, path, **options):
            _time.sleep(1.5)
            return iter(()), type("Info", (), {"language": "es", "duration": 0.0})()

    monkeypatch.setattr(fws, "get_model", lambda: Slow())
    worker = threading.Thread(target=lambda: whisper.post(
        "/transcribe", headers={"X-Prex-Token": "k" * 32}, files={"file": ("a.wav", b"RIFF" + b"\0" * 100, "audio/wav")}))
    worker.start()
    _time.sleep(0.2)
    start = _time.perf_counter()
    assert whisper.get("/health").status_code == 200
    assert _time.perf_counter() - start < 0.5
    worker.join(timeout=5)
