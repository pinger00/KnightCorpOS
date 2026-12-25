"""La voz en línea, contra un servidor de mentira que habla como la interfaz Realtime de OpenAI."""
import base64
import json
import socket
import threading

import pytest
from wsproto import ConnectionType, WSConnection
from wsproto.events import AcceptConnection, Ping, RejectConnection, Request, TextMessage

from app import prex_realtime as rt
from app import prex_voz_nube as nube

AUDIO = bytes(range(256)) * 200


@pytest.fixture
def openai(monkeypatch):
    visto = {'modo': 'bien', 'mensajes': [], 'autorizacion': '', 'ruta': ''}
    puerta = socket.create_server(('127.0.0.1', 0))

    def atender(con):
        ws = WSConnection(ConnectionType.SERVER)

        def di(m):
            texto = json.dumps(m)   # en dos fragmentos, como puede llegar por la red
            con.sendall(ws.send(TextMessage(data=texto[:9], message_finished=False)) + ws.send(TextMessage(data=texto[9:])))
        with con:
            while datos := con.recv(65536):
                ws.receive_data(datos)
                for e in ws.events():
                    if isinstance(e, Request):
                        visto['autorizacion'] = dict(e.extra_headers).get(b'authorization', b'').decode()
                        visto['ruta'] = e.target
                        if visto['modo'] == 'clave':
                            con.sendall(ws.send(RejectConnection(status_code=401)))
                            return
                        con.sendall(ws.send(AcceptConnection()) + ws.send(Ping(b'x')))
                        di({'type': 'session.created'})
                    elif isinstance(e, TextMessage):
                        m = json.loads(e.data)
                        visto['mensajes'].append(m)
                        if m['type'] == 'session.update':
                            di({'type': 'session.updated'})
                        elif visto['modo'] == 'saldo':
                            di({'type': 'response.done', 'response': {'status': 'failed', 'status_details': {'error': {'message': 'quota'}}}})
                        else:
                            for i in range(0, len(AUDIO), 10000):
                                if visto['modo'] == 'corte' and i:
                                    di({'type': 'error', 'error': {'message': 'se corta'}})
                                    return
                                di({'type': 'response.output_audio.delta', 'delta': base64.b64encode(AUDIO[i:i + 10000]).decode()})
                            di({'type': 'response.done', 'response': {'status': 'completed'}})

    def servir():
        while True:
            try:
                con, _ = puerta.accept()
            except OSError:
                return
            threading.Thread(target=atender, args=(con,), daemon=True).start()
    threading.Thread(target=servir, daemon=True).start()
    monkeypatch.setenv('OPENAI_REALTIME_WS_URL', f'ws://127.0.0.1:{puerta.getsockname()[1]}/v1/realtime')
    monkeypatch.setenv('OPENAI_API_KEY', 'sk-prueba')
    monkeypatch.setenv('PREX_TTS_MANAGED', 'false')
    monkeypatch.setattr(rt, '_find_voxcpm_url', lambda: None)
    monkeypatch.setattr(nube, '_vista', None)
    yield visto
    puerta.close()


def test_lee_el_texto_tal_cual(openai):
    assert b''.join(nube.hablar('La batería está al 80 por ciento.', 'kitt')) == AUDIO
    sesion, respuesta = openai['mensajes']
    assert openai['autorizacion'] == 'Bearer sk-prueba' and openai['ruta'].endswith('?model=gpt-realtime-2.1-mini')
    assert sesion['session']['audio']['output'] == {'format': {'type': 'audio/pcm', 'rate': 24000}, 'voice': 'cedar'}
    assert respuesta['response']['input'][0]['content'][0]['text'] == 'La batería está al 80 por ciento.'


@pytest.mark.parametrize('modo', ['clave', 'saldo'])
def test_un_fallo_sale_antes_de_hablar(openai, client, modo):
    openai['modo'] = modo
    with pytest.raises(nube.ErrorVozNube):
        nube.hablar('Hola')
    r = client.post('/api/local-tts/stream', json={'text': 'Hola', 'profile': 'prex'})
    assert r.status_code == 502 and 'saldo' in r.json['error']


