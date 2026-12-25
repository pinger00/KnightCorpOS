"""The speech models load from disk without asking the internet, and are downloaded only if they are missing."""
import importlib
import sys
import types

import pytest


def test_whisper_uses_the_disk_first(monkeypatch):
    from app import faster_whisper_server as fws
    fws = importlib.reload(fws)
    calls = []
    monkeypatch.setattr(fws, "WhisperModel", lambda size, **k: calls.append(k.get("local_files_only", False)) or "model")
    assert fws.get_model() == "model"
    assert calls == [True]


def test_whisper_downloads_when_it_is_missing(monkeypatch):
    from app import faster_whisper_server as fws
    fws = importlib.reload(fws)
    calls = []

    def load(size, **k):
        calls.append(k.get("local_files_only", False))
        if calls[-1]:
            raise FileNotFoundError("not on disk")
        return "model"

    monkeypatch.setattr(fws, "WhisperModel", load)
    assert fws.get_model() == "model"
    assert calls == [True, False]


@pytest.fixture
def voice(monkeypatch):
    server = pytest.importorskip("tts.server")
    monkeypatch.setattr(server, "model", None)

    def install(load):
        fake = types.ModuleType("voxcpm")
        fake.VoxCPM = type("VoxCPM", (), {"from_pretrained": staticmethod(load)})
        monkeypatch.setitem(sys.modules, "voxcpm", fake)
        return server
    return install


def test_voice_uses_the_disk_first(voice):
    calls = []
    server = voice(lambda name, **k: calls.append((name, k.get("local_files_only", False))) or "model")
    assert server.load_model() == "model"
    assert [local for _, local in calls] == [True]


def test_voice_downloads_when_missing_but_not_when_the_gpu_is_full(voice):
    calls = []

    def missing(name, **k):
        calls.append(k.get("local_files_only", False))
        if calls[-1]:
            raise OSError("not on disk")
        return "model"

    assert voice(missing).load_model() == "model"
    assert calls == [True, False]


def test_a_full_gpu_is_reported_at_once(voice):
    calls = []

    def full(name, **k):
        calls.append(1)
        raise RuntimeError("CUDA out of memory")

    with pytest.raises(RuntimeError):
        voice(full).load_model()
    assert calls == [1]
