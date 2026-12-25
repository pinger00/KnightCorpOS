import re
import time
import concurrent.futures
import io
import json
import os
import wave

import pytest
from app import prex_integration as integration
from app import prex_realtime as rt


def wav_bytes():
    out=io.BytesIO()
    with wave.open(out,'wb') as wav:
        wav.setnchannels(1);wav.setsampwidth(2);wav.setframerate(16000);wav.writeframes(b'\0'*640)
    return out.getvalue()


def test_conversation_keeps_personality_without_loading_story_lore(monkeypatch):
    from pathlib import Path
    from app.prex_config import personality_story
    monkeypatch.setattr(Path, 'read_text', lambda *a, **k: 'EXTENDED_STORY_SENTINEL')
    for profile, identity in [('prex', 'Eres PREX'), ('kitt', 'Hablas como KITT')]:
        normal = personality_story(profile, 'en', include_lore=False)
        assert identity in normal
        assert 'Speak only English' in normal
        assert 'EXTENDED_STORY_SENTINEL' not in normal
        assert 'EXTENDED_STORY_SENTINEL' in personality_story(profile, 'en')


def test_music_is_returned_to_browser_without_claiming_playback(client,monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *a,**k:({'content':'no usado'},'local'))
    r=client.post('/api/lmstudio/chat',json={'text':'pon música Dance'})
    assert r.status_code==200
    assert r.json['client_actions'][0]['client_action']=='music'
    assert r.json['client_actions'][0]['action']=='play'
    assert 'Música' in r.json['answer']


def test_tool_not_executed_twice_when_model_repeats(client,monkeypatch):
    called=[]
    monkeypatch.setattr(rt,'execute_realtime_tessie_tool',lambda name,args:called.append(name) or {'battery_level':77})
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args,**kwargs:({'tool_calls':[{'id':'1','function':{'name':'get_battery_percentage','arguments':'{}'}}]},'local'))
    r=client.post('/api/lmstudio/chat',json={'text':'¿cuánta batería tengo?','stream':True})
    body=r.get_data(as_text=True)          # the whole response, not just the status line
    assert called==['get_battery_percentage']
    assert r.status_code==502 and 'no se repiti' in r.json['error'] and '77' not in body


def test_failed_or_skipped_battery_reading_never_gives_a_number(client,monkeypatch):
    def broken(name,args): raise RuntimeError('Tessie caído')
    monkeypatch.setattr(rt,'execute_realtime_tessie_tool',broken)
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *a,**k:({'tool_calls':[{'id':'1','function':{'name':'get_battery_percentage','arguments':'{}'}}]},'local'))
    r=client.post('/api/lmstudio/chat',json={'text':'¿cuánta batería tengo?'})
    assert r.json['failed_tools']==['get_battery_percentage'] and not re.search(r'\d',r.json['answer'])
    # The model skips the tool and makes a figure up: it is not passed on.
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *a,**k:({'content':'Tienes un 64 % de batería.'},'local'))
    r=client.post('/api/lmstudio/chat',json={'text':'¿cuánta batería tengo?'})
    assert '64' not in r.json['answer'] and 'cifra' in r.json['answer']
    # A number the driver said himself may be repeated.
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *a,**k:({'content':'Entendido, en Tessie ves un 73 %.'},'local'))
    assert '73' in client.post('/api/lmstudio/chat',json={'text':'yo veo 73 % de batería en Tessie'}).json['answer']


def test_tool_required_cannot_be_faked_by_model(client,monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args,**kwargs:({'content':'Ya está abierto'},'local'))
    r=client.post('/api/lmstudio/chat',json={'text':'abre el coche'})
    # Doors are off in PREX it says so without asking the model, instead of an error.
    assert r.status_code==200 and r.json['answer'].startswith('No puedo abrir') and 'desactivado' in r.json['answer']


def test_bad_json_and_large_question(client):
    assert client.post('/api/lmstudio/chat',json=[]).status_code==400
    assert client.post('/api/lmstudio/chat',json={'text':'x'*4001}).status_code==400


