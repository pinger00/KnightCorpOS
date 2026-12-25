"""Read-only Atlas retrieval, durable interaction history and Guardian gateway."""
from contextlib import contextmanager
from functools import lru_cache
import threading
import unicodedata
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import re
import sqlite3
import time
from urllib.parse import quote
from xml.sax.saxutils import escape

import requests
from app.prex_casa import casa


_db_lock = threading.RLock()
from flask import Response, jsonify, render_template, request, send_file


GUARDIAN_BLOCKED = {'api/control', 'api/shutdown'}


def data_dir():
    path = Path(os.getenv('PREX_DATA_DIR', str(Path(__file__).resolve().parents[1] / 'data')))
    path.mkdir(parents=True, exist_ok=True)
    return path


@contextmanager
def db():
    # SQLite can raise "database is locked" if several threads try to switch
    # journal mode or create indexes at the same time. PREX uses this store for
    # local memory and Guardian snapshots, so serializing access is safer than
    # dropping an interaction under concurrent voice/UI events.
    with _db_lock:
        con = sqlite3.connect(data_dir() / 'prex.sqlite3', timeout=15)
        con.row_factory = sqlite3.Row
        try:
            con.execute('PRAGMA journal_mode=WAL')
            con.execute('PRAGMA busy_timeout=15000')
            con.execute('CREATE TABLE IF NOT EXISTS memories(id INTEGER PRIMARY KEY, ts REAL, content TEXT, source TEXT)')
            con.execute('CREATE TABLE IF NOT EXISTS reports(id TEXT PRIMARY KEY, ts REAL, payload TEXT)')
            con.execute('CREATE TABLE IF NOT EXISTS unrecognized_commands(id INTEGER PRIMARY KEY, ts REAL, text TEXT, normalized TEXT, profile TEXT, language TEXT, reason TEXT, metadata TEXT)')
            con.execute('CREATE INDEX IF NOT EXISTS memories_source_ts ON memories(source,ts)')
            con.execute('CREATE INDEX IF NOT EXISTS unrecognized_commands_ts ON unrecognized_commands(ts)')
            with con:
                yield con
        finally:
            con.close()



def log_unrecognized_command(text, *, profile='', language='', reason='', metadata=None):
    clean = str(text or '').strip()[:1000]
    if not clean:
        return
    normalized = ''.join(c for c in unicodedata.normalize('NFKD', clean.lower()) if not unicodedata.combining(c))[:1000]
    payload = json.dumps(metadata or {}, ensure_ascii=False)[:4000]
    with db() as con:
        con.execute(
            'INSERT INTO unrecognized_commands(ts,text,normalized,profile,language,reason,metadata) VALUES(?,?,?,?,?,?,?)',
            (time.time(), clean, normalized, str(profile or '')[:40], str(language or '')[:12], str(reason or '')[:120], payload),
        )


def recent_unrecognized_commands(limit=100):
    try:
        limit = max(1, min(500, int(limit)))
    except (TypeError, ValueError):
        limit = 100
    with db() as con:
        rows = con.execute(
            'SELECT id,ts,text,normalized,profile,language,reason,metadata FROM unrecognized_commands ORDER BY id DESC LIMIT ?',
            (limit,),
        ).fetchall()
    result = []
    for row in rows:
        item = dict(row)
        try:
            item['metadata'] = json.loads(item.get('metadata') or '{}')
        except (TypeError, json.JSONDecodeError):
            item['metadata'] = {}
        result.append(item)
    return result

def remember_interaction(question, answer, profile='prex'):
    # Raw turns are no longer memory (ADR-0008): replayed, they made PREX repeat old answers word
    # for word. Kept only if ATLAS_REMEMBER=true is set explicitly, for diagnosis.
    if os.getenv('ATLAS_REMEMBER', 'false').lower() != 'true':
        return
    record = {'user': question[:4000], 'prex': answer[:4000], 'profile': str(profile or 'prex')}
    with db() as con:
        con.execute('INSERT INTO memories(ts,content,source) VALUES(?,?,?)',
                    (time.time(), json.dumps(record, ensure_ascii=False), 'conversation'))


