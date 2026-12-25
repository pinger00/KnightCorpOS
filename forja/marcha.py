"""Poner en marcha lo que se ha traído de la Forja, y volver a lo de antes si no va.

Nada se cambia hasta que pasa las pruebas, y las pruebas corren dentro de la jaula, sobre una copia. Después, el código avanza
un paso; si PREX no arranca con él, retrocede solo. Las apps se compilan y se dejan en ~/KnightOS: instalarlas en un móvil lo
hace la persona. Lo que toca la dirección (EPAS) o la panda solo pasa si la persona acepta el riesgo."""
import json, os, re, shutil, subprocess, tempfile, threading, time, urllib.request

import knightos_forja as k

RAMA = re.compile(r'forja/\d{8}-\d{6}')
ANTES, PUESTO = 'refs/forja/antes', 'refs/forja/puesto'
LIBRERIAS = {'requirements-lock.txt', 'requirements.txt', 'requirements-stt.txt', 'requirements-tts.txt', 'requirements-tts-lock.txt'}
TRABAJO = {'activo': False, 'p': '', 'paso': '', 'bien': None, 'texto': ''}
cerrojo = threading.Lock()


def git(repo, *a, falla=True):
    r = subprocess.run(['git', '-C', repo, *a], capture_output=True, text=True, errors='replace')
    if r.returncode and falla: raise k.Fallo((r.stderr or r.stdout).strip()[-600:])
    return r.stdout.strip() if not r.returncode else None


def pendiente(repo):
    """La última rama traída que aún no está en marcha."""
    for l in (git(repo, 'for-each-ref', '--sort=-refname', '--no-merged=HEAD', '--format=%(refname:short)', 'refs/heads/forja', falla=False) or '').splitlines():
        if RAMA.fullmatch(l): return l
    return ''


def se_puede_volver(repo):
    p = git(repo, 'rev-parse', '-q', '--verify', PUESTO, falla=False)
    return bool(p and git(repo, 'rev-parse', '-q', '--verify', ANTES, falla=False) and p == git(repo, 'rev-parse', 'HEAD'))


def ver():
    return {'proyectos': {n: {'rama': pendiente(r), 'volver': se_puede_volver(r)} for n, r in k.presentes().items()}, 'trabajo': dict(TRABAJO)}


def _paso(x): TRABAJO['paso'] = x


def _limpio(repo):
    if git(repo, 'status', '--porcelain', '--untracked-files=no'): raise k.Fallo(k.t('m_sin_guardar', r=repo))


def juntar(nombre, repo, rama, acepto=False):
    """El commit que resultaría, sin tocar nada todavía: ni la carpeta ni la rama."""
    r = subprocess.run(['git', '-C', repo, 'merge-tree', '--write-tree', 'HEAD', rama], capture_output=True, text=True, errors='replace')
    if r.returncode == 1: raise k.Fallo(k.t('m_choca'))
    if r.returncode: raise k.Fallo(r.stderr.strip()[-600:])
    arbol = r.stdout.split()[0]; ficheros = [x for x in git(repo, 'diff', '--name-only', '--no-renames', '-z', '--no-ext-diff', 'HEAD', arbol).split('\0') if x]
    malos = k.delicados(nombre, ficheros)
    if malos and not acepto: raise k.Peligro(malos)
    if nombre == 'server' and LIBRERIAS & set(ficheros): raise k.Fallo(k.t('m_librerias'))
    quien = ['-c', 'user.name=Knight OS', '-c', 'user.email=knightos@localhost']
    return git(repo, *quien, 'commit-tree', arbol, '-p', 'HEAD', '-p', rama, '-m', k.t('m_commit', r=rama)), ficheros


