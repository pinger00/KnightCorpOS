"""«Prepara auto» despierta PrexPilot. Solo despierta; nunca engancha."""
import pytest

from app.prex_realtime import _direct_local_command, _is_prexpilot_prepare


@pytest.mark.parametrize("text", [
    "Prepara auto", "prepara el auto.", "Prepárame el auto", "Preparauto", "prepara a auto",
    "Despierta el piloto", "prepara PrexPilot", "PREX, prepara el auto",
    "Prex prepara modo auto", "prepara el modo auto", "prepara modo automático", "prepara el piloto automático",
    "prepara autopilot", "PREX, prepárame el modo auto", "prepara el auto pilot",
])
def test_prepara_auto(text):
    assert _is_prexpilot_prepare(text)


@pytest.mark.parametrize("text", [
    "prepara la cena", "¿preparas el auto?", "no prepares el auto", "activa auto cruise", "pon auto",
    "prepara el radar", "prepara un poco de música para el auto", "la Forja lo está preparando",
    "prepara modo pursuit", "prepara el modo turbina", "¿prepara el modo auto?",
])
def test_no_es_prepara(text):
    assert not _is_prexpilot_prepare(text)


def test_para_sigue_apagando_la_turbina():
    assert _direct_local_command("para la turbina") == "deactivate_turbine"


def test_ruta_prepara_auto_sin_llm(client, monkeypatch):
    from app import prex_realtime
    monkeypatch.setattr(prex_realtime, "_lmstudio_completion", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no debe usar el LLM")))
    r = client.post('/api/lmstudio/chat', json={'text': 'Prepara el auto', 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "prexpilot", "action": "prepare"}]
    r = client.post('/api/lmstudio/chat', json={'text': 'para la turbina', 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "turbine", "action": "deactivate"}]


@pytest.mark.parametrize("text,esperado", [
    ("PREX, reset", "reset"), ("prex reset", "reset"), ("Reset.", "reset"), ("resetea el volante", "reset"),
    ("KITT, reset", "reset"), ("oye prex reset", "reset"),
    ("PREX, calibra", "calibra"), ("calibra el volante", "calibra"), ("Calibra.", "calibra"), ("prex calibrar", "calibra"),
])
def test_volante_prexpilot(text, esperado):
    from app.prex_realtime import _prexpilot_volante
    assert _prexpilot_volante(text) == esperado


@pytest.mark.parametrize("text", [
    "¿calibra?", "no resetees", "reset de fábrica del móvil", "calibra la voz para identificarme ahora mismo",
    "cómo se calibra el volante", "prepara el auto", "crucero adaptativo", "pon la radio",
])
def test_no_es_volante(text):
    from app.prex_realtime import _prexpilot_volante
    assert _prexpilot_volante(text) is None


def test_ruta_volante_sin_llm(client, monkeypatch):
    from app import prex_realtime
    monkeypatch.setattr(prex_realtime, "_lmstudio_completion", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no debe usar el LLM")))
    r = client.post('/api/lmstudio/chat', json={'text': 'PREX, reset', 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "prexpilot", "action": "volante_reset"}]
    r = client.post('/api/lmstudio/chat', json={'text': 'PREX, calibra', 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "prexpilot", "action": "volante_calibra"}]


@pytest.mark.parametrize("text,esperado", [
    ("PREX, distancia corta", 1), ("distancia corta", 1), ("prex distancia media", 2), ("Distancia normal.", 2),
    ("PREX, distancia larga", 3), ("KITT, distancia larga", 3), ("pon la distancia larga", 3), ("distancia corta del crucero", 1),
    ("oye prex distancia media", 2), ("separación larga", 3),
])
def test_distancia_prexpilot(text, esperado):
    from app.prex_realtime import _prexpilot_distancia
    assert _prexpilot_distancia(text) == esperado


@pytest.mark.parametrize("text", [
    "¿distancia corta?", "qué distancia hay hasta Madrid", "no pongas la distancia larga", "distancia",
    "la distancia más corta a casa por la autopista ahora", "PREX, reset", "crucero adaptativo",
])
def test_no_es_distancia(text):
    from app.prex_realtime import _prexpilot_distancia
    assert _prexpilot_distancia(text) is None


def test_ruta_distancia_sin_llm(client, monkeypatch):
    from app import prex_realtime
    monkeypatch.setattr(prex_realtime, "_lmstudio_completion", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no debe usar el LLM")))
    r = client.post('/api/lmstudio/chat', json={'text': 'PREX, distancia larga', 'profile': 'prex', 'language': 'es', 'history': []})
    assert r.json["client_actions"] == [{"client_action": "prexpilot", "action": "distancia_3"}]
    assert "larga" in r.json["answer"].lower()