_STOP = {'que','como','para','con','del','las','los','una','por','prex','puedes','dime',
         # question words that say nothing about the topic (stems, see below)
         'recue','acuer','cuent','sabes','sobre','quien','donde','cuand','tiene','habla','pasar','pasab',
         'era','eras','eres','fue','fuist','estab','esta','estas','ese','esa','eso','este','esto','tus','mis','hay'}


def remember_fact(fact, profile='prex', excerpt=''):
    """A fact the user explicitly asked to keep ("memoriza que..."); same rules as automatic memory."""
    from app.prex_memory import save_fact
    return save_fact(fact, profile, 'fact', excerpt or fact, origin='explicit')


def tokens(text):
    """Word stems: the first five letters, so speech-to-text variants still match
    ("Garth"/"Garthe", "camión"/"camiones", "recuerdas"/"recuerdos")."""
    plain = ''.join(c for c in unicodedata.normalize('NFKD', text.lower()) if not unicodedata.combining(c))
    stems = {w[:5] for w in re.findall(r'\w+', plain) if len(w) > 2}
    return stems - _STOP


@lru_cache(maxsize=3)
def _document_index(root_name, time_bucket):
    root = Path(root_name)
    docs, total = [], 0
    if not root.is_dir():
        return docs
    for directory, folders, files in os.walk(root, followlinks=False):
        folders[:] = [name for name in folders if not name.startswith('.') and name not in {'node_modules','venv','work','outputs','temp'}]
        for name in sorted(files):
            if not name.endswith('.md') or name == 'README.md':      # la portada del repositorio no es un recuerdo
                continue
            path = Path(directory)/name
            try:
                size = path.stat().st_size
                if path.is_symlink() or size > 300_000:
                    continue
                if total + size > 32_000_000 or len(docs) >= 5000:
                    return docs
                lines = casa(path.read_text(errors='replace')).splitlines()   # %CONDUCTOR%… como en el resto de textos
                docs.append((str(path.relative_to(root)), lines, [tokens(line) for line in lines]))
                total += size
            except OSError:
                continue
    return docs


# Character memories live in ATLAS_ROOT/<character>/ (kitt, karr); each voice profile reads only its
# own, so KARR never "remembers" KITT's episodes. PREX inherits KITT's legacy.
# Each voice reads only its own first-person memories: PREX reading KITT's "yo" mixed both up.
PROFILE_MEMORIES = {'kitt': {'kitt'}, 'prex': {'prex'}, 'karr': {'karr'}}
CHARACTER_FOLDERS = {'kitt', 'karr', 'prex'}


def _visible_to(relative, profile):
    top = relative.split('/', 1)[0] if '/' in relative else ''
    if top not in CHARACTER_FOLDERS:
        return True
    return top in PROFILE_MEMORIES.get(profile, set())


def atlas_service_recall(query, profile=None):
    """The Atlas recall service (read-only). None when unset or not answering in time, so PREX
    falls back to its own search and never waits on Atlas."""
    url = os.getenv('ATLAS_SERVICE_URL', '').rstrip('/')
    if not url:
        return None
    try:
        response = requests.get(f"{url}/v1/recall", params={'q': query[:1000], 'profile': profile or 'prex', 'limit': 4},
                                timeout=(0.15, 0.3))
        response.raise_for_status()
        hits = response.json().get('hits', [])
    except (requests.RequestException, ValueError):
        return None
    # Reviewed documents rank above remembered chats (whose scores are word counts).
    # Same per-voice folders as our own search, whatever the service returns.
    return [{'source': f"atlas:{hit.get('source_path', '')}", 'line': hit.get('line'),
             'text': casa(str(hit.get('text', '')))[:1600], 'score': 10 + float(hit.get('score') or 0)}
            for hit in hits if hit.get('text') and _visible_to(str(hit.get('source_path', '')), profile)]


