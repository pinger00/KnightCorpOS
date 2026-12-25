"""Claude como cerebro: la traducción ida y vuelta, sin llamar a la API."""
import json
from types import SimpleNamespace as NS

import pytest

from app import prex_claude_llm as c


def test_apagado_por_defecto(monkeypatch):
    monkeypatch.delenv('PREX_LLM_PROVIDER', raising=False)
    assert not c.activo()
    monkeypatch.setenv('PREX_LLM_PROVIDER', 'Claude')
    assert c.activo()


def test_mensajes_y_herramientas():
    sistema, msgs = c.convertir_mensajes([
        {'role': 'system', 'content': 'Eres PREX.'},
        {'role': 'user', 'content': '¿Cuánta batería?'},
        {'role': 'assistant', 'content': None, 'tool_calls': [
            {'id': 't1', 'type': 'function', 'function': {'name': 'bateria', 'arguments': '{"unidad": "%"}'}},
            {'id': 't2', 'type': 'function', 'function': {'name': 'autonomia', 'arguments': 'roto'}}]},
        {'role': 'tool', 'tool_call_id': 't1', 'content': '80'},
        {'role': 'tool', 'tool_call_id': 't2', 'content': '300 km'},
        {'role': 'system', 'content': 'Aviso de Guardián.'},
    ])
    assert sistema == 'Eres PREX.\n\nAviso de Guardián.'
    assert [m['role'] for m in msgs] == ['user', 'assistant', 'user']
    assert msgs[1]['content'][0] == {'type': 'tool_use', 'id': 't1', 'name': 'bateria', 'input': {'unidad': '%'}}
    assert msgs[1]['content'][1]['input'] == {}
    assert [b['tool_use_id'] for b in msgs[2]['content']] == ['t1', 't2']
    tools = c.convertir_herramientas([{'type': 'function', 'function': {'name': 'bateria', 'description': 'd'}}])
    assert tools == [{'name': 'bateria', 'description': 'd', 'input_schema': {'type': 'object', 'properties': {}}}]


def test_empieza_por_usuario_e_imagen():
    _, msgs = c.convertir_mensajes([
        {'role': 'assistant', 'content': 'Hola, Alex.'},
        {'role': 'user', 'content': [{'type': 'text', 'text': '¿Qué ves?'},
                                     {'type': 'image_url', 'image_url': {'url': 'data:image/jpeg;base64,QUJD'}}]}])
    assert msgs[0]['role'] == 'user'
    assert msgs[0]['content'][1]['source'] == {'type': 'base64', 'media_type': 'image/jpeg', 'data': 'QUJD'}


def test_parametros_sin_temperatura_y_sin_forzar(monkeypatch):
    monkeypatch.delenv('PREX_CLAUDE_MODEL', raising=False)
    p = c._parametros([{'role': 'user', 'content': 'hola'}],
                      [{'type': 'function', 'function': {'name': 'x'}}], tool_choice='required', max_tokens=220)
    assert p['model'] == 'claude-haiku-5-5' and 'temperature' not in p
    assert p['tool_choice'] == {'type': 'auto'} and p['max_tokens'] >= 1024
    assert 'fallbacks' not in p and p['output_config'] == {'effort': 'low'}   # Haiku no tiene relevo
    monkeypatch.setenv('PREX_CLAUDE_MODEL', 'claude-opus-5-5')
    assert c._parametros([{'role': 'user', 'content': 'hola'}])['fallbacks'] == 'default'


def test_respuesta_con_herramienta_conserva_razonamiento():
    class Bloque(NS):
        def to_dict(self):
            return dict(vars(self))
    resp = NS(stop_reason='tool_use', model='claude-opus-5-5', usage=NS(input_tokens=10, output_tokens=5), content=[
        Bloque(type='thinking', thinking='', signature='firma'),
        Bloque(type='text', text='Miro.'),
        Bloque(type='tool_use', id='tu_9', name='bateria', input={'unidad': '%'})])
    m = c._a_mensaje(resp)
    assert m['content'] == 'Miro.'
    assert json.loads(m['tool_calls'][0]['function']['arguments']) == {'unidad': '%'}
    _, msgs = c.convertir_mensajes([{'role': 'user', 'content': 'b'}, m,
                                    {'role': 'tool', 'tool_call_id': 'tu_9', 'content': '80'}])
    assert msgs[1]['content'][0]['type'] == 'thinking'   # vuelve tal cual, con su firma


def test_respuesta_cortada_se_repite_y_no_se_da_por_buena(monkeypatch):
    limites = []

    def crear(cortadas):
        def create(**p):
            limites.append(p['max_tokens'])
            fin = 'max_tokens' if len(limites) <= cortadas else 'end_turn'
            return NS(stop_reason=fin, model='m', usage=NS(input_tokens=1, output_tokens=1), content=[NS(type='text', text=fin)])
        return NS(beta=NS(messages=NS(create=create)))
    monkeypatch.setattr(c, '_client', lambda: crear(1))
    assert c.completion([{'role': 'user', 'content': 'hola'}])[0]['content'] == 'end_turn'
    assert limites[1] == 4 * limites[0]
    limites.clear()
    monkeypatch.setattr(c, '_client', lambda: crear(2))
    with pytest.raises(RuntimeError):
        c.completion([{'role': 'user', 'content': 'hola'}])


def test_sin_credenciales_no_hay_cerebro(monkeypatch, tmp_path):
    from app import prex_realtime as rt
    for v in ('ANTHROPIC_API_KEY', 'ANTHROPIC_AUTH_TOKEN'):
        monkeypatch.delenv(v, raising=False)
    monkeypatch.setenv('PREX_LLM_PROVIDER', 'claude')
    monkeypatch.setenv('ANTHROPIC_CONFIG_DIR', str(tmp_path))
    (tmp_path / 'credentials').mkdir()
    assert not c.disponible() and rt._lmstudio_loaded_model() is None
    (tmp_path / 'credentials' / 'default.json').write_text('{"type": "x"}')
    assert c.disponible() and rt._lmstudio_loaded_model() == c.modelo()
