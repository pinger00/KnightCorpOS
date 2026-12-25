import json

import pytest

import app.prex_development as dev
from app.prex_realtime import _claims_unperformed_action


@pytest.fixture(autouse=True)
def _no_pending_note_leaks():
    yield
    dev._pending_note.clear()


def _setup(tmp_path, monkeypatch):
    monkeypatch.setattr(dev, 'ROOT', tmp_path)
    (tmp_path / 'chat.txt').touch()
    dev._pending_note.clear()


def test_dictated_note_is_saved_before_confirming(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    r = dev.agent_note('Quiero que le pases nota a la Forja. Entonces, PrexPilot ha funcionado muy bien', 'prex')
    assert r['answer'].startswith('Apuntado para la Forja')
    rows = [json.loads(l) for l in (tmp_path / 'desarrollo' / 'notas.jsonl').read_text().splitlines()]
    assert rows[0]['text'] == 'PrexPilot ha funcionado muy bien' and rows[0]['agents'] == ['forja']
    assert 'PREX_NOTA' in (tmp_path / 'chat.txt').read_text()


def test_follow_up_joins_the_note_and_questions_do_not(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    first = dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex')
    more = dev.agent_note('Se ha reiniciado en el camino dos veces.', 'prex')
    assert more['note_id'] == first['note_id'] and more['answer'].startswith('Añadido')
    assert dev.agent_note('¿Qué tiempo hace mañana?', 'prex') is None
    assert dev.agent_note('Pon la temperatura a 21', 'prex') is None


def test_closing_and_unrelated_phrases(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    assert dev.agent_note('¿Qué novedades hay de la Forja?', 'prex') is None
    dev.agent_note('Pásale nota a la Forja', 'prex')
    assert dev.agent_note('No, ya está bien.', 'prex')['answer'].startswith('Perfecto')


def test_unbacked_note_claims_are_caught():
    assert _claims_unperformed_action('He registrado tu valoración en las novedades')
    assert _claims_unperformed_action('Entendido, he añadido ese detalle a las novedades')
    assert _claims_unperformed_action('Le diré a la Forja que lo revise')
    assert not _claims_unperformed_action('Sí, estoy aquí y listo para lo que necesites.')


def test_phrases_from_21_10_evening(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    r = dev.agent_note('Puedes apuntar que se le va la olla mucho cuando entra en rotondas.', 'prex')
    assert r['answer'].startswith('Apuntado') and 'rotondas' in r['answer']
    assert dev.agent_note('Bueno, ya lo harán, no te preocupes.', 'prex')['answer'].startswith('Perfecto')
    assert dev.agent_note('Sí, bueno, y sobre todo pasárselo a la Forja.', 'prex')['answer'].startswith('Vale, dime')
    assert _claims_unperformed_action('Lo enviaré a la Forja con los detalles del fallo')
    assert _claims_unperformed_action('Lo tengo guardado en mi memoria para que lo repases')


def test_requests_are_not_appended(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    dev.agent_note('Apunta que el modo ligero no funciona', 'prex')
    assert dev.agent_note('Explica BMS_w010_SW_Neg_Contactor_Drive', 'prex') is None


# More ways of dictating a note.
def _rows(tmp_path):
    f = tmp_path / 'desarrollo' / 'notas.jsonl'
    return [json.loads(l) for l in f.read_text().splitlines()] if f.exists() else []


def test_only_prex_takes_notes(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    assert dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'kitt') is None
    assert dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'karr') is None
    assert _rows(tmp_path) == [] and 'PREX_NOTA' not in (tmp_path / 'chat.txt').read_text()


def test_negated_command_saves_nothing(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    assert dev.agent_note('No le digas a la Forja que se ha reiniciado', 'prex') is None
    assert dev.agent_note('No hace falta que le pases nota a la Forja de esto', 'prex') is None
    assert dev.agent_note('No quiero que le digas a la Forja lo del reinicio', 'prex') is None
    dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex')
    assert dev.agent_note('No se lo cuentes a la Forja todavía', 'prex') is None
    assert len(_rows(tmp_path)) == 1


def test_correction_is_added_not_closing(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    first = dev.agent_note('Dile a la Forja que se ha reiniciado dos veces', 'prex')
    fix = dev.agent_note('No, fueron tres reinicios.', 'prex')
    assert fix['note_id'] == first['note_id'] and fix['answer'].startswith('Corregido')
    more = dev.agent_note('Y el cable ladea el soporte.', 'prex')
    assert more['note_id'] == first['note_id']
    assert [r['part'] for r in _rows(tmp_path)] == ['inicio', 'corrección', 'continuación']
    assert dev.agent_note('No, nada más, gracias.', 'prex')['answer'].startswith('Perfecto')


def test_pending_is_per_conversation(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex', 'coche')
    assert dev.agent_note('Se ha reiniciado dos veces.', 'prex', 'cocina') is None
    assert dev.agent_note('Se ha reiniciado dos veces.', 'prex', 'coche')['answer'].startswith('Añadido')


def test_write_is_idempotent_and_completes_partial_failure(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    first = dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex')
    again = dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex')   # client retry
    assert again['note_id'] == first['note_id']
    dev.agent_note('Se ha reiniciado dos veces.', 'prex')
    dev.agent_note('Se ha reiniciado dos veces.', 'prex')
    assert len(_rows(tmp_path)) == 2 and (tmp_path / 'chat.txt').read_text().count('PREX_NOTA') == 2
    # notas.jsonl written but chat.txt lost: saving the same row again only completes the chat.
    row = _rows(tmp_path)[0]
    (tmp_path / 'chat.txt').write_text('')
    dev._save_note({k: v for k, v in row.items() if k != 'row_id'})
    assert len(_rows(tmp_path)) == 2 and (tmp_path / 'chat.txt').read_text().count(row['row_id']) == 1


def test_failed_write_is_not_confirmed(tmp_path, monkeypatch):
    _setup(tmp_path, monkeypatch)
    def broken(row):
        raise OSError('disk full')
    monkeypatch.setattr(dev, '_save_note', broken)
    r = dev.agent_note('Dile a la Forja que el nivelador va muy bien', 'prex')
    assert r['answer'].startswith('No he podido guardar')


def test_route_ignores_notes_for_kitt(client, monkeypatch):
    import app.prex_development as d
    assert client.post('/api/lmstudio/chat', json={'text': 'Dile a la Forja que el nivelador va muy bien', 'profile': 'kitt'}).get_json().get('model') != 'agent-note'
    r = client.post('/api/lmstudio/chat', json={'text': 'Dile a la Forja que el nivelador va muy bien', 'profile': 'prex'}).get_json()
    assert r['model'] == 'agent-note' and 'PREX_NOTA' in (d.ROOT / 'chat.txt').read_text()


def test_phrases_missed_on_5_november(tmp_path, monkeypatch):
    # PREX answered «Guardaré la nota para la Forja en mi memoria» and «no tengo esa función conectada».
    _setup(tmp_path, monkeypatch)
    r = dev.agent_note('No me refería a que le dejaras nota a nadie, pero pensándolo bien prefiero que le dejes nota a la Forja', 'prex')
    assert r is not None and r['answer'].startswith('Vale, dime qué') and 'Forja' in r['answer']
    dev._pending_note.clear()
    r = dev.agent_note('Pues hay que reportar esto.', 'prex')
    assert r is not None and r['answer'].startswith('Vale, dime qué')
    dev._pending_note.clear()
    r = dev.agent_note('Hay que reportar que la X de la ayuda no cierra el panel', 'prex')
    assert r['answer'].startswith('Apuntado') and 'la X de la ayuda' in r['answer']
    dev._pending_note.clear()
    assert dev.agent_note('No te preocupes, ahora hablo con Claudio.', 'prex') is None