def test_atlas_failure_does_not_break_chat(client,monkeypatch):
    def fail(*_):raise OSError('disk unavailable')
    monkeypatch.setattr(integration,'conversation_context',fail)
    monkeypatch.setattr(integration,'remember_interaction',fail)
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args:({'content':'Hola.'},'local'))
    assert client.post('/api/lmstudio/chat',json={'text':'hola'}).status_code==200


def test_sqlite_concurrent_writes_and_connections_closed(client):
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(lambda n:integration.remember_fact(f'prueba número {n:03d} de concurrencia'),range(50)))
    with integration.db() as con:
        assert con.execute('SELECT COUNT(*) FROM memories').fetchone()[0]==50
    import sqlite3
    with pytest.raises(sqlite3.ProgrammingError):con.execute('SELECT 1')


def test_demo_and_other_vehicle_reports_never_used_as_real(client,monkeypatch):
    with integration.db() as con:
        con.execute('INSERT INTO memories(ts,content,source) VALUES(?,?,?)',(time.time(),json.dumps({'vin':'CAR1','connection':{'mode':'demo'},'diagnostic':{}}),'guardian_report'))
    monkeypatch.setenv('VIN','CAR1');monkeypatch.setenv('TESSIE_MOCK','false')
    assert integration.guardian_snapshot() is None
    monkeypatch.setenv('TESSIE_MOCK','true')
    assert integration.guardian_snapshot()['vin']=='CAR1'
    monkeypatch.setenv('VIN','CAR2')
    assert integration.guardian_snapshot() is None


def test_unknown_guardian_is_not_no_alerts(client):
    r=client.get('/api/guardian/alerts')
    assert r.status_code==503 and r.json['state']=='unknown'


@pytest.mark.parametrize('content',[b'a;a\n1;2\n',b'a,b\n1,2,3\n',b'a,b\n1\n'])
def test_malformed_csv_does_not_silently_lose_columns(content):
    with pytest.raises(ValueError):integration.parse_import(content,'sample.csv','Scan My Tesla','')


def test_audio_cache_returns_valid_wav_and_different_voice_misses(client,monkeypatch,tmp_path):
    ref=tmp_path/'reference.wav';ref.write_bytes(wav_bytes())
    monkeypatch.setattr(rt,'_find_voxcpm_url',lambda:'http://test-voxcpm')
    monkeypatch.setattr(rt,'_local_reference',lambda _:ref)
    rt._tts_cache.clear();calls=[]
    class Reply:
        ok=True;content=wav_bytes();headers={'Content-Type':'audio/wav'}
    monkeypatch.setattr(rt.requests,'post',lambda *a,**k:calls.append(k) or Reply())
    first=client.post('/api/local-tts',json={'text':'Hola','profile':'prex'})
    second=client.post('/api/local-tts',json={'text':'Hola','profile':'prex'})
    third=client.post('/api/local-tts',json={'text':'Hola','profile':'kitt'})
    assert first.status_code==second.status_code==third.status_code==200
    assert second.headers['X-Prex-TTS-Cache']=='hit' and len(calls)==2
    assert first.data==second.data==wav_bytes()


def test_invalid_tts_audio_is_rejected_and_unlocks(client,monkeypatch,tmp_path):
    ref=tmp_path/'reference.wav';ref.write_bytes(wav_bytes())
    monkeypatch.setattr(rt,'_find_voxcpm_url',lambda:'http://test-voxcpm')
    monkeypatch.setattr(rt,'_local_reference',lambda _:ref)
    rt._tts_cache.clear()
    class Reply:
        ok=True;content=b'not an audio';headers={'Content-Type':'audio/wav'}
    monkeypatch.setattr(rt.requests,'post',lambda *a,**k:Reply())
    r=client.post('/api/local-tts',json={'text':'Hola'})
    assert r.status_code==502 and not rt._tts_generation_lock.locked()


