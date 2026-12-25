"""PREX's own memory: facts saved without asking, audited, and cleaned while PREX "sleeps".

Facts come only from the driver's words, each keeps a short literal excerpt and a date, a newer
preference replaces an older one, "olvida que..." erases, and a nightly Archivist merges
duplicates, resolves contradictions and retires expired or forbidden facts into a 30-day trash.
The raw conversation is never written to disk.
"""
import json
import logging
import os
import re
import subprocess
import threading
import time
import unicodedata
from datetime import datetime
from pathlib import Path

import requests

from app.prex_integration import db, tokens
from app.prex_casa import casa

log = logging.getLogger('app.main')

TRASH_DAYS = 30
KINDS = {'preferencia': 'preference', 'decision': 'decision', 'decisión': 'decision',
         'dato': 'fact', 'coche': 'vehicle'}
SPOKEN_REASON = {
    'secreto': 'es un secreto y no lo apunto',
    'salud': 'no guardo datos de salud de nadie',
    'dato del coche que cambia': 'es un dato del coche que cambia; lo consulto en el momento',
}


def plain(text):
    text = unicodedata.normalize('NFKD', str(text or '').lower())
    text = ''.join(c for c in text if not unicodedata.combining(c))
    return re.sub(r'\s+', ' ', re.sub(r'[^\w%]+', ' ', text)).strip()


# --- What is never kept -------------------------------------------------------------------------
_SECRET = re.compile(r'\b(contrasena|password|clave (?:de|del|wifi)|pin|token|api key|tarjeta|iban|'
                     r'cuenta bancaria|dni|nif|pasaporte|codigo de (?:acceso|seguridad))\b')
_HEALTH = re.compile(r'\b(medic[oa]s?|hospital\w*|enferm\w*|medicacion|medicamento\w*|pastillas?|depresion|'
                     r'ansiedad|cancer|alergi\w*|embaraz\w*|terapia|psicolog\w*|psiquiatr\w*|me duele|dolor|'
                     r'diabet\w*|migran\w*|fiebre|insulina|hipertension|asma)\b')
_LIVE_CAR = re.compile(r'\d+ ?(?:%|por ciento)|\bautonomia\b|\bubicacion\b|\bcoordenadas\b|\baparcado en\b|'
                       r'\bbateria (?:al|a|esta al|tiene) \d')
_TRANSIENT_CAR = re.compile(r'\b(taller|esperando|pendiente|cita|en reparacion|recambio|pieza)\b')


def exclusion_reason(text):
    value = plain(text)
    if _SECRET.search(value):
        return 'secreto'
    if _HEALTH.search(value):
        return 'salud'
    if _LIVE_CAR.search(value):
        return 'dato del coche que cambia'
    if re.search(r'\b(mi|su) (herman\w*|hij\w*|pareja|mujer|marido|amig\w*|vecin\w*)\b', value) or re.search(casa(r'^a (?!%conductor%\b)\w+ le '), value):
        return 'datos de terceros'
    return None


# --- Storage ---------------------------------------------------------------------------------------
def _ensure(con):
    con.execute('CREATE TABLE IF NOT EXISTS memory_audit(id INTEGER PRIMARY KEY, ts REAL, action TEXT, '
                'fact_id INTEGER, profile TEXT, reason TEXT, detail TEXT)')
    con.execute('CREATE TABLE IF NOT EXISTS memory_trash(id INTEGER PRIMARY KEY, ts REAL, expires REAL, '
                'fact_id INTEGER, fact_ts REAL, profile TEXT, content TEXT, reason TEXT)')

    # Preserve identity across deletion/restoration; audit/trash IDs must never be recycled.
    schema = con.execute("SELECT sql FROM sqlite_master WHERE type='table' AND name='memories'").fetchone()[0]
    if 'AUTOINCREMENT' not in schema.upper():
        con.execute('SAVEPOINT memory_identity_migration')
        try:
            indexes = [r[0] for r in con.execute("SELECT sql FROM sqlite_master WHERE type='index' "
                                                "AND tbl_name='memories' AND sql IS NOT NULL")]
            ceiling = max(con.execute('SELECT COALESCE(MAX(id),0) FROM memories').fetchone()[0],
                          con.execute('SELECT COALESCE(MAX(fact_id),0) FROM memory_audit').fetchone()[0],
                          con.execute('SELECT COALESCE(MAX(fact_id),0) FROM memory_trash').fetchone()[0])
            con.execute('CREATE TABLE memories_identity(id INTEGER PRIMARY KEY AUTOINCREMENT, ts REAL, content TEXT, source TEXT)')
            con.execute('INSERT INTO memories_identity SELECT id,ts,content,source FROM memories')
            con.execute('DROP TABLE memories')
            con.execute('ALTER TABLE memories_identity RENAME TO memories')
            for sql in indexes:
                con.execute(sql)
            if con.execute("SELECT 1 FROM sqlite_sequence WHERE name='memories'").fetchone():
                con.execute("UPDATE sqlite_sequence SET seq=MAX(seq,?) WHERE name='memories'", (ceiling,))
            else:
                con.execute("INSERT INTO sqlite_sequence(name,seq) VALUES('memories',?)", (ceiling,))
            con.execute('RELEASE memory_identity_migration')
        except Exception:
            con.execute('ROLLBACK TO memory_identity_migration')
            con.execute('RELEASE memory_identity_migration')
            raise


def _audit(con, action, fact_id, profile, reason='', detail=None):
    con.execute('INSERT INTO memory_audit(ts,action,fact_id,profile,reason,detail) VALUES(?,?,?,?,?,?)',
                (time.time(), action, fact_id, profile, reason, json.dumps(detail or {}, ensure_ascii=False)))


def _rows(con, profile=None):
    result = []
    for row in con.execute("SELECT id, ts, content FROM memories WHERE source='fact' ORDER BY ts").fetchall():
        try:
            record = json.loads(row['content'])
        except ValueError:
            continue
        record.setdefault('profile', 'prex')
        if profile and record['profile'] != profile:
            continue
        result.append({'id': row['id'], 'ts': row['ts'], **record})
    return result


def active_facts(profile=None):
    with db() as con:
        return _rows(con, profile)


def _overlap(a, b):
    wa, wb = tokens(a), tokens(b)
    if not wa or not wb:
        return 0.0
    return len(wa & wb) / min(len(wa), len(wb))


