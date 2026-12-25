"""Local VoxCPM2 service: one persistent inference thread, no Gradio."""
import asyncio
import base64
import tempfile
from concurrent.futures import ThreadPoolExecutor
import io
import logging
import os
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.responses import Response, StreamingResponse
from pydantic import BaseModel, Field

app = FastAPI(title='PREX VoxCPM2')
worker = ThreadPoolExecutor(max_workers=1, thread_name_prefix='prex-voice')
model = None
busy = False
suspended = False


def release_model():
    global model
    import gc
    import torch
    model = None
    gc.collect()
    torch.cuda.empty_cache()


@app.post('/suspend')
async def suspend():
    global busy, suspended
    if busy:
        raise HTTPException(429, 'La voz esta ocupada')
    busy = True
    suspended = True
    try:
        await asyncio.shield(asyncio.get_running_loop().run_in_executor(worker, release_model))
        return {'loaded': False, 'suspended': True}
    finally:
        busy = False


@app.post('/resume')
async def resume():
    global suspended
    if busy:
        raise HTTPException(429, 'La voz esta ocupada')
    suspended = False
    return await warmup()

class Speech(BaseModel):
    text: str = Field(min_length=1, max_length=1200)
    reference_wav_path: str | None = None
    prompt_wav_path: str | None = None
    reference_audio_base64: str | None = Field(default=None, max_length=16*1024*1024)
    prompt_text: str = ''
    cfg_value: float = Field(default=3, ge=0, le=10)
    inference_timesteps: int = Field(default=10, ge=1, le=30)
    normalize: bool = False
    denoise: bool = False
    save_output: bool = False
    # A voice cloned from the dub at CFG 4.5 can come out above full scale, and a hard clip at ±1
    # distorts; each voice can be turned down, and the limiter rounds off what is left.
    gain: float = Field(default=1.0, gt=0, le=2)


def limit(chunk, gain=1.0, knee=0.85):
    """Gain, then a soft limiter: unchanged below the knee, approaching ±1 smoothly above it. Per sample,
    so streamed chunks join without steps."""
    import numpy as np
    x = np.asarray(chunk, dtype=np.float32) * gain
    over = np.abs(x) > knee
    x[over] = np.sign(x[over]) * (knee + (1 - knee) * np.tanh((np.abs(x[over]) - knee) / (1 - knee)))
    return x


def load_model():
    global model
    from voxcpm import VoxCPM
    if model is None:
        name = os.getenv('PREX_VOXCPM_MODEL') or 'openbmb/VoxCPM2'
        options = {
            'cache_dir': os.getenv('PREX_VOXCPM_CACHE') or None,
            'device': 'cuda', 'load_denoiser': False,
            'optimize': os.getenv('PREX_VOXCPM_COMPILE', 'false').lower() == 'true',
        }
        try:
            # What is on disk first: the library asks the internet even when it has the model, and on a
            # network without an answer it waits for minutes.
            model = VoxCPM.from_pretrained(name, local_files_only=True, **options)
        except RuntimeError:      # no GPU or no room in it: downloading would not help
            raise
        except Exception:
            model = VoxCPM.from_pretrained(name, **options)
    return model


_prompt_caches = {}


def _file_key(path):
    if not path:
        return None
    stat = Path(path).stat()
    return (str(Path(path).resolve()), stat.st_mtime_ns, stat.st_size)


def prompt_cache(current_model, request):
    """Encode each voice sample once instead of on every sentence. The key includes the file's
    mtime and size, so replacing a sample (KARR changed twice in one day) rebuilds it."""
    key = (_file_key(request.prompt_wav_path), request.prompt_text or None, _file_key(request.reference_wav_path))
    cache = _prompt_caches.get(key)
    if cache is None:
        if len(_prompt_caches) >= 8:
            _prompt_caches.clear()
        cache = current_model.tts_model.build_prompt_cache(
            prompt_text=request.prompt_text or None,
            prompt_wav_path=request.prompt_wav_path,
            reference_wav_path=request.reference_wav_path,
        )
        _prompt_caches[key] = cache
    return cache


