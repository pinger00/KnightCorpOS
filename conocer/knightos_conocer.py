#!/usr/bin/env python3
"""Conocer mi coche: qué hardware hay, si es compatible y si PrexPilot entiende este coche. Todo antes de tocar la dirección.

Es un asistente: una pantalla, una cosa. Del móvil lee sus características y lo que PrexPilot ha grabado; nunca manda nada al coche.
A la panda la prepara el móvil. En él escribe dos ficheros pequeños: el visto bueno con la copia que hay guardada aquí (el
«recibo» que pide la pantalla de la dirección) y el que enciende esa pantalla.
Las preguntas sobre el coche siguen el manual de NotAutopilot (notautopilot.com/wiki)."""
import hashlib, json, os, re, subprocess, sys, tempfile, threading, time

AQUI = os.path.dirname(os.path.realpath(__file__)); RAIZ = os.path.dirname(AQUI)
sys.path[:0] = [AQUI, os.path.join(RAIZ, 'lib'), os.path.join(RAIZ, 'grafico')]
import coche, equipo, movil, pagina_local, textos
from pagina_local import Fallo

HOME = os.path.expanduser('~'); CONF = os.path.join(HOME, '.config/knightos'); GUARDADO = os.path.join(CONF, 'mi-coche.json')
CASA = os.path.join(HOME, 'Documents/KnightOS/prex/server-data/casa.json')
CAN, VIAJES, PANDA = '/sdcard/Download/prexpilot/can', '/sdcard/Download/prexpilot/viajes/v11', '/sdcard/flowpilot/panda-lista'
RECIBO, PANTALLA, COPIAS_MOVIL = '/sdcard/flowpilot/epas-recibo', '/sdcard/flowpilot/epas-pantalla', '/sdcard/Download/prexpilot/epas-backup'
COPIAS = os.path.join(HOME, 'KnightOS-copia-direccion')
EPAS_MD5, EPAS_BYTES = '9e51ddd80606fbdaaf604c73c8dde0d1', 258048      # la única versión que PrexPilot sabe preparar
RESPUESTAS = {'uso': {'prex', 'piloto'}, 'modelo': {'s', 'x', 'otro'}, 'autopilot': {'si', 'no', 'ns'}, 'crucero': {'si', 'no', 'ns'}, 'pines': {'si', 'no', 'ns'}}
cerrojo = threading.Lock()


def _idioma():
    try: c = open(os.path.join(HOME, '.config/prex/idioma')).read().strip()
    except OSError: c = os.environ.get('LANG', 'es')
    return 'es' if c[:2] in ('es', 'ca', 'gl', 'eu') else c[:2]


def t(clave):
    d = textos.idiomas('conocer'); return (d.get(_idioma()) or d.get('en') or d['es'])['conocer'].get(clave) or d['es']['conocer'][clave]


def leer():
    try:
        with open(GUARDADO, encoding='utf-8') as f: d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError): return {}


def guardar(**que):
    with cerrojo:
        d = {**leer(), **que}; os.makedirs(CONF, mode=0o700, exist_ok=True)
        f = tempfile.NamedTemporaryFile('w', dir=CONF, delete=False, encoding='utf-8')
        with f: json.dump(d, f, ensure_ascii=False, indent=1)
        os.replace(f.name, GUARDADO)
    return d


# ------------------------------------------------------------------------------------------- las preguntas
def propuesta():
    """Lo que PREX ya sabe del coche de esta casa."""
    try: c = json.load(open(CASA, encoding='utf-8')).get('coche') or {}
    except (OSError, ValueError, AttributeError): return {}
    m = str(c.get('modelo', '')) if isinstance(c, dict) else ''
    return {'modelo': 's' if re.search(r'\bS\b', m) else 'x' if re.search(r'\bX\b', m) else 'otro' if m else '', 'ano': c.get('ano') if isinstance(c.get('ano'), int) else None}