def test_spoken_text_removes_icons_markup_and_html_entities():
    assert rt._clean_prex_text("¡Hola! 🤖✨ **PREX** &#x20; 🔋") == "¡Hola! PREX"
    assert rt._clean_prex_text("1️⃣ Clima 🇪🇸 👨‍👩‍👧") == "Clima"
    assert rt._clean_prex_text("## Estado\n[Informe](https://example.com)") == "Estado\nInforme"
    assert rt._clean_prex_text("23 °C, 50 %, batería y presión") == "23 °C, 50 %, batería y presión"


def test_spoken_text_spells_knight_acronyms():
    assert rt._localize_spoken_text("Soy KITT, no KARR.", "es") == "Soy Kit, no Kar."
    assert rt._localize_spoken_text("Hola, Alex. Soy KITT.", "es") == "Hola Alex, soy Kit."
    assert rt._localize_spoken_text("Bonnie Barstow cuidaba mis sistemas.", "es") == "Bóni Bárstou cuidaba mis sistemas."
    assert rt._localize_spoken_text("Dimitri y Luis, de Ivan Motors.", "es") == "Dímitri y Luis, de Ívan Mótors."
    assert rt._localize_spoken_text("K-I-T-T son mis siglas. KITT, si lo prefieres.", "es") == "Ka-i tetté son mis siglas. Kit, si lo prefieres."
    assert rt._localize_spoken_text("Hola, Laura, ¿qué tal?", "es") == "Hola Laura, ¿qué tal?"
    assert rt._localize_spoken_text("Hola, Alex.", "es") == "Hola, Alex."
    assert rt._localize_spoken_text("KITT és prudent.", "ca") == "Kit és prudent."


@pytest.mark.parametrize('text,kind,value', [
    ('musica', 'music', 'play'),
    ('para la musica', 'music', 'pause'),
    ('siguiente', 'music', 'next'),
    ('anterior', 'music', 'previous'),
    ('pare la musica', 'music', 'pause'),
    ('quiero que pares la musica', 'music', 'pause'),
    ('activa egt', 'voicebox_button', 'egt'),
])
def test_local_routes_never_call_llm(client, monkeypatch, text, kind, value):
    def unexpected(*a, **k):
        pytest.fail('Local command called LM Studio')
    monkeypatch.setattr(rt, '_lmstudio_completion', unexpected)
    response = client.post('/api/lmstudio/chat', json={'text': text})
    assert response.status_code == 200
    action = response.json['client_actions'][0]
    assert action['client_action'] == kind
    assert action.get('action', action.get('button')) == value
    assert rt._looks_like_local_control_command(text)
    assert not rt._requires_vehicle_or_music_tool(text)
    assert rt._classify_voicebox_command(text) == ('egt' if kind == 'voicebox_button' else None)


@pytest.mark.parametrize('text', ['que ves', 'describe', 'describe la imagen'])
def test_kinect_vision_uses_gemma_without_voicebox_classifier(client, monkeypatch, text):
    calls = []
    monkeypatch.setenv('PREX_VISION_TO_LM', 'true')
    def vision(*args):
        calls.append(args)
        return 'Veo una mesa.', 'gemma-3-4b-it'
    def unexpected(*a, **k):
        pytest.fail('Vision entered the command classifier or text LLM')
    monkeypatch.setattr(rt, '_lmstudio_vision_answer', vision)
    monkeypatch.setattr(rt, '_classify_voicebox_command', unexpected)
    monkeypatch.setattr(rt, '_lmstudio_completion', unexpected)
    response = client.post('/api/lmstudio/chat', json={'text': text, 'profile': 'kitt'})
    assert response.status_code == 200
    assert response.json['model'] == 'gemma-3-4b-it'
    assert response.json['vision'] == 'vlm'
    assert calls == [(text, 'es', 'kitt')]
    assert not rt._looks_like_local_control_command(text)
    assert not rt._requires_vehicle_or_music_tool(text)


