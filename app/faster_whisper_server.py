import hmac
import os
import re
import logging
import tempfile
import threading
import unicodedata
from pathlib import Path

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.concurrency import run_in_threadpool
from faster_whisper import WhisperModel


app = FastAPI(title="PREX Faster Whisper")
# When this service runs on another machine of the home network (the laptop), the PREX server sends
# this shared key; without it any device on the network could use the GPU.
# Only needed when listening beyond this machine: the PC's own copy (127.0.0.1) inherits the same .env.
ACCESS_TOKEN = (os.getenv("PREX_WHISPER_TOKEN", "").strip()
                if os.getenv("PREX_WHISPER_HOST", "127.0.0.1") not in ("127.0.0.1", "localhost") else "")


@app.middleware("http")
async def require_token(request, call_next):
    if ACCESS_TOKEN and request.url.path != "/health" and not hmac.compare_digest(
            request.headers.get("X-Prex-Token", "").encode(), ACCESS_TOKEN.encode()):
        from fastapi.responses import JSONResponse
        return JSONResponse({"detail": "No autorizado"}, status_code=401)
    return await call_next(request)
MODEL_SIZE = os.getenv("PREX_WHISPER_MODEL", "small")
DEVICE = os.getenv("PREX_WHISPER_DEVICE", "cpu")
COMPUTE_TYPE = os.getenv("PREX_WHISPER_COMPUTE", "int8")
_model = None
MAX_AUDIO_BYTES = 25 * 1024 * 1024
_model_lock = threading.Lock()
_transcription_lock = threading.Lock()
logger = logging.getLogger("prex.stt")


def plain_text(value):
    normalized = unicodedata.normalize("NFKD", str(value).lower())
    return "".join(char for char in normalized if not unicodedata.combining(char))


NOISE_TRANSCRIPTS = {
    "suscribete",
    "subtitulos por la comunidad de amara.org",
    "subtitulos realizados por la comunidad de amara.org",
}


def transcription_options(language="es", prompt=None):
    """Options for audio already delimited by the browser voice detector."""
    return {
        "language": language or "es",
        "task": "transcribe",
        # 1 on the PC's CPU (speed); the laptop's GPU runs 5, which fixes many short-phrase errors.
        "beam_size": max(1, int(os.getenv("PREX_WHISPER_BEAM", "1"))),
        "best_of": 3,
        "temperature": 0.0,
        # Applying VAD again removed quiet beginnings such as "pon" and "para".
        "vad_filter": False,
        "condition_on_previous_text": False,
        # PREX sends its vocabulary with each request, so the laptop and the PC use the same one.
        "initial_prompt": prompt or os.getenv("PREX_WHISPER_INITIAL_PROMPT") or None,
    }


def get_model():
    global _model
    if _model is None:
        with _model_lock:
            if _model is None:
                options = {"device": DEVICE, "compute_type": COMPUTE_TYPE, "num_workers": 1,
                           "cpu_threads": max(2, int(os.getenv("PREX_WHISPER_THREADS", "4")))}
                try:
                    # What is on disk first: the library asks the internet even when it has the model,
                    # and on a network without an answer that takes more than three minutes.
                    _model = WhisperModel(MODEL_SIZE, local_files_only=True, **options)
                except Exception as exc:
                    logger.info("Whisper is not complete on disk (%s): downloading it", type(exc).__name__)
                    _model = WhisperModel(MODEL_SIZE, **options)
    return _model


@app.get("/health")
def health():
    return {
        "ok": True,
        "engine": "faster-whisper",
        "model": MODEL_SIZE,
        "device": DEVICE,
        "compute_type": COMPUTE_TYPE,
        "loaded": _model is not None,
    }


@app.post("/warmup")
def warmup():
    """Force-load the Whisper model into memory."""
    try:
        model = get_model()
        return {"ok": True, "loaded": True, "model": MODEL_SIZE, "device": DEVICE}
    except Exception as exc:
        logger.error("Whisper warmup failed: %s", exc)
        raise HTTPException(status_code=503, detail="No se pudo cargar el modelo Whisper") from exc


@app.post("/unload")
def unload():
    """Free the model (the PC's copy is not needed while the laptop's Whisper answers)."""
    global _model
    # Same order as /transcribe (transcription lock, then model lock): the reverse could deadlock
    # with a request loading the model (review).
    with _transcription_lock, _model_lock:
        _model = None
    import gc
    gc.collect()
    return {"ok": True, "loaded": False}


