"""Consulta local del Tesla Alerts Dictionary distribuido con Guardián.

Los textos originales se conservan para trazabilidad. Las notas en castellano
son explicaciones propias y sólo se incluyen cuando han sido revisadas.
"""

from __future__ import annotations

import json
import re
from functools import lru_cache
from pathlib import Path
from typing import Any


DATA_FILE = Path(__file__).with_name("data") / "tesla_alerts_dictionary.json"
SOURCE_NAME = "Tesla Alerts Dictionary · core-hacked"
SOURCE_URL = "https://github.com/core-hacked/tesla-alerts-dictionary"

REVIEWED_SPANISH: dict[str, str] = {
    "di_u001": "Para engranar una marcha hay que pisar el pedal de freno.",
    "di_u002": "El inversor impidió cambiar de marcha porque no se cumplía alguna condición de velocidad, posición o acelerador.",
    "di_u006": "El vehículo se aparcó automáticamente para evitar que se desplazara sin conductor.",
    "epb_u003": "Se aplicó el freno de estacionamiento dinámico o de emergencia.",
    "thc_u0005": "La refrigeración del habitáculo se limitó temporalmente porque el coche priorizaba otra demanda térmica, por ejemplo la batería durante una carga rápida.",
    "gtw_w182": "La ayuda de aparcamiento no estaba disponible en ese momento.",
    "mcu_w004": "Se detectó un problema de respuesta en la pantalla táctil de la unidad multimedia. Si la pantalla funciona ahora y el aviso no vuelve a aparecer, queda como antecedente; si reaparece o deja de responder, conviene reiniciar la pantalla y solicitar revisión.",
}

LOCALES = ("es", "ca", "eu", "gl", "en")
SYSTEMS = {
    "di": {"es": "Inversor de tracción", "ca": "Inversor de tracció", "eu": "Trakzio-inbertsorea", "gl": "Inversor de tracción", "en": "Drive inverter"},
    "bms": {"es": "Gestión de batería", "ca": "Gestió de bateria", "eu": "Bateriaren kudeaketa", "gl": "Xestión da batería", "en": "Battery management"},
    "thc": {"es": "Control térmico", "ca": "Control tèrmic", "eu": "Kontrol termikoa", "gl": "Control térmico", "en": "Thermal control"},
    "epb": {"es": "Freno de estacionamiento", "ca": "Fre d'estacionament", "eu": "Aparkatzeko balazta", "gl": "Freo de estacionamento", "en": "Electronic parking brake"},
    "gtw": {"es": "Pasarela del vehículo", "ca": "Passarel·la del vehicle", "eu": "Ibilgailuaren pasabidea", "gl": "Pasarela do vehículo", "en": "Vehicle gateway"},
    "vcfront": {"es": "Control frontal del vehículo", "ca": "Control frontal del vehicle", "eu": "Ibilgailuaren aurrealdeko kontrola", "gl": "Control frontal do vehículo", "en": "Vehicle front controller"},
    "vcright": {"es": "Control derecho del vehículo", "ca": "Control dret del vehicle", "eu": "Ibilgailuaren eskuineko kontrola", "gl": "Control dereito do vehículo", "en": "Vehicle right controller"},
    "vcleft": {"es": "Control izquierdo del vehículo", "ca": "Control esquerre del vehicle", "eu": "Ibilgailuaren ezkerreko kontrola", "gl": "Control esquerdo do vehículo", "en": "Vehicle left controller"},
    "app": {"es": "Aplicación y conectividad", "ca": "Aplicació i connectivitat", "eu": "Aplikazioa eta konektibitatea", "gl": "Aplicación e conectividade", "en": "Application and connectivity"},
    "adsp": {"es": "Sistema de audio", "ca": "Sistema d'àudio", "eu": "Audio-sistema", "gl": "Sistema de audio", "en": "Audio system"},
    "mcu": {"es": "Pantalla y unidad multimedia", "ca": "Pantalla i unitat multimèdia", "eu": "Pantaila eta multimedia-unitatea", "gl": "Pantalla e unidade multimedia", "en": "Screen and media unit"},
}

