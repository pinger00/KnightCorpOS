"""The voicebox streams its recording while the driver speaks, and Silero (the neural VAD Whisper
already uses) says when the sentence has ended.

The voicebox's own detector measured loudness against noise learnt in the first 0.7 s: in the car
the road was louder than its cap, so 19 of 45 sentences ran to the 12 s limit, «Hola, ¿estás ahí?»
included. A neural VAD tells a voice from the road whatever their levels. The start of speech is
still the voicebox's (it subtracts its own music, so sung lyrics do not open a turn); the end is
ours.
"""
import io
import threading
import time
from concurrent.futures import ThreadPoolExecutor

END_SILENCE_MS = 1000       # After the last voiced span (700 cut 5 of 18 sentences at 0.8-0.9 s pauses)
NO_VOICE_MS = 1500          # the voicebox heard a start but Silero never found a voice: noise
# Ending at 0.6 s of silence when the sentence «looked complete» would have cut 81 of 1,210 real sentences (the
# driver pauses between whole sentences). Instead, at 0.6 s the transcription starts early; if the driver goes on
# it is thrown away, if not it is ready when the 1 s arrives (Parakeet's ~0.33 s off every sentence).
SPECULATE_MS = 600
speculate = None            # set by prex_realtime: webm bytes -> (text, good enough)
_spec_pool = ThreadPoolExecutor(max_workers=1, thread_name_prefix="stt-adelantado")
_sessions = {}              # id -> {"at", "chunks": {seq: bytes}}
_lock = threading.Lock()
_vad_lock = threading.Lock()


def _decode(data):
    from faster_whisper.audio import decode_audio
    return decode_audio(io.BytesIO(data), sampling_rate=16000)


def _spans(audio):
    from faster_whisper.vad import VadOptions, get_speech_timestamps
    with _vad_lock:
        return get_speech_timestamps(audio, VadOptions(min_silence_duration_ms=200, speech_pad_ms=30,
                                                      min_speech_duration_ms=120))


def add_chunk(stream_id, seq, data, onset_ms):
    """Keep chunk `seq` of the recording; decide on what has arrived in order.

    -> {"heard_ms", "voice_ms", "ended", "reason"}. Chunks are a WebM stream: only a gap-free prefix
    (from chunk 0, which carries the header) can be decoded."""
    now = time.monotonic()
    with _lock:
        for old in [k for k, s in _sessions.items() if now - s["at"] > 60]:
            del _sessions[old]
        session = _sessions.setdefault(stream_id, {"at": now, "chunks": {}})
        session["at"] = now
        session["chunks"][int(seq)] = bytes(data)
        prefix = bytearray()
        n = 0
        while n in session["chunks"]:
            prefix += session["chunks"][n]
            n += 1
    if not prefix:
        return {"heard_ms": 0, "voice_ms": 0, "ended": False, "reason": "esperando el inicio"}
    try:
        audio = _decode(bytes(prefix))
    except Exception:   # a cut WebM frame at the end: wait for the next chunk
        return {"heard_ms": 0, "voice_ms": 0, "ended": False, "reason": "aún no decodificable"}
    spans = _spans(audio)
    result = decide(spans, len(audio) * 1000 // 16000, onset_ms)
    last = _last_voice(spans, onset_ms)
    with _lock:
        session = _sessions.get(stream_id)
        if session is not None and last is not None:
            session["last_voice"] = last
            if (speculate is not None and session.get("spec_key") != last and not result["ended"]
                    and result["heard_ms"] - last >= SPECULATE_MS):
                session["spec_key"] = last
                session["spec"] = _spec_pool.submit(speculate, bytes(prefix))
    return result


def _last_voice(spans, onset_ms):
    """End (ms) of the last voiced span after the voicebox's start of speech, as decide() counts it."""
    if onset_ms is None or onset_ms < 0:
        return None
    ends = [s["end"] // 16 for s in spans if s["end"] // 16 > onset_ms - 300]
    return ends[-1] if ends else None


def take_speculation(stream_id):
    """The early transcription, only if no voice came after it started; else None."""
    with _lock:
        session = _sessions.get(stream_id)
        if not session or session.get("spec") is None or session.get("spec_key") != session.get("last_voice"):
            return None
        return session["spec"]


def decide(spans, heard_ms, onset_ms):
    """Pure decision from Silero's spans (samples at 16 kHz), for tests."""
    voiced = [(s["start"] // 16, s["end"] // 16) for s in spans]
    after = [(a, b) for a, b in voiced if onset_ms is not None and onset_ms >= 0 and b > onset_ms - 300]
    voice_ms = sum(b - a for a, b in after)
    result = {"heard_ms": heard_ms, "voice_ms": voice_ms, "ended": False, "reason": ""}
    if onset_ms is None or onset_ms < 0:
        result["reason"] = "sin inicio de voz"
    elif not after:
        if heard_ms - onset_ms >= NO_VOICE_MS:
            result.update(ended=True, reason="sin voz")
    elif heard_ms - after[-1][1] >= END_SILENCE_MS:
        result.update(ended=True, reason="fin de frase")
    return result


def recording(stream_id, count):
    """The whole recording if chunks 0..count-1 all arrived, else None (the voicebox then uploads it)."""
    with _lock:
        session = _sessions.pop(stream_id, None)
    if not session or count < 1 or any(n not in session["chunks"] for n in range(count)):
        return None
    return b"".join(session["chunks"][n] for n in range(count))


def finish(stream_id):
    with _lock:
        _sessions.pop(stream_id, None)


def reset_for_tests():
    with _lock:
        _sessions.clear()
