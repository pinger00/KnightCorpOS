"""Every real phrase, kept for good: «the more real phrases we have, the better it will answer».

The runtime log rotates at 1 MB and keeps three files, so phrases older than a few weeks were lost. This
copies the lines that matter for testing (what was heard by each transcriber, the question, the intent,
the tools and the answer) to an append-only JSONL that never rotates. It stays on this PC, like the
recordings in stt-debug. tools/frases_historico.py fills it from the old logs and replays it.
"""
import json
import logging
import os
import re
import threading
from pathlib import Path

CORPUS = Path(os.getenv("PREX_CORPUS") or Path(__file__).resolve().parents[2] / "server-data" / "frases" / "frases-reales.jsonl")

# Message prefix -> kind. Order matters: the first match wins.
KINDS = (
    ("Pregunta perfil=", "pregunta"),
    ("Parakeet (", "parakeet"),
    ("Whisper para comparar", "whisper"),
    ("Whisper no esperado", "whisper"),
    ("Whisper portátil", "whisper"),
    ("Whisper local", "whisper"),
    ("Whisper descartado", "whisper"),
    ("Voces:", "voces"),
    ("Intención:", "intencion"),
    ("LM Studio solicita herramienta", "herramienta"),
    ("Orden directa sin modelo", "herramienta"),
    ("Búsqueda directa sin modelo", "herramienta"),
    ("Voicebox router:", "herramienta"),
    ("Voicebox navegador:", "herramienta"),
    ("Fallo en herramienta", "fallo"),
    ("Sin herramienta para", "fallo"),
    ("LM Studio respuesta", "respuesta"),
)
LOG_LINE = re.compile(r"^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2},\d{3}) - app\.main - \w+ - (.*)$")


def kind_of(message):
    return next((kind for prefix, kind in KINDS if message.startswith(prefix)), None)


class CorpusHandler(logging.Handler):
    """Appends the phrase-related lines of app.main to CORPUS."""

    def __init__(self, path=CORPUS):
        super().__init__(logging.INFO)
        self.path = Path(path)
        self._lock = threading.Lock()
        self.setFormatter(logging.Formatter("%(asctime)s"))

    def emit(self, record):
        if record.name != "app.main":
            return
        try:
            message = record.getMessage()
            kind = kind_of(message)
            if not kind:
                return
            line = json.dumps({"t": self.formatter.formatTime(record) + f",{int(record.msecs):03d}",
                               "tipo": kind, "msg": message}, ensure_ascii=False)
            with self._lock:
                self.path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                with self.path.open("a", encoding="utf-8") as out:
                    out.write(line + "\n")
        except Exception:
            self.handleError(record)


def install(root=None):
    root = root or logging.getLogger()
    if not any(isinstance(h, CorpusHandler) for h in root.handlers):
        root.addHandler(CorpusHandler())