def valorar(r):
    """Lo que dice el manual de NAP sobre cada respuesta. Probado por este proyecto: Model S de 2013."""
    m, a = r.get('modelo'), r.get('ano'); d = equipo.dato; out = []
    if m: out.append(d('modelo_coche', 'bien' if m == 's' else 'no', '', '' if m == 's' else 'solo_model_s'))
    if a: out.append(d('ano', 'bien' if 2012 <= a <= 2013 else 'quiza' if a == 2014 else 'no', str(a), 'transicion' if a == 2014 else '' if a in (2012, 2013) else 'ano_fuera'))
    if r.get('autopilot'): out.append(d('autopilot', {'no': 'bien', 'si': 'no', 'ns': 'falta'}[r['autopilot']], '', {'si': 'ya_autopilot', 'ns': 'mira_camara'}.get(r['autopilot'], '')))
    if r.get('crucero'): out.append(d('crucero_serie', {'si': 'bien', 'no': 'no', 'ns': 'falta'}[r['crucero']], '', {'no': 'sin_crucero', 'ns': 'mira_crucero'}.get(r['crucero'], '')))
    if r.get('pines'): out.append(d('pines', {'si': 'bien', 'no': 'quiza', 'ns': 'falta'}[r['pines']], '', {'no': 'sin_pines', 'ns': 'mira_pines'}.get(r['pines'], '')))
    e = {x['estado'] for x in out}
    return {'datos': out, 'veredicto': 'no' if 'no' in e else 'falta' if len(out) < 5 or 'falta' in e else 'quiza' if 'quiza' in e else 'bien'}


def respuestas(d):
    """Lo contestado y, para lo demás, lo que PREX ya sabe: lo que la página enseña marcado es lo que cuenta."""
    return {**{k: v for k, v in propuesta().items() if v}, **(d.get('respuestas') or {})}


def responder(p):
    r = leer().get('respuestas') or {}
    for k, v in p.items():
        if k in RESPUESTAS and v in RESPUESTAS[k]: r[k] = v
        elif k == 'ano' and isinstance(v, int) and 2008 <= v <= 2100: r[k] = v
        else: raise Fallo(t('respuesta_mala'))
    guardar(respuestas=r); return estado({})


def hecho(cual):
    """Por dónde va el asistente, para seguir ahí otro día. No abre ninguna puerta: eso lo miran el recibo y el móvil."""
    guardar(hechos=sorted({*(leer().get('hechos') or []), cual}))


# ------------------------------------------------------------------------------------------- el hardware
def mirar(p=None):
    import servidor
    info = servidor.info_equipo(); tel = []; obd = equipo.lector_obd()
    for m in equipo.moviles():
        x = {'serie': m['serie'], 'conexion': m['estado']}
        d = equipo.movil(m['serie']) if m['estado'] == 'device' else None
        if d:
            obd = obd or d.pop('obd'); x.update(d); x['panda'] = bool(_panda(m['serie'])[1])
            if x['panda']: hecho('panda')
        tel.append(x)
    return {'ordenador': equipo.ordenador(info, info['componentes']), 'moviles': tel, 'pandas': equipo.pandas(), 'obd': obd, 'windows': bool(info['wsl'])}


def _serie(s):
    if s not in {m['serie'] for m in equipo.moviles() if m['estado'] == 'device'}: raise Fallo(t('sin_movil'))
    return s


def _panda(s):
    """(NAP | OTRA, número) de la panda que su dueño ha dado por suya en el móvil, o ('', '')."""
    m = re.fullmatch('(NAP|OTRA) ([0-9a-f]{24})', equipo._adb(s, f'cat {PANDA} 2>/dev/null').strip()); return m.groups() if m else ('', '')


# ------------------------------------------------------------------------------------------- el recibo para la pantalla de la dirección
def _recibo(s):
    return dict(l.strip().split('=', 1) for l in equipo._adb(s, f'cat {RECIBO} 2>/dev/null').splitlines() if '=' in l)


def _escribe_recibo(s, **que):
    d = {k: v for k, v in {**_recibo(s), **que}.items() if k in ('coche', 'panda', 'copia') and re.fullmatch('[0-9a-z]{2,64}', v)}
    texto = ' '.join(f'{k}={v}' for k, v in sorted(d.items()))
    r = subprocess.run(['adb', '-s', s, 'shell', f"mkdir -p /sdcard/flowpilot && printf '%s\\n' {texto} > {RECIBO} && touch {PANTALLA} && cat {RECIBO}"], capture_output=True, text=True, timeout=20)
    if sorted(r.stdout.split()) != sorted(texto.split()): raise Fallo(t('no_escrito'))