def explicit_third_person(text):
    """Attribute explicit memories to the driver without inventing missing facts."""
    patterns = (
        (r'^me gusta(n)?\b', lambda m: casa('A %CONDUCTOR% le gusta') + (m.group(1) or '')),
        (r'^me encanta(n)?\b', lambda m: casa('A %CONDUCTOR% le encanta') + (m.group(1) or '')),
        (r'^me llamo\b', lambda m: casa('%CONDUCTOR% se llama')),
        (r'^prefiero\b', lambda m: casa('%CONDUCTOR% prefiere')),
        (r'^no quiero\b', lambda m: casa('%CONDUCTOR% no quiere')),
        (r'^quiero\b', lambda m: casa('%CONDUCTOR% quiere')),
        (r'^tengo\b', lambda m: casa('%CONDUCTOR% tiene')),
        (r'^soy\b', lambda m: casa('%CONDUCTOR% es')),
    )
    for pattern, replacement in patterns:
        if re.search(pattern, text, re.IGNORECASE):
            return re.sub(pattern, replacement, text, count=1, flags=re.IGNORECASE)
    if re.match(casa(r'^(?:%CONDUCTOR%|A %CONDUCTOR%|El coche|La bater[ií]a|El Tesla|La revisi[oó]n|El taller)\b'), text, re.IGNORECASE):
        return text
    return casa('%CONDUCTOR% ha dicho: «') + text + '»'


def save_fact(fact, profile='prex', kind='fact', excerpt='', origin='explicit'):
    """Validate and store one fact. Returns (status, fact_id_or_reason)."""
    fact = re.sub(r'\s+', ' ', str(fact or '')).strip().rstrip('.')[:240]
    profile = str(profile or 'prex')
    with db() as con:
        _ensure(con)
        reason = exclusion_reason(fact + ' ' + str(excerpt or ''))
        if reason:
            # Nothing of a rejected fact is written down, a secret least of all.
            _audit(con, 'rechazado', None, profile, reason)
            return 'excluded', reason
        if len(fact.split()) < 2:
            return 'invalid', 'demasiado corto'
        if origin == 'explicit':
            excerpt = excerpt or fact
            fact = explicit_third_person(fact)[:240]
        for row in _rows(con, profile):
            if plain(row['fact']) == plain(fact):
                _audit(con, 'duplicado', row['id'], profile, 'ya existía')
                return 'duplicate', row['id']
        record = {'fact': fact, 'profile': profile, 'kind': kind, 'excerpt': str(excerpt or '')[:300],
                  'said_at': datetime.now().strftime('%Y-%m-%d'), 'origin': origin}
        cursor = con.execute('INSERT INTO memories(ts,content,source) VALUES(?,?,?)',
                             (time.time(), json.dumps(record, ensure_ascii=False), 'fact'))
        _audit(con, 'alta', cursor.lastrowid, profile, origin,
               {'fact': fact, 'excerpt': record['excerpt'], 'kind': kind})
        return 'saved', cursor.lastrowid


def trash_fact(fact_id, reason):
    with db() as con:
        _ensure(con)
        row = con.execute("SELECT id, ts, content FROM memories WHERE id=? AND source='fact'", (fact_id,)).fetchone()
        if not row:
            return False
        profile = json.loads(row['content']).get('profile', 'prex')
        con.execute('INSERT INTO memory_trash(ts,expires,fact_id,fact_ts,profile,content,reason) VALUES(?,?,?,?,?,?,?)',
                    (time.time(), time.time() + TRASH_DAYS * 86400, row['id'], row['ts'], profile, row['content'], reason))
        con.execute('DELETE FROM memories WHERE id=?', (fact_id,))
        _audit(con, 'retirado', fact_id, profile, reason)
        return True


def restore(trash_id):
    with db() as con:
        _ensure(con)
        row = con.execute('SELECT * FROM memory_trash WHERE id=?', (trash_id,)).fetchone()
        if not row or row['expires'] <= time.time():
            return False
        record = json.loads(row['content'])
        if exclusion_reason(record.get('fact', '') + ' ' + record.get('excerpt', '')):
            return False
        cursor = con.execute('INSERT INTO memories(ts,content,source) VALUES(?,?,?)', (row['fact_ts'], row['content'], 'fact'))
        con.execute('DELETE FROM memory_trash WHERE id=?', (trash_id,))
        _audit(con, 'restaurado', cursor.lastrowid, row['profile'], f"desde la papelera ({row['reason']})")
        return True


def edit_fact(fact_id, new_text):
    new_text = re.sub(r'\s+', ' ', str(new_text or '')).strip().rstrip('.')[:240]
    reason = exclusion_reason(new_text)
    if reason or len(new_text.split()) < 2:
        return False, reason or 'demasiado corto'
    with db() as con:
        _ensure(con)
        row = con.execute("SELECT content FROM memories WHERE id=? AND source='fact'", (fact_id,)).fetchone()
        if not row:
            return False, 'no existe'
        record = json.loads(row['content'])
        before, record['fact'] = record.get('fact', ''), new_text
        con.execute('UPDATE memories SET content=? WHERE id=?', (json.dumps(record, ensure_ascii=False), fact_id))
        _audit(con, 'corrección', fact_id, record.get('profile', 'prex'), casa('%CONDUCTOR%'), {'antes': before, 'despues': new_text})
        return True, None


