"""Claude como cerebro: ida y vuelta completa con la librería oficial y un servidor simulado. Pasa por las
funciones reales de PREX (_lmstudio_completion y _lmstudio_stream_deltas); no sale a internet."""
import json

import anthropic
import httpx2
import pytest

from app import prex_claude_llm as c

PETICIONES = []


def _sse(eventos):
    return ''.join(f"event: {e['type']}\ndata: {json.dumps(e)}\n\n" for e in eventos).encode()


def _servidor(request):
    cuerpo = json.loads(request.content)
    PETICIONES.append({'url': str(request.url), 'cabeceras': dict(request.headers), 'cuerpo': cuerpo})
    uso = {'input_tokens': 12, 'output_tokens': 7}
    if cuerpo.get('stream'):
        eventos = [
            {'type': 'message_start', 'message': {'id': 'msg_s', 'type': 'message', 'role': 'assistant', 'model': cuerpo['model'],
                                                  'content': [], 'stop_reason': None, 'stop_sequence': None, 'usage': uso}},
            {'type': 'content_block_start', 'index': 0, 'content_block': {'type': 'text', 'text': ''}},
            {'type': 'content_block_delta', 'index': 0, 'delta': {'type': 'text_delta', 'text': 'Batería al '}},
            {'type': 'content_block_delta', 'index': 0, 'delta': {'type': 'text_delta', 'text': '80 %.'}},
            {'type': 'content_block_stop', 'index': 0},
            {'type': 'message_delta', 'delta': {'stop_reason': 'end_turn', 'stop_sequence': None}, 'usage': {'output_tokens': 7}},
            {'type': 'message_stop'},
        ]
        return httpx2.Response(200, content=_sse(eventos), headers={'content-type': 'text/event-stream'})
    if not any(m['role'] == 'user' and isinstance(m['content'], list) and m['content'][0].get('type') == 'tool_result'
               for m in cuerpo['messages']):
        contenido = [{'type': 'thinking', 'thinking': '', 'signature': 'firma-xyz'},
                     {'type': 'tool_use', 'id': 'toolu_1', 'name': 'get_battery', 'input': {'detalle': True}}]
        parada = 'tool_use'
    else:
        contenido, parada = [{'type': 'text', 'text': 'Tienes un 80 %.'}], 'end_turn'
    return httpx2.Response(200, json={'id': 'msg_1', 'type': 'message', 'role': 'assistant', 'model': cuerpo['model'],
                                      'content': contenido, 'stop_reason': parada, 'stop_sequence': None, 'usage': uso})


@pytest.fixture
def claude(monkeypatch):
    PETICIONES.clear()
    monkeypatch.setenv('PREX_LLM_PROVIDER', 'claude')
    monkeypatch.setenv('ANTHROPIC_API_KEY', 'sk-prueba')
    monkeypatch.delenv('PREX_CLAUDE_MODEL', raising=False)
    cliente = anthropic.Anthropic(api_key='sk-prueba', max_retries=0,
                                  http_client=anthropic.DefaultHttpxClient(transport=httpx2.MockTransport(_servidor)))
    monkeypatch.setattr(c, '_cliente', cliente)
    from app import prex_realtime
    return prex_realtime


HERRAMIENTAS = [{'type': 'function', 'function': {'name': 'get_battery', 'description': 'Batería del coche',
                                                   'parameters': {'type': 'object', 'properties': {'detalle': {'type': 'boolean'}}}}}]


def test_conversacion_con_herramienta(claude):
    mensajes = [{'role': 'system', 'content': 'Eres PREX.'}, {'role': 'user', 'content': '¿Cuánta batería tengo?'}]
    assert claude._lmstudio_loaded_model() == 'claude-haiku-5-5'
    mensaje, modelo = claude._lmstudio_completion_locked(mensajes, tools=HERRAMIENTAS, temperature=0.2)
    assert modelo == 'claude-haiku-5-5'
    llamada = mensaje['tool_calls'][0]
    assert llamada['function']['name'] == 'get_battery' and json.loads(llamada['function']['arguments']) == {'detalle': True}
    ida = PETICIONES[0]
    assert ida['url'].endswith('/v1/messages')
    assert ida['cabeceras']['authorization'] == 'Bearer sk-prueba'
    assert ida['cuerpo']['system'] == 'Eres PREX.'
    assert ida['cuerpo']['tools'][0]['input_schema']['properties'] == {'detalle': {'type': 'boolean'}}
    assert 'temperature' not in ida['cuerpo'] and 'fallbacks' not in ida['cuerpo']

    mensajes += [mensaje, {'role': 'tool', 'tool_call_id': 'toolu_1', 'content': '80'}]
    mensaje2, _ = claude._lmstudio_completion_locked(mensajes, tools=HERRAMIENTAS)
    assert mensaje2['content'] == 'Tienes un 80 %.' and 'tool_calls' not in mensaje2
    vuelta = PETICIONES[1]['cuerpo']['messages']
    # El razonamiento vuelve tal cual, con su firma, y solo con los campos que mandó el servidor.
    assert vuelta[1]['content'][0] == {'type': 'thinking', 'thinking': '', 'signature': 'firma-xyz'}
    assert vuelta[1]['content'][1] == {'type': 'tool_use', 'id': 'toolu_1', 'name': 'get_battery', 'input': {'detalle': True}}
    assert vuelta[2]['content'] == [{'type': 'tool_result', 'tool_use_id': 'toolu_1', 'content': '80'}]


def test_respuesta_hablada_en_directo(claude):
    texto = ''.join(claude._lmstudio_stream_deltas([{'role': 'user', 'content': 'hola'}], 'claude-haiku-5-5'))
    assert texto == 'Batería al 80 %.'
    assert PETICIONES[0]['cuerpo']['stream'] is True


def test_opus_lleva_relevo(claude, monkeypatch):
    monkeypatch.setenv('PREX_CLAUDE_MODEL', 'claude-opus-5-5')
    claude._lmstudio_completion_locked([{"role": "user", "content": "hola"}])
    assert PETICIONES[0]['cuerpo']['fallbacks'] == 'default'
    assert 'server-side-fallback-2026-07-01' in PETICIONES[0]['cabeceras'].get('anthropic-beta', '')