def atlas_query(query, profile=None):
    words = tokens(query[:4000])
    if not words:
        return []
    hits = []
    with db() as con:
        rows = con.execute("SELECT * FROM memories WHERE source='fact' ORDER BY ts DESC LIMIT 500").fetchall()
    for row in rows:
        try:
            record = json.loads(row['content'])
        except ValueError:
            continue
        # Each voice recalls only the facts it was asked to keep. Approved by the user, so they
        # rank above documents.
        if profile and record.get('profile', 'prex') != profile:
            continue
        score = len(words & tokens(record.get('fact', '')))
        if score >= min(2, len(words)):
            hits.append({'source': 'memoria', 'timestamp': row['ts'], 'text': record.get('fact', ''), 'score': 20 + score})
    service = atlas_service_recall(query, profile)
    if service is not None:
        hits.extend(service)
    elif os.getenv('ATLAS_ROOT'):
        root = str(Path(os.environ['ATLAS_ROOT']).expanduser().resolve())
        for relative, lines, line_words in _document_index(root, int(time.monotonic() // 30)):
            if not _visible_to(relative, profile):
                continue
            score, number = max(((len(words & w), n) for n, w in enumerate(line_words)), default=(0,0))
            if score:
                # A document named after what is asked (entidades/Garthe_Knight.md) goes first.
                if words & tokens(Path(relative).stem.replace('_', ' ')):
                    score += 0.5
                hits.append({'source': f'atlas:{relative}', 'line': number+1, 'text': '\n'.join(lines[max(0,number-1):number+4])[:1600], 'score': score})
    return sorted(hits, key=lambda item: item['score'], reverse=True)[:4]


def latest_report():
    with db() as con:
        rows = con.execute("SELECT * FROM reports WHERE id NOT LIKE 'sueno-%' "
                           "AND id NOT LIKE 'dia-%' ORDER BY ts DESC").fetchall()
    for row in rows:
        try:
            payload = json.loads(row['payload'])
        except (TypeError, ValueError):
            continue
        if not isinstance(payload, dict) or not {'source', 'summary'} <= payload.keys():
            continue
        return {'id': row['id'], 'imported_at': row['ts'], 'source': payload['source'],
                'observed_at': payload.get('observed_at'), 'summary': payload['summary'],
                'warning': 'Archivo importado; no es telemetría en directo ni diagnóstico de aptitud para conducir.'}
    return None


GUARDIAN_REFRESH_SECONDS = 900      # ask Guardian again at most every 15 min
GUARDIAN_MAX_AGE_SECONDS = 6 * 3600  # older reports are not offered to the model
_guardian_refresh_lock = threading.Lock()
_guardian_refresh_at = 0.0


def store_guardian_overview(vin, payload):
    snapshot = {'diagnostic': payload.get('diagnostic', {}), 'retrieved_at': time.time(),
                'source': 'Guardian', 'vin': vin, 'connection': payload.get('connection'),
                'warning': 'Informe recuperado, no telemetría en directo'}
    with db() as con:
        con.execute('INSERT INTO memories(ts,content,source) VALUES(?,?,?)',
                    (time.time(), json.dumps(snapshot, ensure_ascii=False), 'guardian_report'))
        # Keep the table small: only the latest reports matter.
        con.execute("DELETE FROM memories WHERE source='guardian_report' AND id NOT IN "
                    "(SELECT id FROM memories WHERE source='guardian_report' ORDER BY ts DESC LIMIT 50)")
    return snapshot


def refresh_guardian(force=False):
    """Fetch Guardian's overview for VIN and store it. Until now PREX only learnt about Guardian
    when someone opened its dashboard by hand, so the model never had a report."""
    global _guardian_refresh_at
    url, vin = os.getenv('GUARDIAN_URL', '').rstrip('/'), os.getenv('VIN', '').strip()
    if not url or not vin or os.getenv('GUARDIAN_ENABLED', 'true').lower() != 'true':
        return None
    if not _guardian_refresh_lock.acquire(blocking=False):
        return None
    try:
        if not force and time.time() - _guardian_refresh_at < GUARDIAN_REFRESH_SECONDS:
            return None
        _guardian_refresh_at = time.time()
        response = requests.get(f"{url}/api/vehicle/{quote(vin, safe='')}/overview", timeout=(2, 60))
        if not response.ok:
            return None
        return store_guardian_overview(vin, response.json())
    except (requests.RequestException, ValueError, sqlite3.Error):
        return None
    finally:
        _guardian_refresh_lock.release()


def guardian_snapshot():
    # Refresh in the background: the answer never waits for Guardian (about 2 s).
    if time.time() - _guardian_refresh_at >= GUARDIAN_REFRESH_SECONDS:
        threading.Thread(target=refresh_guardian, daemon=True, name='guardian-refresh').start()
    with db() as con:
        rows = con.execute("SELECT * FROM memories WHERE source='guardian_report' ORDER BY ts DESC LIMIT 100").fetchall()
    expected_vin = os.getenv('VIN', '').strip()
    expected_mode = 'demo' if os.getenv('TESSIE_MOCK','false').lower() == 'true' else 'real'
    for row in rows:
        value = json.loads(row['content'])
        if time.time() - float(value.get('retrieved_at') or row['ts']) > GUARDIAN_MAX_AGE_SECONDS:
            return None
        if expected_vin and value.get('vin') != expected_vin:
            continue
        if (value.get('connection') or {}).get('mode') != expected_mode:
            continue
        from app.prex_safety import annotate_guardian
        return annotate_guardian(value)
    return None


# How to say each Guardian rule aloud: a plain name per rule, so several findings can be told apart.
_FINDING_NAMES = {
    'firmware_alerts': 'códigos de aviso guardados en el historial del coche (no son averías activas)',
    'standby_outlier': 'consumo raro con el coche aparcado',
    'charge_transfer_outlier': 'cargas que rindieron distinto de lo habitual',
    'serious_alert': 'aviso del coche que pide revisión',
    'alert_cluster': 'varias averías del mismo sistema a la vez',
    'hv_cell_spread': 'celdas de la batería desequilibradas',
    'hv_cell_weak': 'una celda de la batería que se queda atrás',
    'hv_cell_trend': 'diferencia entre celdas que va a más',
    'capacity_trend': 'capacidad de la batería a la baja',
    'standby_trend': 'más consumo aparcado que antes',
}


def conversation_context(question, profile=None):
    guardian = guardian_snapshot()
    if guardian:
        diag = guardian.get('diagnostic') or {}
        guardian = {**guardian, 'diagnostic': {'nivel_global':diag.get('nivel_global','desconocido'),
                    'hallazgos': [{**{k: str(v)[:300] for k,v in f.items() if k in {'nivel','regla','hecho_observado','acción_recomendada','resolucion_usuario'}},
                                   'nombre': _FINDING_NAMES.get(f.get('regla'), f.get('regla'))} for f in diag.get('hallazgos',[])[:5]]}}
    imported = latest_report()
    if imported:
        imported['summary'] = imported['summary'][:1800]
    return {'atlas': atlas_query(question, profile), 'guardian': guardian, 'last_import': imported}


def parse_import(content, filename, source, observed_at):
    if source not in {'Scan My Tesla', 'Tessie'}:
        raise ValueError('Selecciona la fuente del archivo')
    if not content or len(content) > 10 * 1024 * 1024:
        raise ValueError('Archivo vacío o superior a 10 MB')
    if len(filename) > 250 or len(observed_at or '') > 120:
        raise ValueError('Nombre de archivo o fecha demasiado largos')
    text = content.decode('utf-8-sig')
    if filename.lower().endswith('.json'):
        value = json.loads(text)
        if not isinstance(value, (dict, list)):
            raise ValueError('El JSON debe contener un objeto o una lista')
        summary = json.dumps(value, ensure_ascii=False)[:6000]
        if not value:
            raise ValueError('El JSON no contiene observaciones')
        rows = len(value) if isinstance(value, list) else 1
        columns = list(value)[:80] if isinstance(value, dict) else []
    elif filename.lower().endswith('.csv'):
        try:
            dialect = csv.Sniffer().sniff(text[:8192], delimiters=',;\t')
        except csv.Error:
            dialect = csv.excel
        reader = csv.DictReader(io.StringIO(text), dialect=dialect)
        columns = reader.fieldnames or []
        if not columns:
            raise ValueError('CSV sin cabecera')
        if len(columns) != len(set(columns)) or any(not col for col in columns):
            raise ValueError('La cabecera contiene nombres vacíos o repetidos')
        rows, latest = 0, None
        for row in reader:
            if None in row or any(value is None for value in row.values()):
                raise ValueError(f'La fila {rows+2} no coincide con la cabecera')
            rows += 1
            if rows > 100_000:
                raise ValueError('El archivo supera 100.000 observaciones')
            latest = row
        if not rows:
            raise ValueError('CSV sin observaciones')
        summary = json.dumps({'columns': columns, 'rows': rows, 'last_row_in_file': latest}, ensure_ascii=False)[:6000]
    else:
        raise ValueError('Usa un archivo CSV o JSON')
    return {'source': source, 'filename': Path(filename).name, 'observed_at': observed_at or None,
            'rows': rows, 'columns': columns, 'summary': summary,
            'interpretation': 'Valores originales sin convertir unidades ni inferir averías; última fila no garantiza dato más reciente.'}


def register_integrations(app):
    @app.get('/integraciones')
    def integrations_page():
        return render_template('integrations.html')

    @app.get('/api/atlas/query')
    def atlas_search():
        return jsonify({'results': atlas_query(request.args.get('q',''))})

    @app.get('/api/guardian/imports/latest')
    def guardian_latest():
        return jsonify({'report': latest_report()})

    @app.post('/api/guardian/import')
    def guardian_import():
        file = request.files.get('file')
        if not file:
            return jsonify({'error': 'Falta archivo'}), 400
        content = file.read(10 * 1024 * 1024 + 1)
        try:
            payload = parse_import(content, file.filename or '', request.form.get('source',''), request.form.get('observed_at',''))
        except (ValueError, UnicodeError, csv.Error) as exc:
            return jsonify({'error': str(exc)}), 400
        identifier = hashlib.sha256(content + json.dumps(payload,sort_keys=True).encode()).hexdigest()[:24]
        original = data_dir() / (identifier + '.source')
        temporary = original.with_suffix('.tmp-' + str(time.time_ns()))
        temporary.write_bytes(content)
        temporary.replace(original)
        with db() as con:
            con.execute('INSERT OR REPLACE INTO reports VALUES(?,?,?)',(identifier,time.time(),json.dumps(payload,ensure_ascii=False)))
        return jsonify({'ok': True, 'id': identifier, 'report': payload, 'pdf': f'/api/guardian/imports/{identifier}.pdf'})

    @app.get('/api/guardian/imports/<identifier>.pdf')
    def import_pdf(identifier):
        with db() as con:
            row = con.execute('SELECT * FROM reports WHERE id=?',(identifier,)).fetchone()
        if not row:
            return jsonify({'error': 'Informe no encontrado'}), 404
        from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer
        from reportlab.lib.styles import getSampleStyleSheet
        from reportlab.lib.pagesizes import A4
        payload = json.loads(row['payload']); styles = getSampleStyleSheet(); output = io.BytesIO()
        story = [Paragraph('Guardian - Datos importados',styles['Title']),Spacer(1,16)]
        for title,value in [('Fuente',payload['source']),('Archivo',payload['filename']),('Fecha de observación declarada',payload['observed_at'] or 'Desconocida'),('Importación UTC',time.strftime('%Y-%m-%d %H:%M:%S',time.gmtime(row['ts']))),('Alcance',payload['interpretation']),('Observaciones',payload['summary'])]:
            story += [Paragraph(escape(title),styles['Heading2']),Paragraph(escape(str(value)).replace('\n','<br/>'),styles['BodyText']),Spacer(1,10)]
        story.append(Paragraph('Este documento conserva evidencias aportadas. No certifica el estado del vehículo ni sustituye el diagnóstico original de Guardian.',styles['BodyText']))
        SimpleDocTemplate(output,pagesize=A4,rightMargin=45,leftMargin=45).build(story)
        output.seek(0)
        return send_file(output,mimetype='application/pdf',as_attachment=True,download_name=f'guardian-import-{identifier}.pdf')

    @app.route('/guardian/', defaults={'path': ''}, methods=['GET','POST','DELETE'])
    @app.route('/guardian/<path:path>', methods=['GET','POST','DELETE'])
    def guardian_proxy(path):
        # Gateway is authenticated by Flask; upstream binds loopback only.
        segments = path.split('/')
        # Reject dot and empty segments: requests normalises them, so
        # "api/./control" would otherwise reach the blocked endpoint.
        if path.startswith('/') or '\\' in path or any(s in {'.', '..'} for s in segments) \
                or '' in segments[:-1]:
            return jsonify({'error':'Ruta inválida'}),400
        if path.rstrip('/') in GUARDIAN_BLOCKED:
            return jsonify({'error':'Utiliza los controles de PREX; Guardian se reserva para informes.'}),403
        try:
            response = requests.request(request.method, os.getenv('GUARDIAN_URL','http://127.0.0.1:8787').rstrip('/')+'/'+quote(path,safe='/'),params=request.args,data=request.get_data(),headers={'Content-Type':request.content_type or 'application/json', **_guardian_resolution_headers()},timeout=(2,90),allow_redirects=False)
        except requests.RequestException:
            return jsonify({'error':'Guardian no disponible; comprueba su arranque.'}),503
        if response.ok and path.endswith('/overview') and path.startswith('api/vehicle/'):
            try:
                store_guardian_overview(path.split('/')[2], response.json())
            except (ValueError,sqlite3.Error):
                app.logger.exception('No se pudo guardar el contexto Guardian')
        body = response.content
        content_type = response.headers.get('Content-Type','application/octet-stream')
        if 'text/html' in content_type:
            body = _guardian_inline_css(body).replace(b'"/static/',b'"/guardian/static/')
            # Opened from the voicebox (panel AVERIAS); the car's screen has no back button.
            body = body.replace(b'</body>', '<a href="/" style="position:fixed;right:14px;bottom:14px;z-index:999;background:#111;color:#ffe228;border:2px solid #ffe228;border-radius:8px;padding:12px 18px;font:bold 20px Arial,sans-serif;text-decoration:none">‹ VOICEBOX</a></body>'.encode(), 1)
        if path == 'static/guardian.js':
            body = body.replace(b'fetch(path,',b'fetch("/guardian" + path,').replace(b'`/api/vehicle/${encodeURIComponent(app.vin)}/report.pdf`',b'`/guardian/api/vehicle/${encodeURIComponent(app.vin)}/report.pdf`')
        headers={'Content-Type':content_type,'Cache-Control':'no-store'}
        if response.headers.get('Content-Disposition'):
            headers['Content-Disposition']=response.headers['Content-Disposition']
        return Response(body,status=response.status_code,headers=headers)


def _guardian_inline_css(body):
    """In light mode the Tesla draws a copy of the page and asks for its styles without the PREX session, so the
    styles travel inside the page; /guardian/ stays private."""
    base = os.getenv('GUARDIAN_URL','http://127.0.0.1:8787').rstrip('/')

    def inline(match):
        try:
            css = requests.get(base + match.group(1).decode(), timeout=(2,10), allow_redirects=False)
        except requests.RequestException:
            return match.group(0)
        if not css.ok or 'text/css' not in css.headers.get('Content-Type','') or b'</style' in css.content.lower():
            return match.group(0)
        return b'<style>' + css.content + b'</style>'
    return re.sub(rb'<link rel="stylesheet" href="(/static/[\w.-]+\.css)">', inline, body)


def sync_safety_to_guardian():
    """Copy a declared tyre repair into Guardian's own history, preserving its original date."""
    from app.prex_safety import incident_status
    closed = [i for i in incident_status() if i.get('tipo') == 'neumatico' and i.get('estado') == 'resuelta']
    if not closed:
        return {'state': 'not_applicable', 'codes': []}
    repaired_at = int(max(i['fecha_resolucion'] for i in closed))
    url, vin = os.getenv('GUARDIAN_URL', '').rstrip('/'), os.getenv('VIN', '').strip()
    if not url or not vin:
        return {'state': 'pending', 'reason': 'Guardian no configurado', 'codes': []}
    with db() as con:
        rows = con.execute("SELECT content FROM memories WHERE source='guardian_report' ORDER BY ts DESC LIMIT 10").fetchall()
    codes = set()
    # Only the actual pressure-warning code verified for this manual tyre incident is mapped.
    # A generic repair must not mark unknown TPMS hardware/battery failures as repaired.
    allowed = {'MCU_w010_TPMS_globalSoftWarn'}
    for row in rows:
        report = json.loads(row['content'])
        if report.get('vin') != vin or (report.get('connection') or {}).get('mode') != 'real':
            continue
        for finding in (report.get('diagnostic') or {}).get('hallazgos') or []:
            if finding.get('regla') != 'tire_alert_recent':
                continue
            for event in (finding.get('evidencia') or {}).get('avisos') or []:
                stamp = event.get('timestamp')
                code = event.get('código')
                if code in allowed and isinstance(stamp, (int, float)) and 0 < stamp <= repaired_at:
                    codes.add(code)
        break
    if not codes:
        return {'state': 'no_matching_history', 'codes': []}
    synced, pending = [], []
    for code in sorted(codes):
        endpoint = f"{url}/api/vehicle/{quote(vin, safe='')}/alerts/{quote(code, safe='')}/resolution"
        try:
            current = requests.get(endpoint, headers=_guardian_resolution_headers(), timeout=(1, 3))
            current.raise_for_status()
            value = current.json()
            if not (value.get('resolved') is True and float(value.get('resolved_at') or 0) >= repaired_at):
                response = requests.post(endpoint, json={
                    'resolved_at': repaired_at,
                    'note': casa('Reparación de rueda comunicada por %CONDUCTOR%; fecha del registro manual de PREX. No es verificación del sensor.')},
                    headers=_guardian_resolution_headers(), timeout=(1, 3))
                response.raise_for_status()
                value = response.json()
                if value.get('resolved') is not True or int(value.get('resolved_at') or 0) != repaired_at:
                    raise ValueError('Guardian no confirmó la fecha de la reparación')
            synced.append(code)
        except (requests.RequestException, ValueError, TypeError):
            pending.append(code)
    return {'state': 'synced' if not pending else 'pending', 'codes': synced,
            'pending_codes': pending, 'resolved_at': repaired_at}


def _guardian_resolution_headers():
    # Server-to-server only. Never return this value in a response or log.
    token = os.getenv('PREX_GUARDIAN_INTERNAL_TOKEN', '')
    return {'X-Prex-Guardian-Key': token} if token else {}