def test_el_voicebox_la_usa_sin_voz_clonada(openai, client):
    estado = client.get('/api/local-tts/status?profile=prex').json
    assert estado['ok'] and estado['engine'] == 'OpenAI' and estado['installed']
    r = client.post('/api/local-tts/stream', json={'text': 'Hola', 'profile': 'prex', 'codec': 'pcm'})
    assert r.status_code == 200 and r.data == AUDIO and r.headers['X-Sample-Rate'] == '24000'
    r = client.post('/api/local-tts', json={'text': 'Hola', 'profile': 'prex'})
    assert r.status_code == 200 and r.data[:4] == b'RIFF' and r.data.endswith(AUDIO)


def test_la_voz_elegida_en_el_voicebox(openai, client):
    for pedida, usada in (('verse', 'verse'), ('inventada', 'marin')):
        openai['mensajes'].clear()
        assert client.post('/api/local-tts', json={'text': 'Hola', 'profile': 'prex', 'voice': pedida}).status_code == 200
        assert openai['mensajes'][0]['session']['audio']['output']['voice'] == usada


def test_la_voz_clonada_va_primero(openai, monkeypatch):
    assert nube.hace_falta(None)
    assert not nube.hace_falta('http://127.0.0.1:17495')
    assert not nube.hace_falta(None)                    # acaba de contestar: un corte no manda el texto fuera
    monkeypatch.setattr(nube, '_vista', nube._vista - nube.RECIENTE - 1)
    assert nube.hace_falta(None)                        # lleva rato apagada
    monkeypatch.setenv('PREX_TTS_MANAGED', 'true')      # la arranca este equipo: se la espera
    assert not nube.hace_falta(None)


def test_sin_clave_se_escribe(openai, client, monkeypatch):
    monkeypatch.setenv('OPENAI_API_KEY', '')
    estado = client.get('/api/local-tts/status?profile=prex').json
    assert not estado['ok'] and estado['installed'] is False


def test_solo_openai(openai, client, monkeypatch):
    monkeypatch.setattr(rt, '_lmstudio_loaded_model', lambda *a, **k: None)
    monkeypatch.setenv('PREX_LMSTUDIO_MANAGED', 'false')
    assert client.get('/api/lmstudio/status').json['only_openai'] is True
    monkeypatch.setenv('PREX_LMSTUDIO_MANAGED', 'true')  # el cerebro de casa aún puede estar cargando
    assert client.get('/api/lmstudio/status').json['only_openai'] is False


def test_la_voz_de_otro_equipo_que_tarda(monkeypatch):
    pedidas = []

    def sonda(url, timeout=0.25):
        pedidas.append(timeout)
        return timeout >= 2
    monkeypatch.setenv('VOXCPM_URL', 'http://127.0.0.1:27495')
    monkeypatch.setenv('PREX_TTS_MANAGED', 'false')
    monkeypatch.setattr(nube, '_vista', None)
    monkeypatch.setattr(rt, '_voz_a_fondo_at', None)
    monkeypatch.setattr(rt, '_probe_voxcpm', sonda)
    assert rt._find_voxcpm_url() == 'http://127.0.0.1:27495' and pedidas == [0.25, 2]
    assert rt._find_voxcpm_url() is None and pedidas == [0.25, 2, 0.25]      # apagada, no frena cada frase
    nube.hace_falta('http://127.0.0.1:27495')
    assert rt._find_voxcpm_url() and pedidas[-1] == 2                        # si contestó hace poco, sí se insiste


@pytest.mark.parametrize('codec', ['pcm', 'opus'])
def test_un_corte_a_media_frase_se_nota(openai, client, codec):
    openai['modo'] = 'corte'
    with pytest.raises(nube.ErrorVozNube):
        client.post('/api/local-tts/stream', json={'text': 'Hola', 'profile': 'prex', 'codec': codec}).data
