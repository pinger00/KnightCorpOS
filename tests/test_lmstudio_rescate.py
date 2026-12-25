"""PREX brings its model back when LM Studio loses it (closed at night, PREX mute on the morning trip)."""
import subprocess

import pytest
import requests

from app import prex_lmstudio_rescate as r


class Run:
    def __init__(self, rc=0):
        self.calls, self.rc = [], rc

    def __call__(self, cmd, **kw):
        self.calls.append(cmd[1:3])
        return subprocess.CompletedProcess(cmd, self.rc, "", "")


@pytest.fixture
def entorno(monkeypatch, tmp_path):
    lms = tmp_path / "lms"
    lms.write_text("")
    monkeypatch.setenv("PREX_LMS_BIN", str(lms))
    monkeypatch.setenv("PREX_LMSTUDIO_MANAGED", "true")
    monkeypatch.setenv("LMSTUDIO_MODEL", "google/gemma-4-e4b")
    monkeypatch.setitem(r._ultimo, "t", None)
    monkeypatch.setattr(r.requests, "get", lambda *a, **k: type("R", (), {"raise_for_status": lambda s: None})())


def libre():
    return []


def test_loads_the_configured_model_once_a_minute(entorno):
    run, clock = Run(), [1000.0]
    assert r.rescatar("http://x", now=lambda: clock[0], run=run, gpu_libre=libre)
    assert run.calls == [["load", "google/gemma-4-e4b"]]
    clock[0] += 30
    assert not r.rescatar("http://x", now=lambda: clock[0], run=run, gpu_libre=libre)   # too soon: no load storm
    clock[0] += 31
    assert r.rescatar("http://x", now=lambda: clock[0], run=run, gpu_libre=libre)
    assert len(run.calls) == 2


def test_starts_the_server_when_lm_studio_is_down(entorno, monkeypatch):
    def caido(*a, **k):
        raise requests.ConnectionError()
    monkeypatch.setattr(r.requests, "get", caido)
    run = Run()
    assert r.rescatar("http://x", run=run, gpu_libre=libre)
    assert run.calls == [["server", "start"], ["load", "google/gemma-4-e4b"]]


def test_never_during_a_swap_or_unmanaged(entorno, monkeypatch):
    run = Run()
    assert not r.rescatar("http://x", run=run, gpu_libre=lambda: None)    # night model / camera owns the GPU
    monkeypatch.setenv("PREX_LMSTUDIO_MANAGED", "false")
    assert not r.rescatar("http://x", run=run, gpu_libre=libre)
    assert run.calls == []


def test_a_failed_load_says_so(entorno):
    assert not r.rescatar("http://x", run=Run(rc=1), gpu_libre=libre)


def test_the_real_gpu_check_respects_the_night_model(monkeypatch):
    from app import prex_memory
    monkeypatch.setitem(prex_memory._sleep_model, "id", "qwen3.5-9b")
    assert r._gpu_libre() is None
    monkeypatch.setitem(prex_memory._sleep_model, "id", None)
    tomados = r._gpu_libre()
    assert len(tomados) == 2
    for t in tomados:
        t.release()


def test_lookup_retries_after_a_rescue(monkeypatch):
    from app import prex_realtime as rt
    from app import prex_lmstudio_rescate
    vistas = iter([None, "google/gemma-4-e4b"])
    monkeypatch.setattr(rt, "_lmstudio_loaded_model_once", lambda: next(vistas))
    monkeypatch.setattr(prex_lmstudio_rescate, "rescatar", lambda url: True)
    assert rt._lmstudio_loaded_model() == "google/gemma-4-e4b"
