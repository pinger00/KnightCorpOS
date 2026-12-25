"""Who is speaking: recognise each person by voice, learn new ones by asking «¿Quién habla?», ignore the
car's navigation voice and tell the song's lyrics apart from a person.

Voiceprints are biometric data: they stay on this PC (instance/voces.json, mode 600) and are learnt
only after the person says their name. CAM++ (3D-Speaker, run with sherpa-onnx) gave the widest margin
between voices of the models compared (same voice 0.75 on average, different 0.37) at ~15-35 ms per
sentence.
"""
import json
import logging
import os
import re
import threading
import time
import unicodedata
from pathlib import Path

import numpy as np
from app.prex_casa import LLAMAR, casa

log = logging.getLogger("app.main")

MODEL = os.getenv("PREX_SPEAKER_MODEL", str(Path(__file__).resolve().parents[2] / "models" / "speaker"
                                            / "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"))
STORE = Path(os.getenv("PREX_SPEAKER_STORE", str(Path(__file__).resolve().parents[1] / "instance" / "voces.json")))
GPS = "GPS"
MATCH = float(os.getenv("PREX_SPEAKER_MATCH", "0.55"))    # this voice is that person
MARGIN = 0.08                                             # ...and clearly not the second best
NEW = float(os.getenv("PREX_SPEAKER_NEW", "0.40"))        # below this for everyone: a voice never heard
LEARN = 0.65               # confident matches are kept, so each voice also gets learnt in the car's noise
MIN_SPEECH_S = 1.0         # shorter clips give unreliable voiceprints: no name, no question
ASK_SPEECH_S = 1.5
MAX_PER_VOICE = 30
ASK_EVERY_S = 180          # «¿Quién habla?» at most every 3 minutes
PENDING_S = 120            # an unknown voice can be named for 2 minutes after it spoke

_lock = threading.Lock()
_extractor = None
_voices = None             # {name: [embedding, ...]}
_recent = []               # [(monotonic, text, result)] of the last transcriptions
_pending = None            # {"at", "embeddings"} of the last unknown voice
_last_ask = float("-inf")   # no 0: el reloj cuenta desde que se enciende el equipo, y los 3 primeros minutos no preguntaría


def _load():
    global _voices
    if _voices is None:
        try:
            data = json.loads(STORE.read_text(encoding="utf-8"))
            _voices = {name: [np.asarray(e, dtype=np.float32) for e in items] for name, items in data.items()}
        except (OSError, ValueError):
            _voices = {}
    return _voices


def _save():
    STORE.parent.mkdir(parents=True, exist_ok=True)
    tmp = STORE.with_suffix(".tmp")
    tmp.write_text(json.dumps({n: [[round(float(x), 5) for x in e] for e in items] for n, items in _voices.items()}),
                   encoding="utf-8")
    os.chmod(tmp, 0o600)
    tmp.replace(STORE)


def _add(name, embeddings):
    items = _load().setdefault(name, [])
    items.extend(embeddings)
    del items[:-MAX_PER_VOICE]
    _save()


def _embedding(audio_bytes):
    """Voiceprint of the speech in a recording (silence and pauses removed) and its speech seconds."""
    global _extractor
    import io
    from faster_whisper.audio import decode_audio
    from faster_whisper.vad import VadOptions, get_speech_timestamps
    audio = decode_audio(io.BytesIO(audio_bytes), sampling_rate=16000)
    spans = get_speech_timestamps(audio, VadOptions(min_silence_duration_ms=300, speech_pad_ms=100))
    speech = np.concatenate([audio[s["start"]:s["end"]] for s in spans]) if spans else audio[:0]
    seconds = len(speech) / 16000
    if seconds < MIN_SPEECH_S:
        return None, seconds
    import sherpa_onnx
    with _lock:
        if _extractor is None:
            _extractor = sherpa_onnx.SpeakerEmbeddingExtractor(
                sherpa_onnx.SpeakerEmbeddingExtractorConfig(model=MODEL, num_threads=2))
        stream = _extractor.create_stream()
        stream.accept_waveform(16000, speech)
        stream.input_finished()
        vector = np.asarray(_extractor.compute(stream), dtype=np.float32)
    return vector / (np.linalg.norm(vector) or 1.0), seconds


