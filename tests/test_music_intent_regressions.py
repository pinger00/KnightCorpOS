import pytest
from app import prex_realtime as rt
from app.prex_music import execute_music_tool, music_catalog

@pytest.mark.parametrize('text', [
    'no pongas música', 'no pares la música', 'no me pongas esa canción',
    'KARR, no cambies la música', 'por favor no pauses la canción',
    'nunca pongas esta canción', 'no quites la música',
])
def test_negations_never_reach_model_or_playback(client, monkeypatch, text):
    monkeypatch.setattr(rt, '_lmstudio_completion', lambda *a, **k: (_ for _ in ()).throw(AssertionError('negation reached model')))
    assert rt._music_intent(text) is None
    response = client.post('/api/lmstudio/chat', json={'text': text, 'profile': 'karr', 'language': 'es', 'history': []})
    assert response.status_code == 200
    assert response.json['client_actions'] == []

@pytest.mark.parametrize('text', [
    'me gusta la canción anterior', 'me encanta la siguiente canción',
    'estaba escuchando la canción anterior',
    'Alex te ha hecho otra canción, ¿qué te parece?', 'un título para una canción',
])
def test_song_discussion_remains_conversation(client, monkeypatch, text):
    assert rt._music_intent(text) is None
    monkeypatch.setattr(rt, '_lmstudio_completion', lambda *a, **k: ({'content': 'Tiene un buen ritmo.'}, 'test'))
    response = client.post('/api/lmstudio/chat', json={'text': text, 'profile': 'karr', 'language': 'es', 'history': []})
    assert response.status_code == 200
    assert not any(a.get('client_action') == 'music' for a in response.json.get('client_actions', []))

@pytest.mark.parametrize('text,expected', [
    ('pon música','play'), ('ponme musica','play'), ('ponga cancion','play'),
    ('pausa tema','pause'), ('para la música','pause'), ('siguiente tema','next'),
    ('vuelve cancion','previous'), ('otra canción','next'), ('pon tu canción favorita','play'),
    ('no, pon música','play'),
])
def test_actual_commands_survive(text, expected):
    assert rt._music_intent(text) == expected

def test_karr_default_and_favorite_stay_per_profile():
    assert rt._music_action('pon música', 'karr')['category'] == 'KARR'
    assert rt._music_action('pon tu canción favorita', 'karr') == {'action': 'favorite', 'profile': 'karr'}
    assert execute_music_tool('play_local_music', {}, profile='karr')['category'] == 'KARR'
    assert execute_music_tool('play_local_music', {'category':'Dance'}, profile='karr')['category'] == 'Dance'
    # No catalogue or audio file is changed by this test.
    tracks = music_catalog()
    assert any(t['title'] == 'The Red Eye Remains' and 'karr' in t['favorite_of'] for t in tracks)

@pytest.mark.parametrize('text', ['me gusta la canción anterior', 'Alex te ha hecho otra canción, ¿qué te parece?', 'no pongas música'])
def test_music_tools_not_offered_for_discussion_or_refusal(text):
    from app.prex_music import MUSIC_TOOL_NAMES
    assert not (MUSIC_TOOL_NAMES & {tool['name'] for tool in rt._tools_for_turn(text)})

def test_unrequested_model_playback_is_rejected(client, monkeypatch):
    def unsolicited(*args, **kwargs):
        return {'content': '', 'tool_calls': [{'id': 'unrequested', 'type': 'function', 'function': {'name': 'play_local_music', 'arguments': '{}'}}]}, 'test'
    monkeypatch.setattr(rt, '_lmstudio_completion', unsolicited)
    monkeypatch.setattr(rt, 'execute_music_tool', lambda *a, **k: (_ for _ in ()).throw(AssertionError('unrequested playback executed')))
    response = client.post('/api/lmstudio/chat', json={'text': 'me gusta la canción anterior', 'profile': 'karr', 'language': 'es', 'history': []})
    assert response.status_code == 502
    assert response.json.get('client_actions', []) == []
    assert 'fuera del turno permitido' in response.json['error']


def test_karr_10_11_misheard_pon_and_native_tool_call():
    """«bueno va para música» (Whisper: «pon») paused the music, and KARR read out Gemma 4's own call."""
    from app.prex_realtime import _music_intent, _recover_text_tool_call, _clean_prex_text
    assert _music_intent("Bueno va para música") is None
    assert _music_intent("para la música") == "pause"
    assert _music_intent("Para música") == "pause"
    raw = '<|tool_call>call:control_music{playlist_url:<|"|>https://open.spotify.com/playlist/x<|"|>}<tool_call|>'
    message = {"content": raw}
    _recover_text_tool_call(message, [{"type": "function", "function": {"name": "control_music", "parameters": {}}}])
    assert message["tool_calls"][0]["function"]["name"] == "control_music"
    assert '"playlist_url": "https://open.spotify.com/playlist/x"' in message["tool_calls"][0]["function"]["arguments"]
    assert _clean_prex_text("Vale. " + raw) == "Vale."