def visto(p):
    """Solo con todo «Bien»: enciende la pantalla de la dirección para la panda que PrexPilot ya escucha."""
    s = _serie(p.get('movil'))
    if pasos(leer())['listo'] != 'bien': raise Fallo(t('visto_falta'))
    lleva, n = _panda(s)
    if not n: raise Fallo(t('visto_panda'))
    if lleva != 'NAP': raise Fallo(t('visto_otra'))
    _escribe_recibo(s, coche='bien', panda=n); hecho('visto'); return {'ok': True}


def copia(p):
    """Trae del móvil la lectura de la dirección, comprueba que es la compatible y la guarda aquí. Solo entonces lo apunta en el móvil."""
    s = _serie(p.get('movil')); l = sorted(x.strip() for x in equipo._adb(s, f'ls {COPIAS_MOVIL}/*.bin 2>/dev/null').splitlines())
    l = [x for x in l if re.fullmatch(re.escape(COPIAS_MOVIL) + r'/[0-9]{8}-[0-9]{6}-[0-9a-f]{32}\.bin', x)]
    if not l: raise Fallo(t('copia_no_hay'))
    b = subprocess.run(['adb', '-s', s, 'exec-out', f'cat {l[-1]}'], capture_output=True, timeout=60).stdout
    if len(b) != EPAS_BYTES or hashlib.md5(b).hexdigest() != EPAS_MD5: raise Fallo(t('copia_mala'))
    os.makedirs(COPIAS, mode=0o700, exist_ok=True); f = os.path.join(COPIAS, os.path.basename(l[-1])); tmp = f + '.nuevo'
    with open(tmp, 'wb') as h: h.write(b); h.flush(); os.fsync(h.fileno())
    os.replace(tmp, f)
    with open(f, 'rb') as h: sha = hashlib.sha256(h.read()).hexdigest()
    if sha != hashlib.sha256(b).hexdigest(): raise Fallo(t('copia_mala'))
    _escribe_recibo(s, copia=sha); hecho('copia'); return {'ok': True, 'donde': f}


# ------------------------------------------------------------------------------------------- las grabaciones
def grabaciones(serie):
    out = []
    for tipo, donde in (('can', f'{CAN}/*.csv'), ('viaje', f'{VIAJES}/*/salidas.jsonl')):
        for l in equipo._adb(serie, f'stat -c "%s|%n" {donde} 2>/dev/null', 25).splitlines():
            n, _, r = l.strip().partition('|')
            if n.isdigit() and int(n) > 20000 and re.fullmatch(r'/sdcard/[\w./-]+', r): out.append({'tipo': tipo, 'ruta': r, 'mb': round(int(n) / 1e6, 1)})
    return sorted(out, key=lambda x: x['ruta'].split('/')[-1 if x['tipo'] == 'can' else -2], reverse=True)


def _lineas(serie, ruta):
    """Del móvil al comprobador sin dejar copia: la grabación lleva posiciones y no hace falta guardarla."""
    p = subprocess.Popen(['adb', '-s', serie, 'exec-out', f'cat {ruta}'], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, errors='replace', bufsize=1 << 20)
    try:
        yield from p.stdout
        if p.wait(20): raise Fallo(t('movil_cortado'))
    finally:
        if p.poll() is None: p.kill()
        p.stdout.close(); p.wait()


TRABAJO = {'activo': False, 'hechas': 0, 'total': 0, 'error': ''}


def _resumen(r):       # sin el número de la panda ni nada que diga por dónde se ha ido
    return {k: r[k] for k in ('veredicto', 'datos', 'segundos', 'fecha', 'mensajes', 'desconocidos', 'firmware', 'filas') if k in r}


def _analiza(fuentes):
    try:
        can, via = [], []
        for tipo, lineas in fuentes:
            if tipo == 'can': can.append(coche.comprobar(coche.Lector().leer(lineas)))
            else: via.append(movil.analizar(lineas))
            TRABAJO['hechas'] += 1
        g = {'cuando': int(time.time())}
        if can: g['can'] = {**coche.juntar(can), 'desconocidos': sorted({x for r in can for x in r['desconocidos']}), 'cada': [_resumen(r) for r in can]}
        orden = {'no': 2, 'si': 3, 'faltan': 1, 'nada': 0}
        if via: g['piloto'] = _resumen(max(via, key=lambda r: (orden[r['veredicto']], r['filas'])))
        guardar(**g)
    except Fallo as e: TRABAJO['error'] = str(e)
    except Exception as e:
        print(f'conocer: {type(e).__name__}: {e}', file=sys.stderr, flush=True); TRABAJO['error'] = t('no_se_pudo')
    finally: TRABAJO['activo'] = False


