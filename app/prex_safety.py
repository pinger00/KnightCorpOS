"""Safety incidents the driver reports (a tyre with a bulge), kept until they say they are fixed.

The car's TPMS warning goes away once the tyre is inflated, but the damage does not: a sensor
reading coming back to normal must never close an incident about damage.
"""
import json
import os
import re
import time
import threading
import unicodedata
from pathlib import Path

_LOCK = threading.RLock()

FILE = Path(__file__).resolve().parents[2] / "server-data" / "incidencias_seguridad.json"


def _load():
    try:
        return json.loads(FILE.read_text())
    except (OSError, ValueError):
        return []


def _save(items):
    FILE.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(items, ensure_ascii=False, indent=1))
    os.chmod(tmp, 0o600)
    tmp.replace(FILE)


def open_incidents():
    return [i for i in _load() if not i.get("cerrada")]


def add(kind, fact, action):
    items = _load()
    if any(i["tipo"] == kind and not i.get("cerrada") for i in items):
        return False
    items.append({"id": f"{kind}-{int(time.time())}", "tipo": kind, "hecho": fact, "accion": action,
                  "abierta": time.time(), "cerrada": None})
    _save(items)
    return True


_RESOLVED = {
    "neumatico": re.compile(r"\b(?:ya )?(?:he|hemos|han) cambiado (?:la|el|las|los) (?:rueda|neumatico)s?\b|"
                            r"\b(?:rueda|neumatico)s? (?:ya )?(?:esta|estan)? ?(?:cambiad|sustituid|reparad)[oa]s?\b"),
}


def resolution_request(text):
    """Only a direct, affirmative statement/request by the driver can resolve a known incident."""
    raw = str(text or '')
    if any(c in raw for c in '?¿«»“”"'):
        return None
    value = ''.join(c for c in unicodedata.normalize('NFKD', raw.lower()) if not unicodedata.combining(c))
    value = re.sub(r"[^a-z0-9 ]+", " ", value)
    value = re.sub(r"\s+", " ", value).strip()
    if re.search(r'\b(?:no|nunca|aun|todavia|si|cuando|quiza|quizas|dice|dijo|supongamos)\b', value):
        return None
    value = re.sub(r'^(?:(?:prex|kitt|karr|por favor)[, ]+)+', '', value)
    value = re.sub(r'^(?:apunta que|anota que|recuerda que|te confirmo que) ', '', value)
    wheel = r'(?:rueda|neumatico)s?'
    patterns = [
        rf'(?:ya )?(?:he|hemos|han) (?:cambiado|sustituido|reparado|arreglado) (?:la|el|las|los) {wheel}',
        rf'(?:la|el|las|los) {wheel} (?:ya )?(?:esta|estan|ha sido|han sido) (?:cambiad|sustituid|reparad|arreglad)[oa]s?',
        rf'(?:la )?(?:averia|incidencia|reparacion) de (?:la|el) {wheel} (?:ya )?(?:esta |ha sido )?(?:resuelta|solucionada|reparada)',
        rf'(?:marca|da por) (?:resuelta|solucionada) (?:la )?(?:averia|incidencia) de (?:la|el) {wheel}',
        r'(?:ja )?he canviat la roda',
        r'(?:la roda|l avaria de la roda) (?:ja )?esta (?:canviada|reparada|resolta)',
    ]
    if any(re.fullmatch(pattern, value) for pattern in patterns) and any(i.get('tipo') == 'neumatico' for i in _load()):
        return 'neumatico'
    return None


def close(kind, evidence='', profile='prex'):
    with _LOCK:
        items = _load()
        closed = 0
        for i in items:
            if i['tipo'] == kind and not i.get('cerrada'):
                i['cerrada'] = time.time()
                i['resolucion'] = {'origen': 'declaracion_usuario', 'texto': str(evidence)[:400],
                                   'perfil': profile, 'verificacion': 'comunicada_no_inspeccionada'}
                closed += 1
        if closed:
            _save(items)
        return closed


def incident_status():
    """Published manual incident state, including closed entries so repair history is not lost."""
    return [{'id': i.get('id'), 'tipo': i.get('tipo'), 'hecho': i.get('hecho'),
             'estado': 'resuelta' if i.get('cerrada') else 'abierta',
             'fecha_resolucion': i.get('cerrada'), 'fuente': 'registro_incidencias_usuario',
             'verificacion': 'registro_manual_no_lectura_sensor'} for i in _load()[-10:]]


def annotate_guardian(report):
    """Attach user follow-up to older TPMS history; never clear a live pressure finding."""
    items = _load()
    if any(i.get('tipo') == 'neumatico' and not i.get('cerrada') for i in items):
        return report
    closed = [i for i in items if i.get('tipo') == 'neumatico' and isinstance(i.get('cerrada'), (int, float))]
    if not closed:
        return report
    resolved_at = max(i['cerrada'] for i in closed)
    findings = []
    for original in (report.get('diagnostic') or {}).get('hallazgos', []):
        finding = dict(original)
        events = (finding.get('evidencia') or {}).get('avisos') or []
        stamps = [e.get('timestamp') for e in events if isinstance(e, dict)]
        if (finding.get('regla') == 'tire_alert_recent' and events and len(stamps) == len(events)
                and all(isinstance(t, (int, float)) and 0 < t <= resolved_at for t in stamps)):
            finding['resolucion_usuario'] = {'atendida': True, 'fecha': resolved_at,
                'fuente': 'reparacion_comunicada_por_usuario', 'alcance': 'historial_anterior_no_presion_actual'}
        findings.append(finding)
    return {**report, 'diagnostic': {**(report.get('diagnostic') or {}), 'hallazgos': findings}}