def generate_chunks(request, streaming):
    """Yield float32 numpy chunks (one chunk when not streaming) using the cached prompt."""
    import re
    current_model = load_model()
    text = re.sub(r"\s+", " ", request.text.replace("\n", " ")).strip()
    result = current_model.tts_model._generate_with_prompt_cache(
        target_text=text, prompt_cache=prompt_cache(current_model, request),
        min_len=2, max_len=4096, inference_timesteps=request.inference_timesteps,
        cfg_value=request.cfg_value, retry_badcase=False, streaming=streaming,
    )
    try:
        for wav, _, _ in result:
            yield wav.squeeze(0).cpu().numpy()
    finally:
        result.close()


def synthesize(request):
    import soundfile as sf
    current_model = load_model()
    if request.reference_audio_base64:
        data=base64.b64decode(request.reference_audio_base64, validate=True)
        with tempfile.NamedTemporaryFile(suffix='.wav') as ref:
            ref.write(data);ref.flush()
            cloned=request.model_copy(update={'reference_wav_path':ref.name,'reference_audio_base64':None})
            return synthesize(cloned)
    import torch
    def generate():
        return next(generate_chunks(request, streaming=False))
    # The GPU is shared with LM Studio; cached blocks from the previous answer can be
    # enough to push a new synthesis out of memory. Free them and retry once.
    try:
        audio = generate()
    except torch.OutOfMemoryError:
        logging.warning('VoxCPM2 out of GPU memory; freeing cache and retrying once')
        torch.cuda.empty_cache()
        audio = generate()
    finally:
        torch.cuda.empty_cache()
    output = io.BytesIO()
    if float(abs(audio).max()) >= 0.99:   # the model clamps at ±1 itself: a lower gain cannot undo it
        logging.warning('VoxCPM2 satura (pico %.2f): bajar el volumen de la muestra de esa voz', float(abs(audio).max()))
    sf.write(output, limit(audio, request.gain), current_model.tts_model.sample_rate, format='WAV')
    return output.getvalue()

@app.get('/health')
def health():
    return {'status':'ok','model_id':'openbmb/VoxCPM2','supports_reference_audio':True,
            'loaded':model is not None,'busy':busy,'suspended':suspended,'device':'cuda'}


@app.post('/warmup')
async def warmup():
    """Load VoxCPM2 into GPU memory without generating disposable speech."""
    global busy
    if suspended:
        raise HTTPException(429, 'Voz suspendida durante vision')
    if model is not None:
        return {'status':'ok', 'loaded':True, 'device':'cuda'}
    if busy:
        raise HTTPException(429, 'VoxCPM2 ya se esta cargando')
    busy = True
    future = asyncio.get_running_loop().run_in_executor(worker, load_model)
    try:
        await asyncio.shield(future)
        return {'status':'ok', 'loaded':True, 'device':'cuda'}
    except Exception as exc:
        logging.exception('VoxCPM2 warmup failed')
        raise HTTPException(503, 'VoxCPM2 no pudo cargar el modelo') from exc
    finally:
        busy = False

def own_samples(request):
    """PREX may run on another computer, where the samples have another path: use the ones here with the same name."""
    root = Path(os.getenv('PREX_VOICE_REFERENCE_ROOT', str(Path(__file__).resolve().parents[1]/'app'/'private_voices'))).resolve()
    for field in ('reference_wav_path', 'prompt_wav_path'):
        path = getattr(request, field, None)
        if path and not Path(path).resolve().is_relative_to(root) and (root / Path(path).name).is_file():
            setattr(request, field, str(root / Path(path).name))