def erase(fact_id, reason=casa('olvido pedido por %CONDUCTOR%')):
    """Remove an active or trashed fact and its recorded superseded lineage."""
    with db() as con:
        _ensure(con)
        active = con.execute("SELECT content FROM memories WHERE id=? AND source='fact'", (fact_id,)).fetchone()
        trashed = con.execute('SELECT * FROM memory_trash WHERE fact_id=? ORDER BY ts DESC', (fact_id,)).fetchall()
        if not active and not trashed:
            return False
        record = json.loads(active['content'] if active else trashed[0]['content'])
        profile = record.get('profile', 'prex')
        ids, texts = {fact_id}, {record.get('fact', '')}
        trash = con.execute('SELECT * FROM memory_trash WHERE profile=?', (profile,)).fetchall()
        changed = True
        while changed:
            changed = False
            for item in trash:
                fact = json.loads(item['content']).get('fact', '')
                parent = re.search(r'(?:sustituido por|contradicho por|duplicado de) #(\d+)', item['reason'] or '')
                linked = parent and int(parent.group(1)) in ids
                if item['fact_id'] in ids or linked or plain(fact) in {plain(t) for t in texts}:
                    if item['fact_id'] not in ids:
                        ids.add(item['fact_id'])
                        changed = True
                    texts.add(fact)
        for identifier in ids:
            con.execute("DELETE FROM memories WHERE id=? AND source='fact'", (identifier,))
            con.execute('DELETE FROM memory_trash WHERE fact_id=? AND profile=?', (identifier, profile))
            con.execute("UPDATE memory_audit SET detail='{}' WHERE fact_id=? AND profile=?", (identifier, profile))
        def scrub(value):
            if isinstance(value, dict):
                return {k: scrub(v) for k, v in value.items()}
            if isinstance(value, list):
                return [scrub(v) for v in value]
            if isinstance(value, str):
                for text in texts:
                    if text:
                        value = value.replace(text, '[olvidado]')
            return value
        for row in con.execute("SELECT id,payload FROM reports WHERE id LIKE 'sueno-%' OR id LIKE 'dia-%'").fetchall():
            try:
                payload = json.loads(row['payload'])
            except ValueError:
                continue
            cleaned = json.dumps(scrub(payload), ensure_ascii=False)
            if cleaned != row['payload']:
                con.execute('UPDATE reports SET payload=? WHERE id=?', (cleaned, row['id']))
        _audit(con, 'olvidado', fact_id, profile, reason)
        return True


def forget(query, profile='prex'):
    """Match active and trashed memories; ambiguous references require clarification."""
    candidates = active_facts(profile)
    with db() as con:
        _ensure(con)
        for row in con.execute('SELECT fact_id,content FROM memory_trash WHERE profile=?', (profile,)).fetchall():
            record = json.loads(row['content'])
            if not any(r['id'] == row['fact_id'] for r in candidates):
                candidates.append({'id': row['fact_id'], **record})
    scored = sorted(((_overlap(query, row['fact']), row) for row in candidates),
                    key=lambda item: item[0], reverse=True)
    scored = [item for item in scored if item[0] >= 0.5]
    if not scored:
        return 'none', None
    if len(scored) > 1 and scored[1][0] >= scored[0][0] - 0.15:
        return 'ambiguous', [row['fact'] for _, row in scored[:3]]
    if not erase(scored[0][1]['id']):
        return 'none', None
    return 'deleted', scored[0][1]['fact']


def forget_request(text):
    match = re.match(r"\s*(?:prex|kitt|karr)?[,\s]*(?:olv[ií]da(?:te)?(?: de)?|borra de tu memoria|"
                     r"borra el recuerdo de)\s+(?:que\s+)?(.{3,})", str(text), re.IGNORECASE | re.DOTALL)
    return match.group(1).strip().rstrip('.') if match else None


# --- Judging with the local model ------------------------------------------------------------------
def _ask(complete, prompt, max_tokens=12):
    message, _ = complete([{'role': 'system', 'content': 'Respondes solo con la palabra pedida, sin explicar.'},
                           {'role': 'user', 'content': prompt}], max_tokens=max_tokens, temperature=0)
    return plain((message or {}).get('content') or '').split(' ')[0] if message else ''


# Night judges think as long as they need: with time to reason (and these rules) 9B–12B models sort the
# sleep cases almost perfectly without retiring a good memory; with one-word answers they do retire some.
JUDGE_RULES = (
    'Eres el archivista de la memoria de PREX. Revisas sus recuerdos mientras duerme; tienes todo el tiempo que necesites. '
    'Piensa con calma antes de decidir. Un error que borre un recuerdo bueno es mucho peor que dejar un duplicado.\n'
    'Definiciones:\n'
    '- DUPLICADO: los dos recuerdos dicen exactamente lo mismo con otras palabras; borrar uno no pierde información.\n'
    '- CONTRADICE: el recuerdo más reciente corrige, sustituye o niega al antiguo; no pueden ser verdad a la vez.\n'
    '- DISTINTO: pueden ser verdad a la vez (temas distintos, o uno amplía al otro sin negarlo, o cada uno añade un dato propio).\n'
    'Termina SIEMPRE con una última línea exacta: RESPUESTA: <palabra>')


def _think(prompt, context=''):
    """Ask the night model; no final answer line means no decision (the memory stays)."""
    message, _ = _sleep_completion([{'role': 'system', 'content': JUDGE_RULES},
                                    {'role': 'user', 'content': f'{context}\n\n{prompt}'.strip()}])
    found = re.findall(r'RESPUESTA:\s*\**\s*([A-Za-zÁÉÍÓÚáéíóúÑñ]+)', (message or {}).get('content') or '', re.IGNORECASE)
    return plain(found[-1]) if found else ''


def relation(complete, older, newer, context=''):
    if complete is _sleep_completion:
        word = _think(f"Recuerdo A (más antiguo): {older}\nRecuerdo B (más reciente): {newer}\n"
                      "¿Qué relación hay entre A y B? Responde DUPLICADO, CONTRADICE o DISTINTO.", context)
        return {'duplicado': 'duplicate', 'contradice': 'contradicts'}.get(word, 'distinct')
    word = _ask(complete,
                f"Recuerdo A (más antiguo): {older}\nRecuerdo B (más reciente): {newer}\n"
                "¿Qué relación hay? Responde una palabra: DUPLICADO si dicen lo mismo, CONTRADICE si B corrige "
                "o sustituye a A, DISTINTO si tratan cosas compatibles.")
    return {'duplicado': 'duplicate', 'contradice': 'contradicts'}.get(word, 'distinct')


def supersede(fact_id, complete):
    """A new fact that replaces an older one of the same voice retires the older one."""
    facts = active_facts()
    new = next((f for f in facts if f['id'] == fact_id), None)
    if not new:
        return []
    retired = []
    for old in facts:
        if old['id'] == fact_id or old['profile'] != new['profile'] or _overlap(old['fact'], new['fact']) < 0.34:
            continue
        try:
            verdict = relation(complete, old['fact'], new['fact'])
        except Exception as exc:  # the model being down must never break a conversation
            log.info('Memoria: sin juicio de contradicción (%s)', exc)
            return retired
        if verdict in {'duplicate', 'contradicts'}:
            trash_fact(old['id'], f"sustituido por #{fact_id}" if verdict == 'contradicts' else f"duplicado de #{fact_id}")
            retired.append(old['fact'])
    return retired