def _scores(embedding):
    """Mean of the 3 best similarities with each known voice, best first."""
    scores = []
    for name, items in _load().items():
        sims = sorted((float(embedding @ e) for e in items), reverse=True)[:3]
        if sims:
            scores.append((sum(sims) / len(sims), name))
    return sorted(scores, reverse=True)


def identify(audio_bytes):
    """{"kind": person|gps|new|unsure, "name", "score", "seconds"}; never raises (identification is optional)."""
    try:
        embedding, seconds = _embedding(audio_bytes)
    except Exception as exc:  # model missing, undecodable audio: PREX works as before
        log.warning("Voces: no se pudo calcular la huella (%s)", exc)
        return {"kind": "unsure", "name": None, "score": None, "seconds": 0.0}
    result = {"kind": "unsure", "name": None, "score": None, "seconds": round(seconds, 1), "embedding": embedding}
    if embedding is None:
        return result
    scores = _scores(embedding)
    best, name = scores[0] if scores else (0.0, None)
    second = scores[1][0] if len(scores) > 1 else 0.0
    result["score"] = round(best, 2)
    if name and best >= MATCH and best - second >= MARGIN:
        result.update(kind="gps" if name == GPS else "person", name=name)
        if name != GPS:
            ausencia = _visto(_CALLED.get(name, name))
            if ausencia and ausencia >= AUSENCIA_S:
                _ausencias[name] = ausencia   # kept until PREX next answers this person
        if best >= LEARN:
            _add(name, [embedding])
    elif best < NEW:
        result["kind"] = "new"
    return result


def known_people():
    """Names of the people whose voice PREX knows (not the navigation voice), plus how the driver likes to be called."""
    try:
        with _lock:
            names = [n for n in _load() if n != GPS]
    except Exception:
        names = []
    return sorted({_CALLED.get(n, n) for n in names} | {casa("%CONDUCTOR%")}, key=len, reverse=True)


def learn_gps(result):
    """The text filter recognised the navigation's words: keep its voice so it is ignored by voice too."""
    if result.get("embedding") is not None and result.get("kind") != "person":
        _add(GPS, [result["embedding"]])


AUSENCIA_S = 5 * 24 * 3600   # from this long without hearing someone, PREX may mention it


def _visto(name, now=None):
    """Note that name spoke now; returns the seconds since the previous time (None the first time)."""
    now = time.time() if now is None else now
    vistas_path = STORE.with_name("voces-vistas.json")   # {name: wall time last heard}
    try:
        vistas = json.loads(vistas_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        vistas = {}
    antes = vistas.get(name)
    vistas[name] = round(now)
    try:
        tmp = vistas_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(vistas, ensure_ascii=False), encoding="utf-8")
        os.chmod(tmp, 0o600)
        os.replace(tmp, vistas_path)
    except OSError:
        log.warning("Voces: no se pudo guardar cuándo se oyó a %s", name, exc_info=True)
    return None if antes is None else now - antes


def _hace(segundos):
    dias = round(segundos / 86400)
    if dias >= 14:
        return f"{round(dias / 7)} semanas"
    return f"{dias} días"


_ausencias = {}   # {name: seconds unheard} not yet mentioned
def remember(text, result):
    """Keep what was heard so the chat turn for the same text knows who said it."""
    now = time.monotonic()
    _recent[:] = [r for r in _recent if now - r[0] < 120][-9:] + [(now, str(text).strip(), result)]


def heard(text):
    text = str(text).strip()
    for at, said, result in reversed(_recent):
        if said == text and time.monotonic() - at < 120:
            return result
    return None


_NOT_NAMES = {"yo", "el", "ella", "nadie", "alguien", "un", "una", "tu", "usted", "aqui", "este", "esta", "eso",
              "kitt", "karr", "prex", "gps", "navegador", "radio", "cancion", "musica", "vale", "si", "no", "nada",
              "hola", "gracias", "claro", "bueno", "perdon", "vamos", "venga", "ok", "que", "quien",
              # «¿Verdad?» (con la radio en inglés de fondo) quedó guardada como la voz de «Verdad».
              "verdad", "perfecto", "exacto", "correcto", "genial", "adelante", "tambien", "ahora", "mira", "oye",
              "espera", "dime", "vale", "okey", "vaya", "ya", "pues", "entonces", "hombre", "tio", "tia", "crack"}


def _plain(text):
    return unicodedata.normalize("NFKD", text.lower()).encode("ascii", "ignore").decode()


