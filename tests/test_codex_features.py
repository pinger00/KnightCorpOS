import json
from app import prex_memory as memory
from app import prex_realtime as rt


def test_sentence_stream_route_emits_incremental_answer(client, monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_loaded_model',lambda:'fake')
    monkeypatch.setattr(rt,'_lmstudio_stream_deltas',lambda *args:iter(['Estoy listo. ','Puedes hablar.']))
    response=client.post('/api/lmstudio/chat',json={'text':'¿Qué opinas del silencio?','stream':True})
    assert response.status_code==200 and response.mimetype=='application/x-ndjson'
    events=[json.loads(line) for line in response.get_data(as_text=True).splitlines()]
    assert events[0]['type']=='sentence' and events[0]['text']=='Estoy listo.'
    assert events[-1]['type']=='done' and events[-1]['answer']=='Estoy listo. Puedes hablar.'


def test_stream_error_never_claims_complete_response(client, monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_loaded_model',lambda:'fake')
    def deltas(*args):
        yield 'Estoy listo. '
        raise RuntimeError('simulated disconnection')
    monkeypatch.setattr(rt,'_lmstudio_stream_deltas',deltas)
    response=client.post('/api/lmstudio/chat',json={'text':'¿Qué opinas del silencio?','stream':True})
    events=[json.loads(line) for line in response.get_data(as_text=True).splitlines()]
    assert events[-1]['type']=='error' and not any(e['type']=='done' for e in events)


def test_nonstream_client_keeps_json_protocol(client, monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args,**kw:({'content':'Me gusta el silencio.'},'fake'))
    response=client.post('/api/lmstudio/chat',json={'text':'¿Qué opinas del silencio?'})
    assert response.mimetype=='application/json' and response.json['answer']=='Me gusta el silencio.'


def test_vehicle_turn_keeps_verified_tool_protocol(client, monkeypatch):
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args,**kw:({'content':'No tengo una lectura.'},'fake'))
    response=client.post('/api/lmstudio/chat',json={'text':'¿Cuál es el nivel de batería?','stream':True})
    assert response.mimetype=='application/json'


def test_morning_greeting_uses_own_daily_notice_once(client, monkeypatch):
    monkeypatch.setenv('PREX_MORNING_START','0');monkeypatch.setenv('PREX_MORNING_END','24')
    today=memory.datetime.now().strftime('%Y-%m-%d')
    memory._store_report(f'dia-prex-{today}',{'perfil':'prex','coche':{'avisos':['Revisar suspensión']}})
    memory._store_report(f'dia-kitt-{today}',{'perfil':'kitt','coche':{'avisos':['Comprobar carga']}})
    monkeypatch.setattr(rt,'_lmstudio_completion',lambda *args,**kw:({'content':'Hola, Alex.'},'fake'))
    first=client.post('/api/lmstudio/chat',json={'text':'Buenos días','profile':'prex'}).json
    assert first['model']=='guardian-morning' and 'suspensión' in first['answer']
    second=client.post('/api/lmstudio/chat',json={'text':'Buenos días','profile':'prex'}).json
    assert second['model']=='fake'
    third=client.post('/api/lmstudio/chat',json={'text':'Buenos días','profile':'kitt'}).json
    assert third['model']=='guardian-morning' and 'carga' in third['answer']


def test_manual_sleep_route_passes_selected_profile(client, monkeypatch):
    calls=[]
    class InlineThread:
        def __init__(self,target,**kwargs):self.target=target
        def start(self):self.target()
    monkeypatch.setattr(memory.threading,'Thread',InlineThread)
    monkeypatch.setattr(memory,'run_sleep',lambda **kw:calls.append(('sleep',kw['profile'])))
    monkeypatch.setattr(memory,'wake_up',lambda app,profile:calls.append(('wake',profile)))
    response=client.post('/api/memoria/sleep',json={'profile':'karr'})
    assert response.status_code==200 and calls==[('sleep','karr'),('wake','karr')]