# --- Automatic capture at the end of a conversation ---------------------------------------------
_SIGNALS = re.compile(r'\b(prefier\w*|me gusta\w*|me encanta\w*|odio|nunca|siempre|me llamo|llamame|mi nombre|'
                      r'he decidido|hemos decidido|decidido|quiero que|no quiero|no me hables|hablame|'
                      r'averia\w*|taller|revision\w*|falla\w*|ruido\w*|roto|rota|itv|neumatic\w*|ruedas?|'
                      r'he cambiado|hemos cambiado|cambie|degrad\w*|salud de la bateria|garantia)\b')
PROFILES = ('prex', 'kitt', 'karr')
_buffers = {p: {'turns': [], 'last': 0.0} for p in PROFILES}
_last_profile = None
_states = {p: {'last': 0.0, 'state': 'awake', 'slept': None, 'woke': None} for p in PROFILES}
_sleep_owner = None
_sleep_resource = threading.Lock()
_buffer_lock = threading.Lock()
_activity = {'last': 0.0}
_wake = threading.Event()


def has_signal(text):
    return bool(_SIGNALS.search(plain(text)))


def touch(profile='prex'):
    """Wake only this identity; another identity can suspend to yield shared resources."""
    if profile not in PROFILES:
        raise ValueError('Perfil desconocido')
    _activity['last'] = _states[profile]['last'] = time.time()
    _states[profile]['state'] = 'awake'
    if _sleeping.is_set():
        _wake.set()
        if _sleep_owner and _sleep_owner != profile:
            _states[_sleep_owner]['state'] = 'suspended'
    if _sleep_model['id'] or _sleep_model.get('restore'):
        _wake.set()
        _release_sleep_model()   # this request waits a few seconds for the 4B instead of failing


def wake_if_sleeping(profile='prex'):
    """touch() only if the night handover is active: opening the voicebox must not count as activity otherwise."""
    if _sleeping.is_set() or _sleep_model['id'] or _sleep_model.get('restore'):
        touch(profile)
        return True
    return False


_previous_turn = {}


def previous_user_turn(profile, max_age=300):
    """What the driver said just before, for «guárdalo» / «apúntalo» (None if too old or nothing)."""
    text, when = _previous_turn.get(profile, (None, 0))
    return text if text and time.time() - when <= max_age else None


def note_user_turn(profile, text):
    global _last_profile
    touch(profile)
    _previous_turn[profile] = (str(text)[:600], time.time())
    if os.getenv('PREX_MEMORY_AUTO', 'true').lower() != 'true':
        return
    flush_now = None
    with _buffer_lock:
        if _last_profile and _last_profile != profile and _buffers[_last_profile]['turns']:
            flush_now = (_last_profile, _buffers[_last_profile]['turns'])
            _buffers[_last_profile]['turns'] = []
        _last_profile = profile
        buffer = _buffers[profile]
        # The chat endpoint already bounds each turn to 4000 characters. Keep the
        # whole turn here: clipping could remove a trailing negation or opt-out.
        buffer['turns'] = (buffer['turns'] + [str(text)])[-20:]
        buffer['last'] = time.time()
    if flush_now:
        threading.Thread(target=capture, args=(*flush_now,), daemon=True, name='prex-memory-capture').start()


def _take_idle_buffer(idle_seconds, profile='prex'):
    with _buffer_lock:
        buffer = _buffers[profile]
        if buffer['turns'] and time.time() - buffer['last'] >= idle_seconds:
            taken = (profile, buffer['turns'])
            buffer['turns'] = []
            return taken
    return None


def _json_object(text):
    match = re.search(r'\{.*\}', str(text or ''), re.DOTALL)
    if not match:
        return None
    try:
        return json.loads(match.group(0))
    except ValueError:
        return None


# Automatic capture is deliberately conservative. A model may select a short
# user statement; it may not rewrite it, omit its negation or choose a partial quote.
_AUTO_OPT_OUT = re.compile(
    r'\b(?:no|nunca|mai)\b[^.!?\n]*\b'
    r'(?:guard\w*|memor\w*|record\w*|recuerd\w*|apunt\w*|anot\w*|registr\w*|des(?:a|ar|is|em|eu|in|at|ats))\b|'
    r'\b(?:sin guardar|sin memorizar|sin registrar|no ho desis|sense desar|off the record|entre nosotros)\b')
_AUTO_UNCERTAIN = re.compile(
    r'\b(?:si tuviera|si me gustara|si prefiriera|si fuera|si fuese|en caso de|'
    r'quiza|quizas|tal vez|a lo mejor|potser|aun no|todavia no|encara no|'
    r'no me he decidido|solo para est[aeo]|supongamos|supongo|imagina\w*|'
    r'hipotetic\w*|por ejemplo|un ejemplo|una broma|era broma|en broma|'
    r'no es cierto|no es verdad|me equivoque|lo retiro|es un supuesto)\b')
_AUTO_MAX_TURN = 4000
# Una orden o petición del momento (poner música, el GPS, llamar a alguien, subir el
# volumen) solo es verdad en ese instante: nunca es un recuerdo duradero. A capture() se
# le dice lo mismo en el prompt; esto es la red determinista. Se aplica sobre plain(turn).
# Solo si la frase EMPIEZA por la orden (imperativo, o "quiero que/puedes" + orden): "para", "llama ... a",
# "vamos a" o "ruta a" en mitad de una frase suelen ser hechos ("mi hermano se llama Juan y vive a dos calles").
_AUTO_TRANSIENT_ORDER = re.compile(
    r'(?:^|[.!?;]\s*)(?:(?:oye|eh|prex|kitt|karr|venga|vale|por favor)\b[\s,]*)*'
    r'(?:(?:quiero que|puedes|podrias|me puedes|me podrias)\s+)?'
    r'(?:(?:pon|ponme|pongas|poner|ponga|quita|quitame|quites|sube|subeme|subas|baja|bajame|bajes|cambia|cambies|'
    r'salta|reproduce|repite|pausa|apaga|apagues|enciende|enciendas|silencia|'
    r'subir|bajar|quitar|apagar|encender|cambiar|reproducir|silenciar)\b[^.!?\n]*\b'
    r'(?:musica|cancion\w*|tema|temazo|lista|playlist|volumen|radio|podcast|'
    r'gps|navegaci\w*|navegador|mapa|ruta|aire|climatizador|calefaccion|ventanilla\w*)\b'
    r'|para\s+(?:(?:la|el)\s+)?(?:musica|cancion|radio|podcast|tema|aire|calefaccion)\b'
    r'|(?:llama|llamame|llames|llamar|telefonea|marca)\s+(?:a|al)\b'
    r'|(?:llevame|llevanos|lleves|navega a|ponme rumbo|rumbo a)\b)')
