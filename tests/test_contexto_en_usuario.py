"""The retrieved context (Atlas, Guardian, incidents) travels with the driver's message, not in the system message. The
system message must be identical from one turn to the next, so LM Studio reuses it (Qwen4 3 s → 0.9 s, gemma 0.96 s →
0.13 s)."""
from app import prex_realtime as rt


def _capture(client, monkeypatch, text):
    seen = []

    def fake(messages, *a, **k):
        seen.append(messages)
        return {'content': 'Vale.'}, 'test'
    monkeypatch.setattr(rt, '_lmstudio_completion', fake)
    response = client.post('/api/lmstudio/chat', json={'text': text, 'profile': 'prex', 'language': 'es', 'history': []})
    assert response.status_code == 200
    assert seen, 'the model was not called'
    return max(seen, key=lambda m: len(m[0]['content']))   # the answer call, not the short classifiers before it


def test_context_goes_with_the_user_message(client, monkeypatch):
    messages = _capture(client, monkeypatch, 'Cuéntame algo de tu día')
    assert 'CONTEXTO RECUPERADO' not in messages[0]['content']
    last = messages[-1]
    assert last['role'] == 'user'
    assert last['content'].startswith('CONTEXTO RECUPERADO')
    assert last['content'].endswith('MENSAJE DE ALEX:\nCuéntame algo de tu día')


def test_system_message_is_the_same_for_different_questions(client, monkeypatch):
    first = _capture(client, monkeypatch, 'Cuéntame algo de tu día')[0]['content']
    second = _capture(client, monkeypatch, 'Qué opinas del tiempo que hace')[0]['content']
    assert first == second
