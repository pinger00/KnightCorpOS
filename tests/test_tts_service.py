import asyncio
import threading
from tts import server

def test_synthesis_calls_share_one_thread(monkeypatch,tmp_path):
    ref=tmp_path/'voice.wav';ref.write_bytes(b'test')
    monkeypatch.setenv('PREX_VOICE_REFERENCE_ROOT',str(tmp_path))
    ids=[]
    def fake(request):
        ids.append(threading.get_ident());return b'RIFF-test'
    monkeypatch.setattr(server,'synthesize',fake)
    async def exercise():
        for _ in range(4):
            response=await server.speech(server.Speech(text='Hola',reference_wav_path=str(ref)))
            assert response.body==b'RIFF-test'
        assert not server.busy
    asyncio.run(exercise())
    assert len(set(ids))==1

def test_outside_reference_is_rejected(monkeypatch,tmp_path):
    import pytest
    from fastapi import HTTPException
    monkeypatch.setenv('PREX_VOICE_REFERENCE_ROOT',str(tmp_path/'allowed'))
    outside=tmp_path/'secret';outside.write_text('private')
    with pytest.raises(HTTPException) as exc:
        asyncio.run(server.speech(server.Speech(text='Hola',reference_wav_path=str(outside))))
    assert exc.value.status_code==400


def test_busy_requests_are_rejected(monkeypatch,tmp_path):
    import pytest
    from fastapi import HTTPException
    monkeypatch.setattr(server,'busy',True)
    with pytest.raises(HTTPException) as exc:
        asyncio.run(server.speech(server.Speech(text='Hola',reference_wav_path='unused')))
    assert exc.value.status_code==429

def test_encoded_reference_contract(monkeypatch):
    import base64
    monkeypatch.setattr(server,'synthesize',lambda request:b'RIFF-test')
    request=server.Speech(text='Hola',reference_audio_base64=base64.b64encode(b'WAV').decode())
    assert asyncio.run(server.speech(request)).body==b'RIFF-test'