# Salvaguarda: no tratar como orden pasajera si la frase lleva una marca duradera
# (preferencia/identidad/decisión permanente). Perder un hecho durable es el error grave.
_DURABLE_MARK = re.compile(
    r'\b(?:prefier\w*|me gusta\w*|me encanta\w*|odio|me llamo|llamame|mi nombre|'
    r'he decidido|hemos decidido|siempre|nunca|no me hables|hablame)\b')


def _automatic_capture_context_blocked(turns):
    # Check the complete batch before selecting excerpts or calling the model.
    # An opt-out in the next sentence/turn also protects the preceding statement.
    if any(not isinstance(turn, str) or len(turn) > _AUTO_MAX_TURN for turn in turns):
        return True
    # Per-turn checks preserve anchored exclusions; the joined batch also catches
    # an instruction split across turns, such as "no quiero" / "que lo guardes".
    for turn in [*turns, '\n'.join(turns)]:
        value = plain(turn)
        if (forget_request(turn) or exclusion_reason(turn) or
                _AUTO_OPT_OUT.search(value) or _AUTO_UNCERTAIN.search(value) or
                value in {'no', 'mentira', 'falso'}):
            return True
    return False


def _automatic_quoted_fact(turn):
    # Match save_fact's whitespace normalization in advance, and refuse rather
    # than truncate a complete statement. Only a short selected turn is kept,
    # never the conversation or the model's proposed interpretation.
    quote = re.sub(r'\s+', ' ', turn).strip()
    fact = casa('%CONDUCTOR% ha dicho: «') + quote + '»'
    if '?' in quote or '¿' in quote or len(quote.split()) < 2 or len(fact) > 240 or len(quote) > 300:
        return None
    return fact, quote


def capture(profile, turns, complete=None):
    """Select up to 3 brief, complete user statements; never persist model rewrites."""
    turns = list(turns)
    if profile not in PROFILES or _automatic_capture_context_blocked(turns):
        return []
    eligible = [turn for turn in turns if has_signal(turn) and _automatic_quoted_fact(turn)
                and not (_AUTO_TRANSIENT_ORDER.search(plain(turn))
                         and not _DURABLE_MARK.search(plain(turn)))]
    if not eligible:
        return []
    if complete is None:
        from app.prex_realtime import _lmstudio_completion as complete
    said = '\n'.join(f'{n}. {t}' for n, t in enumerate(eligible, 1))
    try:
        message, _ = complete([
            {'role': 'system', 'content': (
                casa('Selecciona declaraciones útiles para el futuro entre los turnos completos de %CONDUCTOR%. '
                'Devuelve SOLO JSON: '
                '{"hechos":[{"tipo":"preferencia|decision|dato|coche","cita":"..."}]}. '
                'Como máximo 3; lista vacía si nada merece recordarse. '
                'Guárdalo SOLO si seguiría importando dentro de unos días (algo duradero); ante la duda, no lo guardes. '
                'Cada cita debe copiar un turno completo, sin resumir, cortar, corregir ni omitir negaciones. '
                'No infieras hechos. Selecciona solo preferencias duraderas, decisiones con efecto duradero, '
                'datos estables o incidencias del coche. '
                'NO selecciones órdenes ni peticiones del momento (poner música, subir o bajar el volumen, '
                'poner el GPS o una ruta, llamar a alguien, cualquier "haz X ahora"): valen solo en ese '
                'instante y no se guardan. '
                'Tampoco preguntas, hipótesis, bromas, salud de personas, datos de terceros, secretos ni '
                'métricas cambiantes del coche.'))},
            {'role': 'user', 'content': casa('Turnos de %CONDUCTOR%:\n') + said},
        ], max_tokens=400, temperature=0)
    except Exception as exc:
        log.info('Memoria: captura sin modelo (%s)', exc)
        return []
    data = _json_object((message or {}).get('content'))
    if not isinstance(data, dict) or not isinstance(data.get('hechos'), list):
        return []
    saved, selected = [], set()
    for item in data['hechos'][:3]:
        if not isinstance(item, dict) or not isinstance(item.get('cita'), str):
            continue
        excerpt = item['cita']
        # Require a complete source turn, not a substring chosen by the model.
        matches = [turn for turn in eligible if excerpt.strip() == turn.strip()]
        if not matches:
            continue
        fact, quote = _automatic_quoted_fact(matches[0])
        if quote in selected:
            continue
        selected.add(quote)
        kind = KINDS.get(plain(item.get('tipo')), 'fact')
        status, value = save_fact(fact, profile, kind, quote, origin='auto')
        log.info('Memoria automática (%s): %s', profile, status)
        if status == 'saved':
            supersede(value, complete)
            saved.append(fact)
    return saved


# --- Sleep: the nightly Archivist ----------------------------------------------------------------
_sleeping = threading.Event()
_sleep_model = {'id': None}
SLEEP_MODEL_ID = 'prex-sueno'


def _lms():
    return os.getenv('PREX_LMS_BIN') or str(Path.home() / '.lmstudio/bin/lms')


def _lmstudio_url():
    return os.getenv('LMSTUDIO_URL', 'http://127.0.0.1:1234').rstrip('/')


_gpu_lock = threading.RLock()


def _voice_url():
    try:
        from app.prex_realtime import _find_voxcpm_url
        return _find_voxcpm_url()
    except Exception:
        return None


