"""Claude (API de Anthropic) como cerebro de PREX, para equipos sin tarjeta gráfica.

Apagado por defecto. Se enciende con PREX_LLM_PROVIDER=claude y la clave en ANTHROPIC_API_KEY (o un perfil de
`ant auth login`). El resto de PREX sigue hablando en el formato de LM Studio (mensajes y herramientas al estilo
OpenAI); aquí se traduce ida y vuelta, así que nada más cambia.

- Modelo: PREX_CLAUDE_MODEL (por defecto claude-haiku-5-5, el más rápido; claude-opus-5-6 si se quiere más cabeza). Esfuerzo: PREX_CLAUDE_EFFORT (por defecto «low»:
  es una conversación de voz y lo que manda es contestar rápido).
- Con Opus/Sonnet/Fable, si Claude rechaza una petición por sus filtros, el servidor de Anthropic la repite con
  otro modelo (fallbacks «default»), en vez de dejar a PREX mudo. Haiku no tiene ese relevo.
- Siguen necesitando LM Studio (en modo Claude fallan con un error controlado, sin tumbar PREX): la cámara del
  Kinect y el juego de gestos. La limpieza nocturna de memorias sí va por Claude (usa _lmstudio_completion).
- El razonamiento de Claude (bloques «thinking») tiene que volver tal cual en la vuelta de una herramienta: se
  guarda aquí por id de llamada y se devuelve al reconstruir ese mensaje.
"""
import json
import logging
import os
from pathlib import Path
import threading
from collections import OrderedDict

log = logging.getLogger('app.main')

MODELO_POR_DEFECTO = 'claude-haiku-5-5'   # el más rápido y barato; para más cabeza, claude-opus-5-6
# Solo estos admiten el relevo automático si rechazan (Haiku 5.5 no lo tiene).
_CON_RELEVO = ('claude-opus-5-6', 'claude-sonnet-5-6', 'claude-opus-5-5', 'claude-opus-5', 'claude-sonnet-5-5', 'claude-fable-5-2', 'claude-fable-5-1')
_BETAS = ['server-side-fallback-2026-07-01']
_cliente = None
_cliente_lock = threading.Lock()
_bloques_por_llamada = OrderedDict()   # id de tool_use -> contenido original del mensaje de Claude
_MAX_GUARDADOS = 200


def activo():
    return os.getenv('PREX_LLM_PROVIDER', 'lmstudio').strip().lower() == 'claude'


def modelo():
    return os.getenv('PREX_CLAUDE_MODEL', '').strip() or MODELO_POR_DEFECTO


def _client():
    global _cliente
    with _cliente_lock:
        if _cliente is None:
            import anthropic
            _cliente = anthropic.Anthropic(timeout=90.0)
        return _cliente


def _texto(contenido):
    if isinstance(contenido, str):
        return contenido
    if isinstance(contenido, list):
        return '\n'.join(p.get('text', '') for p in contenido if isinstance(p, dict) and p.get('type') == 'text')
    return '' if contenido is None else str(contenido)


def _partes_usuario(contenido):
    """Texto e imágenes (data URL de la cámara) del mensaje del conductor al formato de Claude."""
    if not isinstance(contenido, list):
        return _texto(contenido)
    partes = []
    for p in contenido:
        if not isinstance(p, dict):
            continue
        if p.get('type') == 'text':
            partes.append({'type': 'text', 'text': p.get('text', '')})
        elif p.get('type') == 'image_url':
            url = (p.get('image_url') or {}).get('url', '')
            if url.startswith('data:') and ';base64,' in url:
                tipo, datos = url[5:].split(';base64,', 1)
                partes.append({'type': 'image', 'source': {'type': 'base64', 'media_type': tipo, 'data': datos}})
    return partes or ''


def convertir_mensajes(mensajes):
    """Mensajes al estilo OpenAI -> (system, messages) de Claude."""
    sistema, salida = [], []
    for m in mensajes:
        rol = m.get('role')
        if rol == 'system':
            # Claude lleva las instrucciones aparte; las de mitad de conversación (avisos de Guardián, etc.) se
            # suman al final, que es donde ya pesaban más.
            sistema.append(_texto(m.get('content')))
        elif rol == 'user':
            salida.append({'role': 'user', 'content': _partes_usuario(m.get('content'))})
        elif rol == 'assistant':
            llamadas = m.get('tool_calls') or []
            original = next((_bloques_por_llamada[c.get('id')] for c in llamadas if c.get('id') in _bloques_por_llamada), None)
            if original is not None:
                salida.append({'role': 'assistant', 'content': original})
                continue
            bloques = []
            texto = _texto(m.get('content'))
            if texto.strip():
                bloques.append({'type': 'text', 'text': texto})
            for c in llamadas:
                funcion = c.get('function') or {}
                try:
                    argumentos = json.loads(funcion.get('arguments') or '{}')
                except ValueError:
                    argumentos = {}
                bloques.append({'type': 'tool_use', 'id': c.get('id') or f"llamada-{len(bloques)}",
                                'name': funcion.get('name', ''), 'input': argumentos if isinstance(argumentos, dict) else {}})
            if bloques:
                salida.append({'role': 'assistant', 'content': bloques})
        elif rol == 'tool':
            resultado = {'type': 'tool_result', 'tool_use_id': m.get('tool_call_id', ''), 'content': _texto(m.get('content'))}
            # Varios resultados seguidos van en un solo mensaje del usuario (así Claude sigue llamando en paralelo).
            if salida and salida[-1]['role'] == 'user' and isinstance(salida[-1]['content'], list) \
                    and all(b.get('type') == 'tool_result' for b in salida[-1]['content']):
                salida[-1]['content'].append(resultado)
            else:
                salida.append({'role': 'user', 'content': [resultado]})
    # Claude exige empezar por el usuario.
    while salida and salida[0]['role'] != 'user':
        salida.pop(0)
    return '\n\n'.join(s for s in sistema if s.strip()), salida