def test_ambiguous_local_command_keeps_llm_fallback(monkeypatch):
    calls = []
    monkeypatch.setattr(rt, '_lmstudio_completion',
                        lambda *a, **k: calls.append(a) or ({'content': 'none'}, 'local'))
    assert rt._classify_voicebox_command('activa oil desconocido') == 'none'
    assert len(calls) == 1


def test_music_status_question_is_not_play(client, monkeypatch):
    calls = []
    monkeypatch.setattr(rt, '_lmstudio_completion',
                        lambda *a, **k: calls.append(a) or ({'content': 'No tengo ese estado.'}, 'local'))
    response = client.post('/api/lmstudio/chat', json={'text': '¿Está activa la música?'})
    assert response.status_code == 200
    assert not response.json.get('client_actions')
    answers = [c for c in calls if c[0][0]['content'] != rt._INTENT_PROMPT]   # the intent question is extra
    assert len(answers) == 1


@pytest.mark.parametrize('text,category,query', [
    ('pon música Dance', 'Dance', ''),
    ('pon música de carretera', 'road_race', ''),
    ('pon música de Chimo Bayo', '', 'chimo bayo'),
    ('pon música por favor', '', ''),
])
def test_music_selection_keeps_requested_category(client, text, category, query):
    response = client.post('/api/lmstudio/chat', json={'text': text})
    assert response.status_code == 200
    action = response.json['client_actions'][0]
    assert action['category'] == category
    assert action['query'] == query


def test_nested_music_directory_keeps_category_and_encoded_url(monkeypatch, tmp_path):
    from app import prex_music as music
    path = tmp_path / 'Dance' / 'copyrighted' / 'Chimo Bayo-Así & más.MP3'
    path.parent.mkdir(parents=True)
    path.write_bytes(b'test')
    monkeypatch.setattr(music, 'MUSIC_ROOT', tmp_path)
    track, = music.music_catalog()
    assert track['category'] == 'Dance'
    assert '/Dance/copyrighted/' in track['url']
    assert '%26' in track['url'] and '%C3%AD' in track['url']


@pytest.mark.parametrize('text', ['¡Opa la música!', '¡A la música!'])
def test_damaged_music_order_does_not_invent_playback(client, monkeypatch, text):
    def unexpected(*a, **k):
        pytest.fail('Ambiguous music fragment reached LLM')
    monkeypatch.setattr(rt, '_lmstudio_completion', unexpected)
    response = client.post('/api/lmstudio/chat', json={'text': text})
    assert response.status_code == 200
    assert not response.json.get('client_actions')
    assert response.json['answer'] == '¿Quieres parar la música?'


def test_vision_does_not_load_unavailable_gemma(monkeypatch):
    class Models:
        def raise_for_status(self):
            pass
        def json(self):
            return {'data': [{'id': 'gemma-3-4b-it', 'state': 'not-loaded'}]}
    monkeypatch.setenv('PREX_VISION_MODEL', 'gemma-3-4b-it')
    monkeypatch.setattr(rt.requests, 'get', lambda *a, **k: Models())
    # The camera is now checked before the model: simulate a Kinect so the model check runs.
    monkeypatch.setattr('app.prex_vision.capture_snapshot', lambda: (True, None))
    with pytest.raises(RuntimeError, match='no se carga automaticamente'):
        rt._lmstudio_camera_observation('que ves')


def test_car_model_question_needs_the_whole_word():
    # «PREX, ¿qué modelos?» asks about AI models, not the car's.
    assert rt._car_identity_answer("Prex, ¿qué modelos?", "es") is None
    assert rt._car_identity_answer("¿Qué modelo eres?", "es").startswith("Soy un Tesla")


def test_speaker_tag_is_not_spoken():
    from app import prex_realtime as rt
    assert rt._clean_prex_text("PREX: Starlink es interesante.") == "Starlink es interesante."
    assert rt._clean_prex_text("KITT:  Afirmativo, Michael.") == "Afirmativo, Michael."
    assert rt._clean_prex_text("Soy PREX: el coche.") == "Soy PREX: el coche."