def _load_sleep_model():
    """Hand the GPU to the night model: pause the voice, unload the 4B, load PREX_SLEEP_MODEL.
    Returns None (and keeps the 4B) if no model is configured or it cannot be loaded."""
    model = os.getenv('PREX_SLEEP_MODEL', '').strip()
    if not model:
        return None
    with _gpu_lock:
        if _sleep_model['id']:
            return _sleep_model['id']
        import lmstudio
        try:
            voice = _voice_url()
            if voice:
                requests.post(voice + '/suspend', timeout=30).raise_for_status()
                _sleep_model['voice'] = voice
            with lmstudio.Client() as client:
                originals = [(m.get_info(), m.get_load_config()) for m in client.llm.list_loaded()]
                _sleep_model['restore'] = originals
                for m in client.llm.list_loaded():
                    m.unload()
                ratio = os.getenv('PREX_SLEEP_GPU', '1.0')
                client.llm.load_new_instance(model, SLEEP_MODEL_ID, config={
                    'contextLength': int(os.getenv('PREX_SLEEP_CONTEXT', '16384')),
                    'gpu': {'ratio': float(ratio)}, 'flashAttention': True})
            _sleep_model['id'] = SLEEP_MODEL_ID
            _sleep_model['key'] = model
            return SLEEP_MODEL_ID
        except Exception as exc:
            log.info('Sueño: no se pudo cargar %s (%s); sigo con el modelo normal', model, exc)
            _release_sleep_model()
            return None


def _swap_sleep_model(model):
    """Put another night model in the same slot (Guardian's night review may want a bigger one than the memory).
    Only while the night handover is active; False (and the slot empty) if it cannot be loaded."""
    with _gpu_lock:
        if not _sleep_model['id']:
            return False
        if _sleep_model.get('key') == model:
            return True
        import lmstudio
        try:
            with lmstudio.Client() as client:
                for m in client.llm.list_loaded():
                    if m.get_info().identifier == SLEEP_MODEL_ID:
                        m.unload()
                client.llm.load_new_instance(model, SLEEP_MODEL_ID, config={
                    'contextLength': int(os.getenv('PREX_SLEEP_CONTEXT', '16384')),
                    'gpu': {'ratio': float(os.getenv('PREX_GUARDIAN_NIGHT_GPU', '1.0'))}, 'flashAttention': True})
            _sleep_model['key'] = model
            return True
        except Exception as exc:
            log.info('Sueño: no se pudo cargar %s para Guardián (%s)', model, exc)
            _sleep_model['key'] = None
            return False


def _release_sleep_model():
    """Unload the night model, reload the day model exactly as it was and resume the voice."""
    with _gpu_lock:
        import lmstudio
        restore, voice = _sleep_model.pop('restore', None), _sleep_model.pop('voice', None)
        _sleep_model['id'] = None
        _sleep_model['key'] = None
        try:
            with lmstudio.Client() as client:
                for m in client.llm.list_loaded():
                    if m.get_info().identifier == SLEEP_MODEL_ID:
                        m.unload()
                loaded = {m.get_info().identifier for m in client.llm.list_loaded()}
        except Exception as exc:
            loaded = set()
            log.warning('Sueño: fallo al descargar el modelo de noche (%s)', exc)
        # The day model goes back with the budget run.py gives it (context, ONE parallel slot): the SDK's
        # saved config came back with 4 slots, whose memory then starves the voice.
        for info, _ in restore or []:
            if info.identifier in loaded:
                continue
            result = subprocess.run([_lms(), 'load', info.model_key, '-c', os.getenv('PREX_LMSTUDIO_CONTEXT', '8192'),
                                     '--parallel', os.getenv('PREX_LMSTUDIO_PARALLEL', '1'),
                                     '--identifier', info.identifier, '-y'], capture_output=True, text=True, timeout=300)
            if result.returncode != 0:
                log.warning('Sueño: no se pudo recargar %s', info.identifier)
        if voice:
            try:
                requests.post(voice + '/resume', timeout=120).raise_for_status()
            except requests.RequestException as exc:
                log.warning('Sueño: la voz no se reanudó (%s)', exc)


def _sleep_completion(messages, max_tokens=8192, temperature=0, **_):
    """The night model answers without the main model's lock, so a question from the driver is never kept waiting."""
    if _wake.is_set() or not _sleep_model['id']:
        raise RuntimeError('PREX se ha despertado')
    response = requests.post(f'{_lmstudio_url()}/v1/chat/completions', timeout=1800, json={
        'model': SLEEP_MODEL_ID, 'messages': messages, 'max_tokens': max(max_tokens, 8192), 'temperature': temperature})
    response.raise_for_status()
    return response.json()['choices'][0]['message'], SLEEP_MODEL_ID


class _Woken(Exception):
    pass