@app.post("/transcribe")
async def transcribe(
    file: UploadFile = File(...),
    language: str = Form("es"),
    capture_ms: int | None = Form(None),
    speech_onset_ms: int | None = Form(None),
    prompt: str | None = Form(None),
):
    if not _transcription_lock.acquire(blocking=False):
        raise HTTPException(status_code=429, detail="Faster Whisper ya esta procesando audio")
    # The client's file name only hints the container; keep a safe, short extension.
    suffix = Path(file.filename or "audio.webm").suffix.lower()
    if not re.fullmatch(r"\.[a-z0-9]{1,5}", suffix):
        suffix = ".webm"
    if not re.fullmatch(r"[a-z]{2}", language or ""):
        language = "es"
    path = None
    try:
        content = await file.read(MAX_AUDIO_BYTES + 1)
        if not content:
            raise HTTPException(status_code=400, detail="La grabacion esta vacia")
        if len(content) > MAX_AUDIO_BYTES:
            raise HTTPException(status_code=413, detail="La grabacion es demasiado larga")
        with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as temp:
            temp.write(content)
            path = temp.name
        # Decode and transcribe in a worker thread: done inline it blocked the event loop, so even
        # /health went unanswered during a long phrase and PREX could think the laptop was down.
        def run():
            segs, inf = get_model().transcribe(path, **transcription_options(language, (prompt or '')[:400] or None))
            return list(segs), inf
        try:
            detected, info = await run_in_threadpool(run)
        except Exception as exc:  # corrupt or non-audio upload: a clear 422, not a 500
            logger.info("Audio no decodificable: %s", type(exc).__name__)
            raise HTTPException(status_code=422, detail="El audio no se pudo decodificar") from exc
        text = " ".join(segment.text.strip() for segment in detected).strip()
        if not text:
            raise HTTPException(status_code=422, detail="No se ha detectado voz")

        speech_duration = sum(max(0.0, segment.end - segment.start) for segment in detected)
        weighted_logprob = sum(
            segment.avg_logprob * max(0.01, segment.end - segment.start)
            for segment in detected
        ) / max(0.01, speech_duration)
        max_no_speech = max((segment.no_speech_prob for segment in detected), default=1.0)
        normalized_text = plain_text(text).strip(" .,!¡?¿")

        # Evita mandar al LLM palabras inventadas a partir de golpes, musica o silencio.
        if speech_duration < 0.35:
            raise HTTPException(status_code=422, detail="La voz detectada es demasiado corta")
        if normalized_text in NOISE_TRANSCRIPTS and max_no_speech > 0.35:
            raise HTTPException(status_code=422, detail="Ruido descartado por transcripcion espuria")
        if max_no_speech > 0.60:
            raise HTTPException(status_code=422, detail="No se ha detectado voz fiable")
        if weighted_logprob < -0.75 and max_no_speech > 0.40:
            raise HTTPException(status_code=422, detail="La transcripcion no es suficientemente fiable")

        logger.info(
            "STT aceptado: %r (captura=%sms, inicio=%sms, voz=%.2fs, logprob=%.2f, no_speech=%.2f)",
            text,
            capture_ms,
            speech_onset_ms,
            speech_duration,
            weighted_logprob,
            max_no_speech,
        )
        return {
            "text": text,
            "language": info.language,
            "duration": info.duration,
            "speech_duration": round(speech_duration, 3),
            "avg_logprob": round(weighted_logprob, 3),
            "no_speech_prob": round(max_no_speech, 3),
        }
    finally:
        if path:
            Path(path).unlink(missing_ok=True)
        _transcription_lock.release()


if __name__ == "__main__":
    import uvicorn
    from urllib.parse import urlsplit
    endpoint = urlsplit(os.getenv("FASTER_WHISPER_URL", "http://127.0.0.1:17494"))
    host = os.getenv("PREX_WHISPER_HOST", "127.0.0.1")
    if host not in ("127.0.0.1", "localhost") and not ACCESS_TOKEN:
        raise SystemExit("PREX_WHISPER_TOKEN es obligatorio para escuchar fuera de este equipo")
    uvicorn.run(app, host=host, port=endpoint.port or 17494, log_level="info")