def validate(request):
    if request.reference_audio_base64:
        raise HTTPException(400, 'El streaming solo admite referencias del servidor')
    if not request.reference_wav_path and not request.prompt_wav_path:
        raise HTTPException(400, 'Falta referencia de voz')
    root = Path(os.getenv('PREX_VOICE_REFERENCE_ROOT', str(Path(__file__).resolve().parents[1]/'app'/'private_voices'))).resolve()
    for reference_path in (request.reference_wav_path, request.prompt_wav_path):
        if reference_path:
            reference = Path(reference_path).resolve()
            if not reference.is_relative_to(root) or not reference.is_file():
                raise HTTPException(400, 'Referencia de voz no permitida o inexistente')


@app.post('/v1/audio/speech/stream')
async def speech_stream(request: Speech):
    """Raw 16-bit mono PCM, sent while it is generated: the first words play in well under a
    second instead of after the whole sentence. X-Sample-Rate carries the rate."""
    global busy
    if busy or suspended:
        raise HTTPException(429, 'La voz está generando otra respuesta')
    own_samples(request)
    validate(request)
    import numpy as np
    current_model = await asyncio.get_running_loop().run_in_executor(worker, load_model)
    rate = current_model.tts_model.sample_rate
    busy = True
    loop = asyncio.get_running_loop()
    queue = asyncio.Queue()

    def produce():
        import torch
        try:
            peak = 0.0
            for chunk in generate_chunks(request, streaming=True):
                peak = max(peak, float(np.abs(chunk).max()))
                pcm = (limit(chunk, request.gain) * 32767).astype('<i2').tobytes()
                loop.call_soon_threadsafe(queue.put_nowait, pcm)
            if peak >= 0.99:
                logging.warning('VoxCPM2 satura (pico %.2f): bajar el volumen de la muestra de esa voz', peak)
        except Exception:
            logging.exception('VoxCPM2 streaming failed')
        finally:
            torch.cuda.empty_cache()
            loop.call_soon_threadsafe(queue.put_nowait, None)

    loop.run_in_executor(worker, produce)

    async def body():
        global busy
        try:
            while True:
                pcm = await queue.get()
                if pcm is None:
                    break
                yield pcm
        finally:
            busy = False

    return StreamingResponse(body(), media_type='audio/L16', headers={'X-Sample-Rate': str(rate)})


@app.post('/v1/audio/speech')
async def speech(request: Speech):
    global busy
    if busy or suspended:
        raise HTTPException(429, 'La voz está generando otra respuesta')
    own_samples(request)
    if request.reference_audio_base64:
        try:
            base64.b64decode(request.reference_audio_base64,validate=True)
        except ValueError as exc:
            raise HTTPException(400,'Referencia de audio inválida') from exc
    elif not request.reference_wav_path and not request.prompt_wav_path:
        raise HTTPException(400,'Falta referencia de voz')
    reference_paths = [path for path in (request.reference_wav_path, request.prompt_wav_path) if path]
    root = Path(os.getenv('PREX_VOICE_REFERENCE_ROOT', str(Path(__file__).resolve().parents[1]/'app'/'private_voices'))).resolve()
    if not request.reference_audio_base64:
        for reference_path in reference_paths:
            reference = Path(reference_path).resolve()
            if not reference.is_relative_to(root) or not reference.is_file():
                raise HTTPException(400, 'Referencia de voz no permitida o inexistente')
    busy = True
    future = asyncio.get_running_loop().run_in_executor(worker, synthesize, request)
    def release(_):
        global busy
        busy = False
    future.add_done_callback(release)
    try:
        audio = await asyncio.shield(future)
        return Response(audio, media_type='audio/wav')
    except Exception as exc:
        logging.exception('VoxCPM2 synthesis failed')
        raise HTTPException(503, 'VoxCPM2 no pudo generar audio; revisar el registro del servicio') from exc

if __name__ == '__main__':
    import uvicorn
    uvicorn.run(app, host='127.0.0.1', port=int(os.getenv('PREX_VOXCPM_PORT','17495')))