def name_in(text):
    """«Soy Marta», «Me llamo Laura», «Es Marta», «Habla Alex» or just «Marta.» -> the name, else None.
    Whisper writes names capitalised: «es verdad» or «habla bajo» are not names."""
    words = re.findall(r"[A-Za-zÁÉÍÓÚÜÑáéíóúüñ]+", str(text))
    plain = [_plain(w) for w in words]
    candidate = None
    for i, w in enumerate(plain[:-1]):
        nxt = words[i + 1]
        if w in {"soy", "llamo"} or (w in {"es", "habla"} and i <= 1 and nxt[:1].isupper()):
            candidate = nxt
            break
    if candidate is None and len(words) == 1 and "?" not in str(text):   # «¿Verdad?» pregunta, no se presenta
        candidate = words[0]
    if not candidate or _plain(candidate) in _NOT_NAMES or len(candidate) < 2:
        return None
    name = candidate[:1].upper() + candidate[1:].lower()
    return _CALLED.get(name, name)


# What each person likes to be called («no me llames Alejandro, llámame Álex»).
_CALLED = dict(LLAMAR)


def _copiloto_a_bordo():
    """Quien va de acompañante puede no querer hablar con PREX: con copiloto, nunca se pregunta «¿quién habla?»."""
    try:
        from app.prex_ofertas import _fresco
        from app.prex_salpicadero import FUSION
        return bool(_fresco(FUSION.foto().get("campos", {}), "beltPassenger", 30))
    except Exception:
        log.debug("Voces: sin dato del cinturón del copiloto", exc_info=True)
        return False


def turn_context(question, now_playing):
    """System-prompt lines about who is speaking and whether to ask, plus whether to offer tools."""
    global _pending, _last_ask
    result = heard(question)
    if not result:
        return "", True   # typed or unmatched text: as before
    now = time.monotonic()
    name = name_in(question)
    if name and _pending and now - _pending["at"] < PENDING_S and name != GPS:
        _add(name, _pending["embeddings"])
        log.info("Voces: aprendida la voz de %s (%d muestras)", name, len(_pending["embeddings"]))
        _pending = None
        return (f"\nVOCES: acabas de aprender a reconocer la voz de {name}. Díselo en una frase breve y con tu "
                f"estilo; a partir de ahora sabrás cuándo habla {name}.\n"), False
    kind = result["kind"]
    if kind == "person":
        nota = (f"\nQUIÉN HABLA: por la voz, quien te habla ahora es {result['name']}. Dirígete a {result['name']}; "
                "no lo confundas con otra persona.\n")
        ausencia = _ausencias.pop(result["name"], None)
        if ausencia and ausencia >= AUSENCIA_S:
            nota += (f"HACÍA TIEMPO: no oías a {result['name']} desde hace {_hace(ausencia)}. Si viene a cuento, "
                     "díselo con naturalidad y con tu estilo (por ejemplo, que hacía tiempo que no sabías nada de "
                     f"{result['name']} y cómo le va); una sola vez, sin inventar qué ha hecho.\n")
        return nota, True
    if kind == "new":
        if isinstance(now_playing, dict) and now_playing.get("playing"):
            title = str(now_playing.get("title") or "").strip()[:120]
            song = f" («{title}»)" if title else ""
            return (f"\nCANCIÓN: lo que has oído no es una persona: parece la letra de la canción que suena{song}. "
                    "Si te apetece, comenta la letra en una frase con tu estilo; no la trates como una pregunta ni "
                    "como una orden.\n"), False
        if _pending and now - _pending["at"] < PENDING_S:
            _pending["embeddings"].append(result["embedding"])
            _pending["at"] = now
        elif result["seconds"] >= ASK_SPEECH_S:
            _pending = {"at": now, "embeddings": [result["embedding"]]}
        if _pending and now - _last_ask > ASK_EVERY_S and not _copiloto_a_bordo():
            _last_ask = now
            return ("\nVOZ NUEVA: no reconoces la voz de quien te habla. Responde a lo que dice y, al final, "
                    "pregúntale con tu estilo quién habla, para recordar su voz. No uses ningún nombre.\n"), True
        return "\nQUIÉN HABLA: no reconoces esta voz; no uses ningún nombre.\n", True
    return "", True


def reset_for_tests():
    global _voices, _pending, _last_ask
    _voices, _pending, _last_ask = None, None, float("-inf")
    _recent.clear()
    _ausencias.clear()