def _pruebas(commit, cuales=('tests',)):
    """Las pruebas del servidor, encerradas: sin claves, sin internet y sobre una copia. (código, resumen, las que fallan)"""
    t = tempfile.mkdtemp(prefix='forja-probar-'); d = os.path.join(t, 'server'); os.mkdir(d)      # con su nombre: alguna prueba lo mira
    try:
        a = subprocess.Popen(['git', '-C', k.SERVER, 'archive', commit], stdout=subprocess.PIPE)
        subprocess.run(['tar', '-x', '-C', d], stdin=a.stdout, check=True); a.stdout.close()
        if a.wait(): raise k.Fallo('git archive')
        ws = os.path.join(k.TALLER, 'server'); m = [(modo, o, d + '/.venv' if q == os.path.join(ws, '.venv') else q) for modo, o, q in k.montajes() if q != k.TALLER]
        rc, out, _ = k.correr(['bash', '-c', 'exec .venv/bin/python -m pytest -q -rfE -p no:cacheprovider "$@" 2>&1', '-', *cuales], [('escribir', d, d), *m], d)
        l = [x for x in out.splitlines() if x.strip()]
        return rc, (l or [''])[-1].strip('= '), {x.split(' - ')[0].split(' ', 1)[1] for x in l if re.match(r'(FAILED|ERROR) \S*tests/', x)}, '\n'.join(l[-12:])[-1200:]
    finally:
        shutil.rmtree(t, ignore_errors=True)


def probar_server(commit):
    """Solo cuentan los fallos nuevos: alguna prueba puede no ir dentro de la jaula aunque el código esté bien."""
    rc, fin, malas, cola = _pruebas(commit)
    if not rc: return fin
    if rc == 1 and malas:
        de_antes = [f for f in sorted({x.split('::')[0] for x in malas}) if git(k.SERVER, 'cat-file', '-e', f'HEAD:{f}', falla=False) is not None]
        ya = _pruebas('HEAD', de_antes)[2] if de_antes else set()      # las mismas, con el código de antes
        if malas <= ya: return k.t('m_ya_fallaba', t=fin)
        cola = '\n'.join(sorted(malas - ya)[:15])
    raise k.Fallo(k.t('m_pruebas_mal', t=cola))


def _puerto():
    try:
        for l in open(os.path.join(k.SERVER, '.env'), encoding='utf-8'):
            if l.startswith('PREX_PORT='): return int(l.split('=', 1)[1].strip().strip('"\''))
    except (OSError, ValueError): pass
    return 8443


def prex_activo():
    if os.environ.get('KNIGHTOS_FORJA_PRUEBA'): return False      # las pruebas nunca tocan el PREX de este equipo
    return subprocess.run(['systemctl', '--user', 'is-active', '-q', 'prex.service']).returncode == 0 if shutil.which('systemctl') else False


def reiniciar(espera=240):
    """Reinicia PREX y dice si ha vuelto a contestar."""
    if subprocess.run(['systemctl', '--user', 'restart', 'prex.service'], capture_output=True).returncode: return False
    fin = time.time() + espera; ab = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    while time.time() < fin:
        time.sleep(2)
        try:
            with ab.open(f'http://127.0.0.1:{_puerto()}/health', timeout=4) as r: json.loads(r.read()); return prex_activo()
        except (OSError, ValueError): pass
        e = dict(l.split('=', 1) for l in subprocess.run(['systemctl', '--user', 'show', 'prex.service', '-p', 'NRestarts,ActiveState'], capture_output=True, text=True).stdout.split() if '=' in l)
        if e.get('ActiveState') == 'failed' or int(e.get('NRestarts') or 0) >= 2: return False      # ya se ha caído dos veces: no va a arrancar
    return False


def compilar(nombre, repo):
    """La app ya compilada y firmada con la llave de esta casa, en ~/KnightOS."""
    PB = os.path.join(k.C, 'prexpilot-build'); jdk = os.path.join(PB, 'jdk-17.0.20.1+1'); fuera = os.path.join(k.HOME, 'KnightOS')
    if not os.path.isdir(jdk): raise k.Fallo(k.t('m_sin_herramientas'))
    if nombre == 'prexpilot': orden, env = ['herramientas/compilar.sh'], {}
    else: orden, env = ['./gradlew', '--offline', '-q', 'testReleaseUnitTest', 'assembleRelease'], {'JAVA_HOME': jdk, 'ANDROID_HOME': os.path.join(PB, 'sdk')}
    try: r = subprocess.run(orden, cwd=repo, env={**os.environ, **env}, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors='replace', timeout=3600)
    except subprocess.TimeoutExpired: raise k.Fallo(k.t('m_no_compila', t='…'))
    if r.returncode: raise k.Fallo(k.t('m_no_compila', t=r.stdout[-1200:]))
    apk = os.path.join(repo, 'salida', f"PrexPilot-{git(repo, 'rev-parse', '--short', 'HEAD')}.apk") if nombre == 'prexpilot' else os.path.join(repo, 'app/build/outputs/apk/release/app-release.apk')
    if not os.path.isfile(apk): raise k.Fallo(k.t('m_no_compila', t=r.stdout[-600:]))
    os.makedirs(fuera, exist_ok=True); d = os.path.join(fuera, 'PrexPilot.apk' if nombre == 'prexpilot' else 'KnightCorp-OS.apk')
    shutil.copyfile(apk, d + '.nuevo'); os.replace(d + '.nuevo', d); return d