def analizar(p):
    if p.get('fichero'):
        r = os.path.expanduser(str(p['fichero'])); ok = os.path.isfile(r) and r.endswith(('.csv', '.jsonl'))
        if not ok: raise Fallo(t('fichero_malo'))
        fuentes = [('can' if r.endswith('.csv') else 'viaje', open(r, encoding='utf-8', errors='replace'))]
    else:
        s = _serie(p.get('movil')); hay = grabaciones(s); fuentes = [(g['tipo'], _lineas(s, g['ruta'])) for tipo in ('can', 'viaje') for g in [x for x in hay if x['tipo'] == tipo][:5]]
        if not fuentes: raise Fallo(t('sin_grabaciones'))
    with cerrojo:
        if TRABAJO['activo']: raise Fallo(t('ya_en_marcha'))
        TRABAJO.update(activo=True, hechas=0, total=len(fuentes), error='')
    threading.Thread(target=_analiza, args=(fuentes,), daemon=True).start(); return dict(TRABAJO)


# ------------------------------------------------------------------------------------------- el resultado
def pasos(d):
    """Los cuatro pasos antes de la dirección. Ninguno dice «puedes parchear»: eso lo decide la lectura de la propia EPAS."""
    co = valorar(respuestas(d))['veredicto']; can = (d.get('can') or {}).get('veredicto', 'falta'); pi = (d.get('piloto') or {}).get('veredicto', 'falta')
    n = {'si': 'bien', 'no': 'no'}
    r = {'coche': co, 'can': n.get(can, 'falta'), 'piloto': n.get(pi, 'falta')}
    e = set(r.values()); r['listo'] = 'no' if 'no' in e else 'falta' if 'falta' in e else 'bien'
    return r


def estado(_):
    d = leer(); return {'respuestas': respuestas(d), 'guardadas': bool(d.get('respuestas')), 'coche': valorar(respuestas(d)), 'can': d.get('can'),
                        'piloto': d.get('piloto'), 'cuando': d.get('cuando'), 'pasos': pasos(d), 'hechos': d.get('hechos') or [], 'trabajo': dict(TRABAJO)}


def borrar(_):
    if TRABAJO['activo']: raise Fallo(t('ya_en_marcha'))
    if os.path.exists(GUARDADO): os.unlink(GUARDADO)
    return estado({})


GET = {'/api/estado': estado, '/api/equipo': mirar, '/api/grabaciones': lambda p: {'lista': grabaciones(_serie(p.get('movil')))}}
POST = {'/api/responder': responder, '/api/analizar': analizar, '/api/borrar': borrar, '/api/visto': visto, '/api/copia': copia}


def main(a):
    if a[:1] == ['fichero'] and len(a) > 1:       # sin página: knightos-conocer fichero grabación.csv …
        malo = False
        for r in a[1:]:
            with open(r, encoding='utf-8', errors='replace') as f: x = coche.comprobar(coche.Lector().leer(f)) if r.endswith('.csv') else movil.analizar(f)
            print(f"{os.path.basename(r)}: {t('v_' + x['veredicto'])}"); malo |= x['veredicto'] == 'no'
            for y in x['datos']: print(f"  [{t('e_' + y['estado'])}] {t('d_' + y['id'])} {t('p_' + y['valor']) if y['valor'] in ('no_aparece', 'otro_formato', 'llega_poco', 'sin_datos') else y['valor']}")
        return 1 if malo else 0
    if a not in ([], ['--sin-navegador']): print(t('ayuda')); return 2
    return pagina_local.servir(os.path.join(AQUI, 'conocer.html'), 'conocer', GET, POST, os.path.join(CONF, 'conocer'), ver_navegador=not a, generico=t('no_se_pudo'))


if __name__ == '__main__': sys.exit(main(sys.argv[1:]))