def convertir_herramientas(herramientas):
    salida = []
    for h in herramientas or []:
        f = (h or {}).get('function') or {}
        if not f.get('name'):
            continue
        esquema = f.get('parameters') or {'type': 'object', 'properties': {}}
        salida.append({'name': f['name'], 'description': f.get('description', ''), 'input_schema': esquema})
    return salida


def _eleccion(tool_choice):
    # Los Opus y Sonnet actuales no admiten forzar herramienta («any»/«tool»): se deja en «auto».
    return {'type': 'none'} if tool_choice == 'none' else {'type': 'auto'}


def _parametros(mensajes, herramientas=None, tool_choice='auto', max_tokens=1000):
    sistema, msgs = convertir_mensajes(mensajes)
    p = {'model': modelo(), 'max_tokens': max(int(max_tokens or 0), 1024), 'messages': msgs,
         'output_config': {'effort': os.getenv('PREX_CLAUDE_EFFORT', 'low').strip() or 'low'}}
    if p['model'] in _CON_RELEVO:
        p.update(betas=_BETAS, fallbacks='default')
    if sistema:
        p['system'] = sistema
    tools = convertir_herramientas(herramientas)
    if tools:
        p['tools'] = tools
        p['tool_choice'] = _eleccion(tool_choice)
    return p


def _a_mensaje(respuesta):
    """Respuesta de Claude -> mensaje al estilo OpenAI que PREX ya sabe leer."""
    if respuesta.stop_reason == 'refusal':
        log.warning('Claude: petición rechazada (%s)', getattr(respuesta.stop_details, 'category', None))
    textos, llamadas = [], []
    for b in respuesta.content:
        if b.type == 'text':
            textos.append(b.text)
        elif b.type == 'tool_use':
            llamadas.append({'id': b.id, 'type': 'function',
                             'function': {'name': b.name, 'arguments': json.dumps(b.input, ensure_ascii=False)}})
    if llamadas:
        original = [b.to_dict() for b in respuesta.content]
        for c in llamadas:
            _bloques_por_llamada[c['id']] = original
        while len(_bloques_por_llamada) > _MAX_GUARDADOS:
            _bloques_por_llamada.popitem(last=False)
    mensaje = {'role': 'assistant', 'content': ''.join(textos)}
    if llamadas:
        mensaje['tool_calls'] = llamadas
    uso = respuesta.usage
    log.info('Claude %s: entrada %s, salida %s tokens', respuesta.model, uso.input_tokens, uso.output_tokens)
    return mensaje


def completion(mensajes, herramientas=None, tool_choice='auto', max_tokens=1000):
    parametros = _parametros(mensajes, herramientas, tool_choice, max_tokens)
    respuesta = _client().beta.messages.create(**parametros)
    if respuesta.stop_reason == 'max_tokens':      # se ha quedado a medias: otra vez, con sitio de sobra
        log.warning('Claude: respuesta cortada a los %s tokens; se repite con más', parametros['max_tokens'])
        respuesta = _client().beta.messages.create(**{**parametros, 'max_tokens': 4 * parametros['max_tokens']})
        if respuesta.stop_reason == 'max_tokens':
            # Ni una frase a medias dicha como entera, ni una orden al coche con los datos cortados
            raise RuntimeError('Respuesta cortada por el límite del modelo')
    return _a_mensaje(respuesta), respuesta.model


def stream_deltas(mensajes, max_tokens=1000):
    with _client().beta.messages.stream(**_parametros(mensajes, max_tokens=max_tokens)) as stream:
        for texto in stream.text_stream:
            if texto:
                yield texto
        final = stream.get_final_message()
    if final.stop_reason == 'max_tokens':
        raise RuntimeError('Respuesta cortada por el límite del modelo')
    if final.stop_reason == 'tool_use':
        raise RuntimeError('Herramienta inesperada durante conversación en streaming')


def disponible():
    """¿Hay credenciales? (no gasta: no llama al modelo)."""
    if os.getenv('ANTHROPIC_API_KEY', '').strip() or os.getenv('ANTHROPIC_AUTH_TOKEN', '').strip():
        return True
    # Sesión de «ant auth login»: la carpeta sola, vacía, no es una credencial
    carpeta = Path(os.getenv('ANTHROPIC_CONFIG_DIR') or '~/.config/anthropic').expanduser()
    try:
        return any(f.stat().st_size > 2 for sub in ('credentials', 'configs') for f in (carpeta / sub).glob('*.json'))
    except OSError:
        return False