def run_sleep(complete=None, atlas=None, profile=None):
    """One night of cleaning. Every change is its own transaction, so waking up halfway is safe."""
    global _sleep_owner
    # Compatibility entry point schedules three isolated passes; it never mixes their records.
    if profile is None:
        if complete is None and _load_sleep_model():
            complete = _sleep_completion
        try:
            passes = [run_sleep(complete, atlas, p) for p in PROFILES]
        finally:
            if complete is _sleep_completion:
                _release_sleep_model()
        aggregate = dict(passes[-1])
        aggregate['retirados'] = [r for item in passes for r in item.get('retirados', [])]
        aggregate['conflictos_atlas'] = [r for item in passes for r in item.get('conflictos_atlas', [])]
        aggregate['estado'] = next((r['estado'] for r in passes if r['estado'] != 'completo'), 'completo')
        aggregate['perfiles'] = passes
        return aggregate
    if profile not in PROFILES:
        raise ValueError('Perfil desconocido')
    if not _sleep_resource.acquire(blocking=False):
        return {'perfil': profile, 'estado': 'pospuesto: recurso ocupado', 'retirados': [], 'conflictos_atlas': []}
    _sleep_owner = profile
    _states[profile]['state'] = 'sleeping'
    report = {'inicio': datetime.now().isoformat(timespec='seconds'), 'modelo': None, 'perfil': profile, 'retirados': [],
              'conflictos_atlas': [], 'purgados': 0, 'errores': [], 'estado': 'completo'}
    _wake.clear()
    _sleeping.set()
    try:
        if complete is None:
            from app.prex_realtime import _lmstudio_completion
            complete = _sleep_completion if _load_sleep_model() else _lmstudio_completion
            owns_model = complete is _sleep_completion
        else:
            owns_model = False
        report['modelo'] = _sleep_model['id'] or os.getenv('LMSTUDIO_MODEL', 'modelo normal')

        def check():
            if _wake.is_set():
                raise _Woken()

        def retire(fact, reason):
            check()
            if trash_fact(fact['id'], reason):
                report['retirados'].append({'perfil': fact['profile'], 'recuerdo': fact['fact'], 'motivo': reason})

        with db() as con:
            _ensure(con)
            report['purgados'] = con.execute('DELETE FROM memory_trash WHERE expires < ? AND profile=?', (time.time(), profile)).rowcount
        # 1. Forbidden content that slipped in (older rules, explicit "memoriza que").
        for fact in active_facts(profile):
            reason = exclusion_reason(fact['fact'])
            if reason:
                retire(fact, f'prohibido: {reason}')
        # 2. Temporary car states expire: "está en el taller" is not true forever.
        days = float(os.getenv('PREX_MEMORY_TRANSIENT_DAYS', '21'))
        for fact in active_facts(profile):
            if fact.get('kind') == 'vehicle' and re.search(
                    r'\b(esta en el taller|tiene su coche en el taller|en reparacion|esperando|pendiente de)\b',
                    plain(fact['fact'])) and time.time() - fact['ts'] > days * 86400:
                retire(fact, f'caducado: estado temporal de hace más de {days:g} días')
        # 3. Duplicates and contradictions: the newest of the driver's words wins.
        facts = active_facts(profile)
        gone = set()
        for i, old in enumerate(facts):
            for new in facts[i + 1:]:
                if old['id'] in gone or new['id'] in gone or old['profile'] != new['profile']:
                    continue
                if plain(old['fact']) == plain(new['fact']):
                    retire(old, f"duplicado de #{new['id']}")
                    gone.add(old['id'])
                elif _overlap(old['fact'], new['fact']) >= 0.34:
                    check()
                    others = '\n'.join(f"- {f['fact']}" for f in facts if f['id'] not in (old['id'], new['id']))
                    verdict = relation(complete, old['fact'], new['fact'],
                                       f'Otros recuerdos actuales de este perfil (contexto, no se juzgan ahora):\n{others}')
                    if verdict != 'distinct':
                        retire(old, f"{'duplicado de' if verdict == 'duplicate' else 'contradicho por'} #{new['id']}")
                        gone.add(old['id'])
        # 4. Clashes with reviewed Atlas documents are reported, never resolved by force.
        if atlas is None:
            from app.prex_integration import atlas_service_recall as atlas
        for fact in active_facts(profile)[:15]:
            check()
            hits = atlas(fact['fact'], fact['profile']) or []
            if not hits:
                continue
            question = (f"Documento revisado de Atlas (fuente fiable): {hits[0]['text'][:600]}\nRecuerdo: {fact['fact']}\n"
                        "¿El recuerdo contradice al documento? Responde SI o NO.")
            word = _think(question) if complete is _sleep_completion else _ask(complete, question)
            if word == 'si':
                report['conflictos_atlas'].append({'perfil': fact['profile'], 'recuerdo': fact['fact'],
                                                   'documento': hits[0]['source']})
    except _Woken:
        report['estado'] = casa('interrumpido: %CONDUCTOR% ha hablado')
    except Exception as exc:
        report['estado'] = 'interrumpido por un error'
        report['errores'].append(str(exc)[:300])
    finally:
        try:
            if owns_model:
                _release_sleep_model()
        finally:
            _sleeping.clear()
            _states[profile]['state'] = 'resting' if report['estado'] == 'completo' else ('awake' if _states[profile]['state'] == 'awake' else 'suspended')
            _sleep_owner = None
            _sleep_resource.release()
    report['fin'] = datetime.now().isoformat(timespec='seconds')
    _store_report(f"sueno-{profile}-{datetime.now():%Y-%m-%d}-{time.time_ns()}", report)
    log.info('Sueño de PREX: %s, %d retirados, %d conflictos con Atlas', report['estado'],
             len(report['retirados']), len(report['conflictos_atlas']))
    return report


def wake_up(app=None, profile='prex'):
    """Morning: voices warm and the day's summary ready, from Guardian's current report."""
    if profile not in PROFILES:
        raise ValueError('Perfil desconocido')
    _states[profile]['state'] = 'awake'
    from app import prex_integration
    if app is not None:
        from app.prex_realtime import _warm_voxcpm
        _warm_voxcpm(app)
    prex_integration.refresh_guardian(force=True)
    guardian = prex_integration.guardian_snapshot() or {}
    diagnostic = guardian.get('diagnostic') or {}
    night = latest_report(f'sueno-{profile}-') or {}
    # The night review's VIGILAR/TALLER notes go first (only PREX's profile says them, once).
    notes = []
    if profile == 'prex':
        from app import prex_guardian_noche
        notes = prex_guardian_noche.morning_notes()
    summary = {'perfil': profile, 'fecha': datetime.now().strftime('%Y-%m-%d'),
               'coche': {'nivel': diagnostic.get('nivel_global', 'sin informe de Guardian'),
                         'avisos': notes + [h.get('acción_recomendada') or h.get('hecho_observado')
                                            for h in diagnostic.get('hallazgos', [])[:5]]},
               'pendiente': [f"Revisar: {c['recuerdo']} (choca con {c['documento']})"
                             for c in night.get('conflictos_atlas', [])]}
    _store_report(f"dia-{profile}-{summary['fecha']}", summary)
    return summary


def morning_notice(profile='prex'):
    """Consume today's Guardian notice once per identity; never read another identity's report."""
    if profile not in PROFILES:
        raise ValueError('Perfil desconocido')
    now = datetime.now()
    if not int(os.getenv('PREX_MORNING_START', '6')) <= now.hour < int(os.getenv('PREX_MORNING_END', '12')):
        return None
    report_id = f'dia-{profile}-{now:%Y-%m-%d}'
    with db() as con:
        row = con.execute('SELECT payload FROM reports WHERE id=?', (report_id,)).fetchone()
        if not row:
            return None
        summary = json.loads(row['payload'])
        warnings = [str(v).strip() for v in (summary.get('coche') or {}).get('avisos', []) if v]
        if summary.get('announced') or summary.get('perfil') != profile or not warnings:
            return None
        summary['announced'] = time.time()
        con.execute('UPDATE reports SET payload=? WHERE id=?', (json.dumps(summary, ensure_ascii=False), report_id))
        return 'En el informe de Guardian hay un aviso: ' + warnings[0][:180].rstrip('.') + '.'


def _store_report(report_id, payload):
    with db() as con:
        con.execute('INSERT OR REPLACE INTO reports(id,ts,payload) VALUES(?,?,?)',
                    (report_id, time.time(), json.dumps(payload, ensure_ascii=False)))


