"""A transient LM Studio «Channel Error» (400) after a tool call left PREX mute; it is retried once."""
import types

from app import prex_realtime as rt


def _resp(code, text, body=None):
    return types.SimpleNamespace(status_code=code, text=text, json=lambda: body or {},
                                 raise_for_status=lambda: (_ for _ in ()).throw(RuntimeError(code)) if code >= 400 else None)


def _run(monkeypatch, responses):
    calls = []
    monkeypatch.setattr(rt, "_lmstudio_loaded_model", lambda: "google/gemma-4-e4b")
    monkeypatch.setattr(rt.requests, "post", lambda *a, **k: (calls.append(1), responses.pop(0))[1])
    return calls


def test_channel_error_is_retried_once(monkeypatch):
    ok = {"choices": [{"message": {"content": "hola"}}]}
    calls = _run(monkeypatch, [_resp(400, '{"error":"Channel Error"}'), _resp(200, "", ok)])
    rt._lmstudio_completion_locked([{"role": "user", "content": "x"}])
    assert len(calls) == 2


def test_other_errors_are_not_retried(monkeypatch):
    calls = _run(monkeypatch, [_resp(400, '{"error":"bad request"}')])
    try:
        rt._lmstudio_completion_locked([{"role": "user", "content": "x"}])
    except RuntimeError:
        pass
    assert len(calls) == 1
