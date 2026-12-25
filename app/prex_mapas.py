"""Dónde están los mapas propios de la casa (OpenStreetMap): Nominatim, Overpass y OSRM.

Primero lo escrito en .env (PREX_NOMINATIM_URL, PREX_OVERPASS_URL, PREX_OSRM_URL). Si no hay nada, el módulo de mapas de
Knight OS: en este equipo o, por el enlace del nodo, en otro de la casa. Vacío: se usan los públicos.
"""
import os
import time

import requests

PUERTOS = {"NOMINATIM": (18080, 28080, "/status"),
           "OVERPASS": (18081, 28081, "/api/interpreter?data=%5Bout%3Ajson%5D%3Bout%20count%3B"),
           "OSRM": (18082, 28082, "/nearest/v1/driving/0,0")}
CADA_S = 300
_visto = {}


def _responde(url):
    try:
        return requests.get(url, timeout=1).status_code == 200
    except requests.RequestException:
        return False


def propio(cual, now=None):
    """Dirección (sin barra final) del servicio propio, o ''. Buscarlo cuesta poco y se hace cada 5 minutos."""
    puesto = os.getenv(f"PREX_{cual}_URL", "").strip().rstrip("/")
    if puesto:
        return puesto
    if os.getenv("PREX_MAPAS_AUTO", "true").lower() != "true":
        return ""
    now = time.monotonic() if now is None else now
    cuando, valor = _visto.get(cual, (None, ""))
    if cuando is None or now - cuando > CADA_S:
        aqui, enlace, salud = PUERTOS[cual]
        valor = next((u for u in (f"http://127.0.0.1:{aqui}", f"http://127.0.0.1:{enlace}") if _responde(u + salud)), "")
        _visto[cual] = (now, valor)
    return valor