def poner(nombre, acepto=False):
    repo = k.presentes().get(nombre)
    if not repo: raise k.Fallo(k.t('no_proyecto', n=nombre, l=', '.join(k.presentes())))
    rama = pendiente(repo)
    if not rama: raise k.Fallo(k.t('m_nada'))
    _limpio(repo); antes = git(repo, 'rev-parse', 'HEAD'); _paso('juntando'); commit, _ = juntar(nombre, repo, rama, acepto); dicho = ''
    if nombre == 'server': _paso('probando'); dicho = probar_server(commit)
    _limpio(repo)
    if git(repo, 'rev-parse', 'HEAD') != antes: raise k.Fallo(k.t('m_ha_cambiado'))      # alguien ha seguido trabajando mientras tanto
    git(repo, 'merge', '-q', '--ff-only', commit)
    try:
        if nombre == 'server':
            if prex_activo():
                _paso('reiniciando')
                if not reiniciar(): raise k.Fallo(k.t('m_no_arranca'))
                texto = k.t('m_listo_prex', t=dicho)
            else: texto = k.t('m_listo_parado', t=dicho)
        elif nombre in ('app', 'prexpilot'): _paso('compilando'); texto = k.t('m_listo_app', r=compilar(nombre, repo))
        else: texto = k.t('m_listo_otro')
    except BaseException:
        git(repo, 'reset', '-q', '--keep', antes)
        if TRABAJO['paso'] == 'reiniciando': _paso('volviendo'); reiniciar()      # con el código de antes, que sí iba
        raise
    git(repo, 'update-ref', ANTES, antes); git(repo, 'update-ref', PUESTO, commit); return texto


def volver(nombre):
    repo = k.presentes().get(nombre)
    if not repo or not se_puede_volver(repo): raise k.Fallo(k.t('m_no_volver'))
    _limpio(repo); _paso('volviendo'); git(repo, 'reset', '-q', '--keep', ANTES)
    git(repo, 'update-ref', '-d', PUESTO); git(repo, 'update-ref', '-d', ANTES)
    if nombre == 'server' and prex_activo() and not reiniciar(): raise k.Fallo(k.t('m_no_arranca'))
    if nombre in ('app', 'prexpilot'): _paso('compilando'); return k.t('m_vuelto_app', r=compilar(nombre, repo))
    return k.t('m_vuelto')


def mirar(nombre):
    """Lo delicado que se pondría en marcha, para avisar antes de empezar."""
    repo = k.presentes().get(nombre); rama = pendiente(repo) if repo else ''
    if not rama: return []
    try: juntar(nombre, repo, rama)
    except k.Peligro as e: return e.ficheros
    except k.Fallo: pass      # lo dirá «poner»
    return []


def empezar(que, nombre, **mas):
    with cerrojo:
        if TRABAJO['activo']: raise k.Fallo(k.t('m_ocupado'))
        TRABAJO.update(activo=True, p=nombre, paso='juntando' if que is poner else 'volviendo', bien=None, texto='')

    def hace():
        try: TRABAJO.update(texto=que(nombre, **mas), bien=True)
        except k.Fallo as e: TRABAJO.update(texto=str(e), bien=False)
        except Exception as e: TRABAJO.update(texto=f'{type(e).__name__}: {e}'[:500], bien=False)
        finally: TRABAJO['activo'] = False
    threading.Thread(target=hace, daemon=False).start(); return dict(TRABAJO)      # si se cierra la página, termina lo que está haciendo
