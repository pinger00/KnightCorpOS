"""Bring PREX's model back when LM Studio loses it while PREX is running.

run.py loads the model only at start. If LM Studio is closed later, PREX would hear the driver but answer
nothing. When it finds no model, it starts LM Studio's server if it is down and loads LMSTUDIO_MODEL with
run.py's budget (context, one parallel slot).

It never fights a deliberate swap: not while the night model or a camera observation owns the GPU, not more than
once a minute, and only with PREX_LMSTUDIO_MANAGED (the same switch run.py uses). A model the driver loaded by
hand counts as loaded, so this only acts when there is none.
"""
import logging
import os
import subprocess
import threading
import time
from pathlib import Path

import requests

log = logging.getLogger('app.main')
ESPERA_S = 60.0
_lock = threading.Lock()
_ultimo = {'t': None}


def _activado():
    return os.getenv('PREX_LMSTUDIO_MANAGED', 'false').strip().lower() in {'1', 'true', 'yes', 'si', 'sí', 'on'}


def _gpu_libre():
    """True with both GPU locks taken by this thread (reentrant), so a swap cannot start mid-load; caller releases."""
    from app import prex_memory, prex_model_swap
    if prex_memory._sleep_model.get('id'):
        return None
    tomados = []
    for lk in (prex_model_swap.lock, prex_memory._gpu_lock):
        if not lk.acquire(blocking=False):
            for t in tomados:
                t.release()
            return None
        tomados.append(lk)
    return tomados


def rescatar(url, now=time.monotonic, run=subprocess.run, gpu_libre=None):
    """Try once to get the configured model loaded. True if a load was attempted and succeeded."""
    if not _activado():
        return False
    modelo = os.getenv('LMSTUDIO_MODEL', '').strip()
    lms = os.getenv('PREX_LMS_BIN') or str(Path.home() / '.lmstudio/bin/lms')
    if not modelo or not Path(lms).is_file():
        return False
    if not _lock.acquire(blocking=False):
        return False   # another thread is already at it
    try:
        if _ultimo['t'] is not None and now() - _ultimo['t'] < ESPERA_S:
            return False
        tomados = (gpu_libre or _gpu_libre)()
        if tomados is None:
            return False
        _ultimo['t'] = now()
        try:
            try:
                requests.get(f'{url}/v1/models', timeout=2).raise_for_status()
            except requests.RequestException:
                log.warning('LM Studio no responde: arranco su servidor')
                run([lms, 'server', 'start'], capture_output=True, text=True, timeout=60)
            log.warning('LM Studio sin modelo: cargo %s', modelo)
            r = run([lms, 'load', modelo, '-c', os.getenv('PREX_LMSTUDIO_CONTEXT', '8192'),
                     '--parallel', os.getenv('PREX_LMSTUDIO_PARALLEL', '1'), '--identifier', modelo, '-y'],
                    capture_output=True, text=True, timeout=300)
            ok = r.returncode == 0
            log.warning('LM Studio: %s %s', modelo, 'cargado de nuevo' if ok else f'no se pudo cargar ({(r.stderr or "").strip()[-200:]})')
            return ok
        except (OSError, subprocess.TimeoutExpired) as exc:
            log.warning('LM Studio: no se pudo recuperar el modelo (%s)', exc)
            return False
        finally:
            for t in tomados:
                t.release()
    finally:
        _lock.release()
