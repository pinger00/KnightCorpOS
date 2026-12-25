import json

from app import prex_memory as memory


def fake_model(answers):
    """A stand-in for LM Studio: returns the queued answers in order."""
    queue = list(answers)
    calls = []

    def complete(messages, **_):
        calls.append(messages)
        return {'content': queue.pop(0) if queue else 'DISTINTO'}, 'fake'
    complete.calls = calls
    return complete


def test_banal_conversation_never_calls_the_model(client):
    model = fake_model([])
    assert memory.capture('prex', ['hola', 'qué hora es', 'pon música'], model) == []
    assert model.calls == [] and memory.active_facts() == []


def test_preference_saved_automatically_with_literal_excerpt(client):
    turn = 'oye, prefiero respuestas breves'
    model = fake_model([json.dumps({'hechos': [{'tipo': 'preferencia', 'cita': turn}]})])
    assert memory.capture('prex', [turn], model) == ['Alex ha dicho: «oye, prefiero respuestas breves»']
    fact, = memory.active_facts('prex')
    assert fact['excerpt'] == turn and fact['origin'] == 'auto' and fact['said_at']
    assert memory.active_facts('kitt') == []


def test_truncated_quote_that_drops_a_negation_is_not_saved(client):
    turn = 'no me gustan nada las respuestas breves'
    model = fake_model([json.dumps({'hechos': [{'tipo': 'preferencia', 'cita': 'me gustan nada las respuestas breves'}]})])
    assert memory.capture('prex', [turn], model) == [] and memory.active_facts() == []


def test_invented_excerpts_and_live_car_figures_are_not_kept(client):
    model = fake_model([json.dumps({'hechos': [
        {'hecho': 'Alex quiere ir a Marte', 'tipo': 'dato', 'cita': 'quiero ir a Marte'},
        {'hecho': 'La batería está al 38 %', 'tipo': 'coche', 'cita': 'la batería está al 38 %'}]})])
    assert memory.capture('prex', ['nunca me fío, la batería está al 38 %'], model) == []
    assert memory.active_facts() == []


def test_vehicle_fault_is_kept_and_health_is_not(client):
    assert memory.save_fact('El coche hace un ruido en la rueda delantera', 'prex', 'vehicle', 'hace un ruido')[0] == 'saved'
    assert memory.save_fact('Alex toma pastillas para la tensión', 'prex')[0] == 'excluded'
    assert memory.save_fact('La contraseña del wifi es gato', 'prex') == ('excluded', 'secreto')
    with memory.db() as con:
        details = [row[0] for row in con.execute('SELECT detail FROM memory_audit')]
    assert not any('gato' in d or 'pastillas' in d for d in details)


def test_newer_preference_replaces_older_and_can_be_restored(client):
    memory.save_fact('Alex prefiere respuestas breves', 'prex', 'preference')
    status, new_id = memory.save_fact('Alex ahora prefiere respuestas detalladas', 'prex', 'preference')
    assert status == 'saved'
    assert memory.supersede(new_id, fake_model(['CONTRADICE'])) == ['Alex prefiere respuestas breves']
    assert [f['fact'] for f in memory.active_facts('prex')] == ['Alex ahora prefiere respuestas detalladas']
    trashed, = memory.trash_items()
    assert memory.restore(trashed['id']) and len(memory.active_facts('prex')) == 2


def test_duplicates_are_not_stored_twice(client):
    assert memory.save_fact('Alex prefiere respuestas breves', 'prex')[0] == 'saved'
    assert memory.save_fact('Alex prefiere respuestas breves.', 'prex')[0] == 'duplicate'


def test_forget_erases_everywhere_and_refuses_doubtful_matches(client):
    memory.save_fact('Alex prefiere respuestas detalladas', 'prex')
    memory.save_fact('Alex prefiere la música rock', 'prex')
    memory.save_fact('Alex prefiere la música jazz', 'prex')
    assert memory.forget('prefiero la música', 'prex')[0] == 'ambiguous'
    assert memory.forget('prefiero respuestas detalladas', 'prex') == ('deleted', 'Alex prefiere respuestas detalladas')
    with memory.db() as con:
        rows = ' '.join(r[0] for r in con.execute('SELECT detail FROM memory_audit')) + \
            ' '.join(r[0] for r in con.execute('SELECT content FROM memory_trash'))
    assert 'detalladas' not in rows
    assert memory.forget('algo que nunca dije', 'prex')[0] == 'none'