TERMS = {
    "fault": {"es": "fallo", "ca": "avaria", "eu": "akatsa", "gl": "avaría", "en": "fault"},
    "failure": {"es": "fallo", "ca": "avaria", "eu": "huts egitea", "gl": "avaría", "en": "failure"},
    "error": {"es": "error", "ca": "error", "eu": "errorea", "gl": "erro", "en": "error"},
    "limited": {"es": "limitado", "ca": "limitat", "eu": "mugatuta", "gl": "limitado", "en": "limited"},
    "unavailable": {"es": "no disponible", "ca": "no disponible", "eu": "ez dago erabilgarri", "gl": "non dispoñible", "en": "unavailable"},
    "denied": {"es": "denegado", "ca": "denegat", "eu": "ukatu da", "gl": "denegado", "en": "denied"},
    "shift": {"es": "cambio de marcha", "ca": "canvi de marxa", "eu": "martxa-aldaketa", "gl": "cambio de marcha", "en": "gear shift"},
    "brake": {"es": "freno", "ca": "fre", "eu": "balazta", "gl": "freo", "en": "brake"},
    "battery": {"es": "batería", "ca": "bateria", "eu": "bateria", "gl": "batería", "en": "battery"},
    "charge": {"es": "carga", "ca": "càrrega", "eu": "karga", "gl": "carga", "en": "charging"},
    "charging": {"es": "carga", "ca": "càrrega", "eu": "karga", "gl": "carga", "en": "charging"},
    "port": {"es": "puerto", "ca": "port", "eu": "ataka", "gl": "porto", "en": "port"},
    "voltage": {"es": "voltaje", "ca": "tensió", "eu": "tentsioa", "gl": "tensión", "en": "voltage"},
    "temperature": {"es": "temperatura", "ca": "temperatura", "eu": "tenperatura", "gl": "temperatura", "en": "temperature"},
    "thermal": {"es": "térmico", "ca": "tèrmic", "eu": "termikoa", "gl": "térmico", "en": "thermal"},
    "cooling": {"es": "refrigeración", "ca": "refrigeració", "eu": "hoztea", "gl": "refrixeración", "en": "cooling"},
    "cabin": {"es": "habitáculo", "ca": "habitacle", "eu": "kabinaren", "gl": "habitáculo", "en": "cabin"},
    "hvac": {"es": "climatización", "ca": "climatització", "eu": "klimatizazioa", "gl": "climatización", "en": "HVAC"},
    "park": {"es": "aparcamiento", "ca": "aparcament", "eu": "aparkatzea", "gl": "aparcamento", "en": "park"},
    "assist": {"es": "asistencia", "ca": "assistència", "eu": "laguntza", "gl": "asistencia", "en": "assist"},
    "sensor": {"es": "sensor", "ca": "sensor", "eu": "sentsore", "gl": "sensor", "en": "sensor"},
    "communication": {"es": "comunicación", "ca": "comunicació", "eu": "komunikazioa", "gl": "comunicación", "en": "communication"},
    "can": {"es": "red CAN", "ca": "xarxa CAN", "eu": "CAN sarea", "gl": "rede CAN", "en": "CAN bus"},
    "software": {"es": "software", "ca": "programari", "eu": "softwarea", "gl": "software", "en": "software"},
    "touch": {"es": "táctil", "ca": "tàctil", "eu": "ukipen", "gl": "táctil", "en": "touch"},
    "screen": {"es": "pantalla", "ca": "pantalla", "eu": "pantaila", "gl": "pantalla", "en": "screen"},
    "hardware": {"es": "hardware", "ca": "maquinari", "eu": "hardwarea", "gl": "hardware", "en": "hardware"},
    "left": {"es": "izquierdo", "ca": "esquerre", "eu": "ezkerrekoa", "gl": "esquerdo", "en": "left"},
    "right": {"es": "derecho", "ca": "dret", "eu": "eskuinekoa", "gl": "dereito", "en": "right"},
    "pt": {"es": "prioridad térmica", "ca": "prioritat tèrmica", "eu": "lehentasun termikoa", "gl": "prioridade térmica", "en": "thermal priority"},
}


def _words(value: str) -> list[str]:
    spaced = re.sub(r"([A-Z]+)([A-Z][a-z])", r"\1 \2", value)
    spaced = re.sub(r"([a-z])([A-Z])", r"\1 \2", spaced).replace("-", " ")
    return [word.lower() for word in re.split(r"[^A-Za-z0-9]+", spaced) if word]


def automatic_translation(code: str, locale: str) -> str:
    """Readable local summary for every code; never presented as an official text."""
    key = dictionary_key(code) or ""
    system, _, remainder = key.partition("_")
    identifier = str(code).split("_", 2)[-1] if "_" in str(code) else str(code)
    terms = [TERMS.get(word, {}).get(locale, word) for word in _words(identifier)]
    subject = SYSTEMS.get(system, {}).get(locale, system.upper())
    templates = {
        "es": "{subject} · aviso {key}: {terms}.",
        "ca": "{subject} · avís {key}: {terms}.",
        "eu": "{subject} · {key} abisua: {terms}.",
        "gl": "{subject} · aviso {key}: {terms}.",
        "en": "{subject} · alert {key}: {terms}.",
    }
    return templates.get(locale, templates["es"]).format(subject=subject, key=key or code, terms=" ".join(terms) or remainder or code)


def translations_for(code: str) -> dict[str, str]:
    key = dictionary_key(code) or ""
    translations = {locale: automatic_translation(code, locale) for locale in LOCALES}
    if key in REVIEWED_SPANISH:
        translations["es"] = REVIEWED_SPANISH[key]
    return translations


@lru_cache(maxsize=1)
def _entries() -> dict[str, dict[str, str]]:
    if not DATA_FILE.exists():
        return {}
    payload = json.loads(DATA_FILE.read_text(encoding="utf-8"))
    rows = payload.get("entries", {}) if isinstance(payload, dict) else {}
    return rows if isinstance(rows, dict) else {}


def dictionary_key(code: str | None) -> str | None:
    """Map a full Tessie code (``DI_u002_shiftDenied``) to its dictionary key."""
    match = re.match(r"^([^_]+_[waeu]\d+)", str(code or ""), flags=re.IGNORECASE)
    return match.group(1).lower() if match else None


def lookup_alert(code: str | None) -> dict[str, Any] | None:
    key = dictionary_key(code)
    entry = _entries().get(key or "")
    if not entry:
        return None
    return {
        "source": SOURCE_NAME,
        "source_url": SOURCE_URL,
        "license": "GPL-3.0-only",
        "key": key,
        "title": entry.get("title") or code,
        "definition_original": entry.get("description") or "",
        "translation_es": REVIEWED_SPANISH.get(key or ""),
        "translations": translations_for(str(code or entry.get("title") or "")),
        "translation_status": "automatic",
    }


def enrich_alert_groups(groups: list[dict[str, Any]]) -> list[dict[str, Any]]:
    for group in groups:
        if isinstance(group, dict):
            group["community_dictionary"] = lookup_alert(group.get("code"))
    return groups
