import pytest
from app.prex_game import route
from app import prex_realtime as rt


@pytest.mark.parametrize('gesture,result', [('piedra', 'Empate'), ('papel', 'Has ganado'), ('tijeras', 'He ganado')])
def test_rules(gesture, result):
    state = {'game': {'user': 0, 'prex': 0, 'rounds': 0, 'choice': 'piedra'}}
    assert result in route('listo', state, lambda: gesture)
    assert state['game']['rounds'] == 1
    assert 'otra ronda' in route('listo', state, lambda: pytest.fail('Repeated capture'))


def test_uncertain_gesture_keeps_committed_move():
    state = {'game': {'user': 0, 'prex': 0, 'rounds': 0, 'choice': 'papel'}}
    assert 'no cuenta' in route('listo', state, lambda: 'Veo cinco dedos')
    assert state['game']['rounds'] == 0
    assert state['game']['choice'] == 'papel'


def test_game_route_uses_vision_only_when_ready(client, monkeypatch):
    calls = []
    monkeypatch.setattr(rt, '_game_gesture', lambda: calls.append(1) or 'piedra')
    assert client.post('/api/lmstudio/chat', json={'text': 'vamos a jugar'}).json['model'] == 'game-rules'
    assert not calls
    assert client.post('/api/lmstudio/chat', json={'text': 'listo'}).status_code == 200
    assert calls == [1]
    client.post('/api/lmstudio/chat', json={'text': 'salir del juego'})
    with client.session_transaction() as state:
        assert 'game' not in state