def test_voice_router_memorize_and_forget(client):
    r = client.post('/api/lmstudio/chat', json={'text': 'memoriza que me gusta conducir de noche', 'profile': 'karr'})
    assert r.get_json()['answer'] == 'Memorizado.'
    r = client.post('/api/lmstudio/chat', json={'text': 'memoriza que mi clave del garaje es 1234', 'profile': 'karr'})
    assert r.get_json()['answer'].startswith('Eso no lo guardo')
    r = client.post('/api/lmstudio/chat', json={'text': 'olvida que me gusta conducir de noche', 'profile': 'karr'})
    assert r.get_json()['answer'] == 'Olvidado.' and memory.active_facts() == []


def test_sleep_cleans_and_reports(client, monkeypatch):
    old = memory.save_fact('El coche está en el taller por la suspensión', 'prex', 'vehicle')[1]
    with memory.db() as con:
        con.execute('UPDATE memories SET ts = ts - 40*86400 WHERE id=?', (old,))
    memory.save_fact('Alex prefiere que KITT le tutee', 'kitt', 'preference')
    memory.save_fact('Alex quiere que KITT le hable de tú siempre', 'kitt', 'preference')
    report = memory.run_sleep(fake_model(['DUPLICADO']), atlas=lambda q, p: [])
    assert report['estado'] == 'completo'
    reasons = sorted(r['motivo'].split(':')[0].split(' ')[0] for r in report['retirados'])
    assert reasons == ['caducado', 'duplicado']
    assert [f['fact'] for f in memory.active_facts()] == ['Alex quiere que KITT le hable de tú siempre']
    assert memory.latest_report('sueno-')['estado'] == 'completo'


def test_sleep_stops_when_kc_talks(client):
    memory.save_fact('Alex prefiere que KITT le tutee', 'kitt', 'preference')
    memory.save_fact('Alex quiere que KITT le tutee siempre', 'kitt', 'preference')

    def model(messages, **_):
        memory.touch()          # The driver speaks while PREX is judging
        return {'content': 'DISTINTO'}, 'fake'
    report = memory.run_sleep(model, atlas=lambda q, p: [])
    assert report['estado'].startswith('interrumpido') and len(memory.active_facts()) == 2


def test_memory_page_lists_facts(client):
    memory.save_fact('Alex prefiere respuestas breves', 'prex')
    assert client.get('/memoria').status_code == 200
    data = client.get('/api/memoria').get_json()
    assert data['facts'][0]['fact'] == 'Alex prefiere respuestas breves'
    fact_id = data['facts'][0]['id']
    assert client.post('/api/memoria/edit', json={'id': fact_id, 'fact': 'Alex prefiere respuestas cortas'}).status_code == 200
    assert client.post('/api/memoria/forget', json={'id': fact_id}).status_code == 200
    assert client.get('/api/memoria').get_json()['facts'] == []


def test_sleep_reports_do_not_break_the_conversation_context(client):
    from app import prex_integration
    memory._store_report('sueno-2026-10-04', {'estado': 'completo'})
    memory._store_report('dia-2026-10-04', {'fecha': '2026-10-04'})
    assert prex_integration.latest_report() is None
    prex_integration.conversation_context('hola', 'prex')


def test_night_judge_thinks_and_only_acts_on_an_explicit_answer(client, monkeypatch):
    answers = iter(['Lo pienso con calma...\n\nRESPUESTA: **DUPLICADO**', 'Dudo mucho y no concluyo.'])
    monkeypatch.setattr(memory, '_sleep_completion',
                        lambda messages, **_: ({'content': next(answers)}, 'night'))
    assert memory.relation(memory._sleep_completion, 'Alex prefiere respuestas breves', 'Alex prefiere respuestas cortas') == 'duplicate'
    # No final answer line: no decision, the memory stays.
    assert memory.relation(memory._sleep_completion, 'Alex llamó al asistente PREX', 'El asistente se llama PREX') == 'distinct'


def test_momentary_orders_are_dropped_but_durable_facts_are_not():
    # La primera versión del filtro tiraba hechos duraderos por contener "llama ... a", "vamos a" o "para".
    def dropped(text):
        p = memory.plain(text)
        return bool(memory._AUTO_TRANSIENT_ORDER.search(p) and not memory._DURABLE_MARK.search(p))
    for order in ['Quiero que pongas música', 'Pon la radio por favor', 'Oye, sube el volumen', 'Llévame a casa',
                  'Llama a mi madre', 'Para música', 'Kitt, pon el GPS a Barcelona', '¿Puedes bajar el aire?']:
        assert dropped(order), order
    for fact in ['Mi hermano se llama Juan y vive a dos calles', 'Recuerda que vamos a cambiar las ruedas en marzo',
                 'Para la ITV de marzo hay que mirar el aire', 'Recuerda que la ruta a Reus tiene un radar a 80',
                 'Recuerda que el taller me llama a las cinco', 'He decidido que siempre me pongas música de los 80',
                 'Quiero que recuerdes que el aire acondicionado hace un ruido raro']:
        assert not dropped(fact), fact
