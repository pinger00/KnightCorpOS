"""Parakeet next to Whisper.

On the 18 sentences trip, Parakeet TDT 0.6b v3 (int8, this PC's CPU) took 0.1-0.35 s where the laptop's Whisper took
2.7-3.1 s, with about the same accuracy: it fixed «explicaré» -> «explícale» and a line Whisper turned into
Icelandic, but returned nothing for mixed voices and heard «KITT» as «Git». So both run at once: Parakeet's sentence
is used when it has words enough, otherwise PREX waits for Whisper. It has no Catalan, no prompt and no confidence
score, which is why Whisper stays for those cases.
"""
import io
import os
import re
import threading
from pathlib import Path

from app.prex_idiomas import IDIOMAS

MODEL_DIR = Path(os.getenv("PREX_PARAKEET_DIR", str(Path(__file__).resolve().parents[2] / "models" / "stt"
                                                     / "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8")))
LANGUAGES = {"es", *(set(IDIOMAS) & {"bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "uk"})}   # the ones Parakeet v3 hears
MIN_WORDS = 2               # «Bien, yo creo» came back empty and «¿Se está llamando? No.» as «No.»: ask Whisper
# A sentence ending in one of these was cut short: «Ámbar, ¿por qué?» came back as «Ambar porque» and
# «¿No? Eso es importante.» as «No es importante y», so Whisper decides.
_DANGLING = {"y", "o", "que", "porque", "pero", "en", "de", "del", "la", "el", "los", "las", "a", "al", "con",
             "por", "para", "un", "una", "como", "si", "ni", "mi", "tu", "su"}
_recognizer = None
_lock = threading.Lock()

# Names Parakeet cannot know (no prompt or vocabulary): «Hola Git», «Kaititi» (TTS test).
_NAMES = [(re.compile(r"\b(?:git|kitt|kiti|kitti|kaititi|keiti|kid)\b", re.IGNORECASE), "KITT"),   # «Kid»
          (re.compile(r"\b(?:kar|karr)\b", re.IGNORECASE), "KARR"),
          (re.compile(r"\b(?:prex|ex|tex|trex|plex)\s?p[iy]lot[eo]?\b", re.IGNORECASE), "PrexPilot"),   # «TrexPylote» # «Expilot», «Tex/Trex/Plex Pilot»
          (re.compile(r"\b(?:prex|plex|brex)\b", re.IGNORECASE), "PREX"),   # «Hola Plex», «¿Sigues ahí, Brex?»
          (re.compile(r"\bon\s+mask\b", re.IGNORECASE), "Elon Musk"),
          # «San Boy», «Samboy», «Samboide Llobrega»
          (re.compile(r"\bsamboide\b", re.IGNORECASE), "Sant Boi de"),
          (re.compile(r"\b(?:sa[mn]t?\s?bo[iy])\b", re.IGNORECASE), "Sant Boi"),
          (re.compile(r"\bllobrega\b", re.IGNORECASE), "Llobregat")]


def enabled():
    return os.getenv("PREX_STT_PARAKEET", "true").lower() == "true" and (MODEL_DIR / "tokens.txt").exists()


def _load():
    global _recognizer
    if _recognizer is None:
        import sherpa_onnx
        m = str(MODEL_DIR) + "/"
        _recognizer = sherpa_onnx.OfflineRecognizer.from_transducer(
            encoder=m + "encoder.int8.onnx", decoder=m + "decoder.int8.onnx", joiner=m + "joiner.int8.onnx",
            tokens=m + "tokens.txt", model_type="nemo_transducer",
            num_threads=int(os.getenv("PREX_PARAKEET_THREADS", "4")))
    return _recognizer


def warm():
    """Load the model at start-up (a few seconds) so the first sentence after a restart is not the slow one."""
    if enabled():
        with _lock:
            _load()


def fix_names(text):
    for pattern, name in _NAMES:
        text = pattern.sub(name, text)
    return text


def _decode(audio):
    with _lock:
        recognizer = _load()
        stream = recognizer.create_stream()
        stream.accept_waveform(16000, audio)
        recognizer.decode_stream(stream)
        return fix_names(stream.result.text.strip())


def _trim(audio):
    """Only the voice: the silence around it cut to 0.2 s, the level raised to half scale and 0.5 s of silence on each
    side. After a second of silence, or with a soft voice, Parakeet hears nothing in short sentences and PREX would
    have to wait for Whisper."""
    import numpy as np
    a = np.asarray(audio, dtype=np.float32)
    if a.size == 0:
        return a, 0.0
    energy = np.convolve(a ** 2, np.ones(320) / 320, "same")
    loud = np.flatnonzero(energy > max(float(energy.max()) * 0.02, 1e-6))
    if loud.size == 0:
        return a, 0.0
    voice = a[max(0, loud[0] - 3200):min(a.size, loud[-1] + 3200)]
    peak = float(np.abs(voice).max())
    if peak > 0:
        voice = voice * (0.5 / peak)
    pad = np.zeros(8000, dtype=np.float32)
    return np.concatenate([pad, voice, pad]), (loud[-1] - loud[0]) / 16000


def transcribe(content):
    """WebM bytes -> Parakeet's sentence, names fixed ("" when it heard nothing)."""
    return transcribe_checked(content)[0]


def transcribe_checked(content, language="es"):
    """WebM bytes -> (sentence, good enough to use without waiting for Whisper). If the recording as it is gives too
    little, a second pass on the voice alone ([_trim], ~0.2 s more) usually hears it."""
    from faster_whisper.audio import decode_audio
    audio = decode_audio(io.BytesIO(content), sampling_rate=16000)
    text = _decode(audio)
    if good_enough(text, language):
        return text, True
    voice, seconds = _trim(audio)
    if short_answer(text, seconds):
        return text, True
    second = _decode(voice) if seconds > 0 else ""
    if language != "es":
        return (second, True) if good_enough(second, language) else (text, False)
    if short_answer(second, seconds) or _sure_second(second, seconds):
        return second, True
    return text, False


def _sure_second(text, seconds):
    """The second pass is stricter: no English word at all («Yeah, no cryo» for «Bien, yo creo») and at least one
    word per second of voice (a long recording that comes back as «No. No.» lost most of it)."""
    words = re.findall(r"\w+", text.lower())
    return good_enough(text) and not any(w in _ENGLISH for w in words) and len(words) >= seconds


# One-word answers that are enough on their own, only when the voice itself was short: a long recording that
# comes back as «No.» has lost something.
_SHORT = {"sí", "si", "no", "vale", "hola", "gracias", "correcto", "venga", "perfecto", "claro", "exacto", "genial",
          "vamos", "adelante", "ok", "okey", "bien", "también"}


def short_answer(text, seconds):
    words = re.findall(r"\w+", text.lower())
    return len(words) == 1 and words[0] in _SHORT and 0 < seconds <= 1.2


# Parakeet picks the language by itself and sometimes answers in English: «Voy a hablar con KITT» came back
# as «We have that.». So Whisper (forced to Spanish) decides. Words that are never Spanish; an English song
# title inside a Spanish sentence stays at half or less. («has» and «he» are left out: «has hablado», «he
# dicho».)
_ENGLISH = {"the", "we", "have", "that", "you", "your", "is", "are", "was", "were", "it", "its", "what",
            "this", "with", "i", "my", "they", "there", "be", "just", "and", "of", "to", "she", "not",
            "yes", "will", "would", "how", "where", "when", "why", "who", "our", "us",
            # «Hola, música» came back as «And out again»; «come», «van», «red» are Spanish too.
            "out", "again", "in", "on", "at", "up", "all", "so", "get", "go", "now", "for", "but", "or", "if",
            "about", "know", "like", "back", "here", "then", "them", "some", "could", "want", "see", "look",
            "think", "well", "way", "because", "let", "yeah", "from", "by", "had", "him", "her", "his", "an",
            "give", "something", "okay"}   # «Give me something» por «¿Qué mensaje hay?»


# Parakeet turns noise and car audio into short English phrases («That's the same.», «Alright, easy.»), while
# Whisper hears its own hallucinations, which PREX already drops. A phrase with no Spanish word or accent at all
# waits for Whisper; it hardly ever delays a real one.
_SPANISH = set("""el la los las lo le les un una unos unas que de del y o en por con para a al es son está están estás
    estoy eres soy hay no sí si me te se nos mi tu su yo tú él ella qué cómo cuándo dónde quién cuál ya muy más pero pues
    porque bueno vale hola adiós gracias venga vamos ver eso esto este esta ese esa aquí ahí allí ahora bien mal pon ponme
    quita abre cierra sube baja activa desactiva siguiente anterior música canción batería coche carga cargar clima puerta
    maletero ventanas kitt karr prex dime oye mira tengo tiene tienes hace hacer va voy vas dice di sabes sé todo nada algo
    otra otro también
    puedes puede prepara preparar apaga apagar enciende encender revisa revisarlo mira pásame pasa cambia cambiar
    sigues sigue estamos vamos quiero quieres necesito llevas llega llegar falta queda dirección automática auto
    radar turbina persecución modo velocidad cuánto cuánta cuántos alguna alguno alerta avisos aviso avisas""".split())


def _sounds_spanish(text, words):
    return any(w in _SPANISH for w in words) or re.search(r"[áéíóúñü¿¡]", text.lower()) is not None


_DANGLING_EN = {"and", "or", "the", "a", "an", "to", "of", "but", "so", "because", "that", "with", "for", "my", "your"}


def good_enough(text, language="es"):
    words = re.findall(r"\w+", text.lower())
    if language != "es":   # no Spanish/English filter: it is meant to be another language
        return len(words) >= MIN_WORDS and (language != "en" or words[-1] not in _DANGLING_EN)
    if words and sum(w in _ENGLISH for w in words) > len(words) / 2:
        return False
    if len(words) >= 2 and not _sounds_spanish(text, words):
        return False
    return len(words) >= MIN_WORDS and words[-1] not in _DANGLING
