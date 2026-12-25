import json
import os

from app import prex_corpus
from app import prex_realtime as rt


def test_tests_never_write_kcs_phrases():
    assert prex_corpus.CORPUS == type(prex_corpus.CORPUS)(os.environ["PREX_CORPUS"])
    assert "server-data" not in str(prex_corpus.CORPUS)


def test_each_real_phrase_is_kept(client, monkeypatch):
    monkeypatch.setattr(rt, "_needs_tool", lambda *a, **k: False)
    monkeypatch.setattr(rt, "_lmstudio_completion", lambda *a, **k: ({"role": "assistant", "content": "Aquí sigo."}, "m"))
    client.post('/api/lmstudio/chat', json={'text': 'Frase de prueba del corpus 31/10', 'profile': 'prex', 'language': 'es', 'history': []})
    rows = [json.loads(l) for l in prex_corpus.CORPUS.read_text(encoding="utf-8").splitlines()]
    assert any(r["tipo"] == "pregunta" and "Frase de prueba del corpus 31/10" in r["msg"] for r in rows)
    assert all(set(r) == {"t", "tipo", "msg"} for r in rows)


def test_log_lines_are_classified_like_live_ones():
    m = prex_corpus.LOG_LINE.match("2026-10-31 11:56:01,123 - app.main - INFO - Parakeet (0.21 s): 'We have that.'")
    assert m and prex_corpus.kind_of(m.group(2)) == "parakeet"
    assert prex_corpus.kind_of("Whisper del PC: no se pudo descargar (ConnectionError)") is None
    assert prex_corpus.kind_of("LM Studio contexto: 204 de 8192 tokens (2%), respuesta 3") is None