def latest_report(prefix):
    with db() as con:
        row = con.execute('SELECT payload FROM reports WHERE id LIKE ? ORDER BY ts DESC LIMIT 1', (prefix + '%',)).fetchone()
    return json.loads(row['payload']) if row else None


def trash_items():
    with db() as con:
        _ensure(con)
        rows = con.execute('SELECT id, ts, expires, profile, content, reason FROM memory_trash ORDER BY ts DESC').fetchall()
    return [{'id': r['id'], 'ts': r['ts'], 'expires': r['expires'], 'profile': r['profile'],
             'fact': json.loads(r['content']).get('fact', ''), 'reason': r['reason']} for r in rows]


def _background(app):
    while True:
        time.sleep(30)
        night = {'complete': None}
        try:
            today, hour = datetime.now().strftime('%Y-%m-%d'), datetime.now().hour
            for profile in PROFILES:
                suffix = profile.upper()
                idle = float(os.getenv(f'PREX_MEMORY_IDLE_SECONDS_{suffix}', os.getenv('PREX_MEMORY_IDLE_SECONDS', '180')))
                taken = _take_idle_buffer(idle, profile)
                if taken:
                    capture(*taken)
                state = _states[profile]
                start = int(os.getenv(f'PREX_SLEEP_START_{suffix}', os.getenv('PREX_SLEEP_START', '3')))
                end = int(os.getenv(f'PREX_SLEEP_END_{suffix}', os.getenv('PREX_SLEEP_END', '6')))
                sleep_idle = float(os.getenv(f'PREX_SLEEP_IDLE_MINUTES_{suffix}', os.getenv('PREX_SLEEP_IDLE_MINUTES', '30'))) * 60
                enabled = os.getenv(f'PREX_SLEEP_{suffix}', os.getenv('PREX_SLEEP', 'true')).lower() == 'true'
                window = start <= hour < end if start < end else hour >= start or hour < end
                if enabled and window and state['slept'] != today and time.time() - state['last'] >= sleep_idle \
                        and time.time() - _activity['last'] >= sleep_idle:
                    if night['complete'] is None:
                        # One GPU handover for every identity due tonight, not one per identity.
                        from app.prex_realtime import _lmstudio_completion
                        night['complete'] = _sleep_completion if _load_sleep_model() else _lmstudio_completion
                    report = run_sleep(night['complete'], profile=profile)
                    if report['estado'] == 'completo':
                        state['slept'] = today
                if state['slept'] == today and state['woke'] != today and not window:
                    wake_up(app, profile)
                    state['woke'] = today
            _guardian_night_review(today, hour, night)
        except Exception:
            log.exception('Memoria: error en la tarea de fondo')
        finally:
            if night.get('complete') is _sleep_completion:
                _release_sleep_model()


_guardian_night = {'day': None}


def _guardian_night_review(today, hour, night):
    """Guardian's night review (app/prex_guardian_noche.py) after every identity has slept, with its own model
    if PREX_GUARDIAN_NIGHT_MODEL is set. Off unless PREX_GUARDIAN_NIGHT=true (enabled only after its evaluation)."""
    if os.getenv('PREX_GUARDIAN_NIGHT', 'false').lower() != 'true' or _guardian_night['day'] == today:
        return
    start, end = int(os.getenv('PREX_SLEEP_START', '3')), int(os.getenv('PREX_SLEEP_END', '6'))
    window = start <= hour < end if start < end else hour >= start or hour < end
    idle = float(os.getenv('PREX_SLEEP_IDLE_MINUTES', '30')) * 60
    if not window or time.time() - _activity['last'] < idle or any(_states[p]['slept'] != today for p in PROFILES):
        return
    if night['complete'] is None and _load_sleep_model():
        night['complete'] = _sleep_completion
    if night['complete'] is not _sleep_completion:
        return
    model = os.getenv('PREX_GUARDIAN_NIGHT_MODEL', '').strip()
    if model and not _swap_sleep_model(model):
        return
    from app import prex_guardian_noche
    prex_guardian_noche.review(lambda messages: _sleep_completion(messages))
    _guardian_night['day'] = today


def start_background(app):
    if os.getenv('PREX_MEMORY_BACKGROUND', 'true').lower() == 'true':
        threading.Thread(target=_background, args=(app,), daemon=True, name='prex-memory').start()


def register_memory_routes(app):
    from flask import jsonify, render_template, request

    @app.get('/memoria')
    def memory_page():
        # What PREX, KITT and KARR remember, where it came from, and the trash; protected like every page.
        return render_template('memoria.html', conductor=casa('%CONDUCTOR%'))

    @app.get('/api/memoria')
    def memory_state():
        return jsonify({'facts': active_facts(), 'trash': trash_items(),
                        'sleep': latest_report('sueno-'), 'day': latest_report('dia-'),
                        'profiles': {p: {'state': _states[p]['state'],
                                         'sleep': latest_report(f'sueno-{p}-'),
                                         'day': latest_report(f'dia-{p}-')} for p in PROFILES}})

    @app.post('/api/memoria/<action>')
    def memory_action(action):
        body = request.get_json(silent=True)
        if not isinstance(body, dict):
            body = {}
        profile = str(body.get('profile') or 'prex')
        if profile not in PROFILES:
            return jsonify({'ok': False, 'error': 'Perfil desconocido'}), 400
        # Found by the fuzzer: a non-numeric id raised ValueError (HTTP 500).
        try:
            item = int(body.get('id') or 0)
        except (TypeError, ValueError, OverflowError):
            item = -1
        if not 0 <= item < 2**62:  # SQLite integers are 64-bit: 2**63 overflowed (HTTP 500)
            return jsonify({'ok': False, 'error': 'Identificador no válido'}), 400
        if action == 'forget':
            ok, error = erase(item), None
        elif action == 'restore':
            ok, error = restore(item), None
        elif action == 'edit':
            ok, error = edit_fact(item, body.get('fact'))
        elif action == 'sleep':
            if _sleeping.is_set():
                return jsonify({'ok': False, 'error': 'Ya está durmiendo'}), 409
            threading.Thread(target=lambda: (run_sleep(profile=profile), wake_up(app, profile)), daemon=True, name='prex-sleep-now').start()
            return jsonify({'ok': True})
        else:
            return jsonify({'ok': False, 'error': 'Acción desconocida'}), 404
        return jsonify({'ok': bool(ok), 'error': error}), (200 if ok else 400)
