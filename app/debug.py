import logging
from logging.handlers import RotatingFileHandler
from pathlib import Path

# Configurar el logging básico
logging.basicConfig(level=logging.INFO,
                    format='%(asctime)s - %(name)s - %(levelname)s - %(message)s')

# El servidor se inicia desde un lanzador sin terminal persistente. Conservamos
# un registro pequeño para poder diagnosticar una orden de voz real sin perder
# los eventos del navegador entre reinicios.
import os
# PREX_RUNTIME_LOG lets the tests write elsewhere: their fake logins and replies filled the
# real log and looked like real events when reviewing it.
_runtime_log = Path(os.getenv('PREX_RUNTIME_LOG') or Path(__file__).resolve().parents[1] / 'instance' / 'prex-runtime.log')
_runtime_log.parent.mkdir(parents=True, exist_ok=True)
_root = logging.getLogger()
if not any(isinstance(handler, RotatingFileHandler) and getattr(handler, 'baseFilename', '') == str(_runtime_log) for handler in _root.handlers):
    _handler = RotatingFileHandler(_runtime_log, maxBytes=1_000_000, backupCount=2, encoding='utf-8')
    _handler.setFormatter(logging.Formatter('%(asctime)s - %(name)s - %(levelname)s - %(message)s'))
    _root.addHandler(_handler)

# Crear un logger
logger = logging.getLogger(__name__)

# Real phrases are also kept for good, outside the rotation (prex_corpus).
from app import prex_corpus
prex_corpus.install(_root)
