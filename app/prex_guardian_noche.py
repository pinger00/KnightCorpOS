"""Guardian's night review.

While PREX sleeps, a local model reads each new technical alert event with the evidence fixed rules
gathered (guardian/tessie_mcp/alert_events.py: company, the car in the next 24 h, earlier and later
occurrences) and gives AISLADA / VIGILAR / TALLER with a sentence for the driver. It never changes a
level nor marks anything as attended: Guardian's rules and the driver do that. VIGILAR and TALLER are
said in the morning greeting. Evaluated on 20 real events of the car before use (evals/guardian-alertas).
Data stays home: Tessie (read with its cache) and the local model only.
"""
import json
import logging
import os
import re
import time
from pathlib import Path
from app.prex_casa import casa

log = logging.getLogger("app.main")
DAY = 86_400

RULES = casa(
    'Eres el revisor nocturno de Guardián, el vigilante de un %COCHE_SIN_VERSION%. Lees un evento de alertas del '
    'coche con las pruebas que han reunido unas reglas fijas, y das un veredicto. Tienes tiempo: piensa con calma.\n'
    'Veredictos posibles:\n'
    '- AISLADA: salió una vez (o en una sola sesión), sin otras alertas técnicas que la acompañen, el coche condujo '
    'o cargó con normalidad después y no se repitió. No hay nada que hacer.\n'
    '- VIGILAR: se repite o no está claro, pero apunta a algo externo al coche (el punto de carga), a una acción '
    'sencilla del conductor (por ejemplo cambiar la pila de la llave) o a algo que solo hay que observar.\n'
    '- TALLER: apunta a un componente del coche que hay que revisar o reparar (batería de alta tensión, 12 V, '
    'contactores, refrigerante, sensores que fallan de forma persistente…).\n'
    'Un error que mande al taller sin motivo es malo, pero uno que diga AISLADA a una avería real es mucho peor.\n'
    'Usa solo las pruebas que te dan; no inventes datos. Responde en español, con dos líneas finales exactas:\n'
    'EXPLICACION: <una o dos frases para el dueño>\nVEREDICTO: <AISLADA|VIGILAR|TALLER>')


def _path():
    return Path(os.getenv('PREX_GUARDIAN_NIGHT_FILE') or Path(__file__).resolve().parents[2] / 'server-data' / 'guardian_noche.json')


def load():
    try:
        return json.loads(_path().read_text())
    except (OSError, ValueError):
        return {}


def _save(data):
    p = _path()
    p.write_text(json.dumps(data, ensure_ascii=False, indent=1))
    p.chmod(0o600)


def parse(content):
    found = re.findall(r'VEREDICTO:\s*\**\s*(AISLADA|VIGILAR|TALLER)', content or '', re.IGNORECASE)
    expl = re.findall(r'EXPLICACION:\s*(.+)', content or '', re.IGNORECASE)
    return (found[-1].upper() if found else None), (expl[-1].strip()[:300] if expl else '')


def _tessie(now):
    from app.prex_commands import _request
    since = now - 120 * DAY
    q = {'from': since, 'to': now, 'limit': 500, 'distance_format': 'km'}
    return (_request('GET', '/firmware_alerts'), _request('GET', '/drives', params=q),
            _request('GET', '/charges', params={'from': since, 'to': now, 'limit': 500}))


def review(complete, now=None, fetch=None, limit=None):
    """Judge the technical events of the last 90 days that ended at least a day ago and were not judged yet.
    `complete(messages)` returns (message, model). Returns the new verdicts."""
    from guardian.tessie_mcp.alert_events import build_events, describe, event_key
    now = int(time.time()) if now is None else now
    alerts, drives, charges = (fetch or _tessie)(now)
    data = load()
    limit = int(os.getenv('PREX_GUARDIAN_NIGHT_MAX', '6')) if limit is None else limit
    todo = [e for e in build_events(alerts)
            if now - 90 * DAY <= e[-1]['timestamp'] <= now - DAY and event_key(e) not in data]
    new = []
    for event in todo[-limit:]:          # the most recent first if there are many (first night)
        view = describe(event, alerts, drives, charges, now)
        message, model = complete([{'role': 'system', 'content': RULES},
                                   {'role': 'user', 'content': 'Evento:\n' + json.dumps(view, ensure_ascii=False, indent=1)}])
        verdict, why = parse(message.get('content'))
        if not verdict:
            continue
        item = {'inicio': view['inicio'], 'codigos': list(view['codigos']), 'veredicto': verdict,
                'explicacion': why, 'modelo': model, 'ts': now, 'dicho': verdict == 'AISLADA'}
        data[event_key(event)] = item
        _save(data)
        new.append(item)
        log.info('Guardián, revisión nocturna: %s %s -> %s', view['inicio'], ','.join(item['codigos'])[:80], verdict)
    return new


def morning_notes(mark=True):
    """VIGILAR / TALLER verdicts not said yet, TALLER first; marked as said."""
    data = load()
    pending = sorted(((k, v) for k, v in data.items() if not v.get('dicho')),
                     key=lambda kv: (kv[1]['veredicto'] != 'TALLER', kv[1]['ts']))
    if mark and pending:
        for k, _ in pending:
            data[k]['dicho'] = True
        _save(data)
    notes, said = [], set()
    for _, v in pending:                 # the same codes on several days: said once
        codes = tuple(sorted(v['codigos']))
        if codes not in said:
            said.add(codes)
            notes.append(f"{'Para el taller' if v['veredicto'] == 'TALLER' else 'A vigilar'} "
                         f"({v['inicio'][:10]}): {v['explicacion']}")
    return notes
