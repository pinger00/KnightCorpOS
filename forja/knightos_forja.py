#!/usr/bin/env python3
"""La Forja: desarrollar Knight OS con la inteligencia artificial que elija cada uno.

El programa que trabaja con la IA es OpenCode, metido en una jaula (bubblewrap): ve una copia del código y nada más de
este equipo. No ve claves, recuerdos, viajes ni la red de casa, y no puede tocar lo que está en marcha. Lo que haga
se queda en su copia hasta que tú lo traes con «traer», y va a una rama aparte.

  knightos-forja                     abre la Forja en el navegador (la portada, con todo en botones)
  knightos-forja chat                abre directamente el chat
  knightos-forja terminal [proyecto] lo mismo, en la terminal
  knightos-forja ia                  enseña las IA que hay; «ia <modelo>» elige una, «ia casa» o «ia fuera», dónde buscarla
  knightos-forja entrar <servicio>   conecta una cuenta o una clave (openai, claude-agent, github-copilot, openrouter…)
  knightos-forja traer [proyecto]    trae lo hecho a una rama «forja/…» del código de verdad, sin mezclarla
  … traer o poner … --acepto-el-riesgo   si el cambio toca la dirección o la panda (peligro de muerte)
  knightos-forja actualizar          pone las copias al día con el código de verdad
  knightos-forja estado | parar
  knightos-forja preguntar <texto>   una pregunta que solo puede leer (la usa PREX); contesta en JSON

La IA «de casa» es LM Studio: gratis y sin internet. Una «de fuera» recibe lo que lea de esa copia del código.
Solo biblioteca estándar de Python 3.
"""
import base64, contextlib, glob, json, os, re, secrets, shutil, signal, subprocess, sys, tempfile, threading, time, urllib.error, urllib.request

AQUI = os.path.dirname(os.path.realpath(__file__))
sys.path[:0] = [AQUI, os.path.join(AQUI, '../lib')]
import puente, textos
from navegador import abrir_navegador

HOME = os.path.expanduser('~')
C = os.path.join(HOME, 'Documents/KnightOS')
SERVER = os.path.join(C, 'prex/server')
PROYECTOS = {'server': SERVER, 'app': os.path.join(C, 'prex/app'), 'prexpilot': os.path.join(C, 'prexpilot-build/nap-java'),
             'instalador': os.path.join(C, 'prex-instalador')}
TALLER = os.path.join(HOME, 'KnightOS/Forja')
CONF = os.path.join(HOME, '.config/knightos')
CASA = os.path.join(HOME, '.local/share/knightos-forja')      # la carpeta personal de la jaula: sesiones y cuentas de IA
PUERTO = 17610
UNIDAD = 'knightos-forja'
if os.environ.get('KNIGHTOS_FORJA_PRUEBA'):          # las pruebas, sin cruzarse con la Forja de verdad
    PUERTO, UNIDAD = PUERTO + 1000, UNIDAD + '-prueba'


def _idioma():
    try:
        c = open(os.path.join(HOME, '.config/prex/idioma')).read().strip()
    except OSError:
        c = os.environ.get('LANG', 'es')
    return 'es' if c[:2] in ('ca', 'gl', 'eu') else c[:2]      # como el asistente


_T = textos.idiomas('forja')
def t(clave, **k):
    i = _idioma()
    return (_T.get(i, _T['en'])['forja'].get(clave) or _T['es']['forja'][clave]).format(**k)


class Fallo(Exception):
    pass


class Peligro(Fallo):
    """Toca la dirección o la panda: se puede seguir, pero solo si la persona acepta el riesgo."""
    def __init__(self, ficheros):
        self.ficheros = ficheros
        super().__init__(t('peligro', l='\n  '.join(ficheros[:20])))


# ---------------------------------------------------------------------------------------- ajustes
def ajustes():
    try:
        d = json.load(open(os.path.join(CONF, 'forja.json'), encoding='utf-8'))
    except (OSError, ValueError):
        d = {}
    return {'donde': d.get('donde') if d.get('donde') in ('casa', 'fuera') else 'casa', 'modelo': str(d.get('modelo') or '')}


def guardar(**cambios):
    os.makedirs(CONF, mode=0o700, exist_ok=True)
    d = {**ajustes(), **cambios}; ruta = os.path.join(CONF, 'forja.json')
    with open(ruta + '.nuevo', 'w', encoding='utf-8') as f:
        json.dump(d, f, ensure_ascii=False, indent=1)
    os.replace(ruta + '.nuevo', ruta)
    return d


def opencode():
    for r in (os.environ.get('KNIGHTOS_OPENCODE'), os.path.join(HOME, '.local/lib/knightos/opencode')):
        if r and os.access(r, os.X_OK):
            return os.path.realpath(r)
    raise Fallo(t('falta_opencode'))


def claude():
    """Claude Code, si este equipo lo tiene: OpenCode lo usa para quien entra con su cuenta de Claude."""
    r = os.environ.get('PREX_CLAUDE_CLI') or shutil.which('claude')
    if not r:        # el que trae la app de escritorio: su carpeta cambia con cada versión, vale la última
        r = max(glob.glob(os.path.join(HOME, '.config/Claude/claude-code/*/*/claude')),
                key=lambda x: [int(n) for n in re.findall(r'\d+', x.split('/')[-3])], default=None)
    return os.path.realpath(r) if r and os.access(r, os.X_OK) else None


def url_cerebro():
    """LM Studio de este equipo; si no, el que usa PREX, o el de otro equipo por el nodo."""
    urls = [os.environ.get('KNIGHTOS_LMSTUDIO'), 'http://127.0.0.1:1234']
    try:
        for l in open(os.path.join(SERVER, '.env'), encoding='utf-8'):
            if l.startswith('LMSTUDIO_URL='):
                urls.append(l.split('=', 1)[1].strip().strip('"\'').removesuffix('/v1'))
    except OSError:
        pass
    urls.append('http://127.0.0.1:27234')
    for u in urls:
        if u:
            try:
                puente.modelos(u, espera=3); return u
            except (OSError, ValueError):
                pass
    return None


def lista_salida():
    fuera = []
    for r in (os.path.join(AQUI, 'salida.conf'), os.path.join(CONF, 'forja-salida.conf')):
        try:
            fuera += [l.strip() for l in open(r, encoding='utf-8') if l.strip() and not l.startswith('#')]
        except OSError:
            pass
    return fuera


# ------------------------------------------------------------------------------------------ la jaula
PERMISOS = [{'action': 'external_directory', 'resource': '*', 'effect': 'allow'},
            {'action': 'edit', 'resource': '*epas*', 'effect': 'deny'}, {'action': 'edit', 'resource': '*panda/*', 'effect': 'deny'}]
SOLO_LEER = [{'action': a, 'resource': '*', 'effect': 'deny'} for a in ('edit', 'webfetch', 'websearch', 'subagent', 'question', 'skill')]


def config(aj, pregunta=False):
    """La configuración de OpenCode. Va montada de solo lectura: ni la IA ni la página pueden cambiarla."""
    c = {'$schema': 'https://opencode.ai/config.json', 'update': 'disable', 'instructions': [] if pregunta else ['/forja/programa/guia.md'], 'permissions': PERMISOS + (SOLO_LEER if pregunta else [])}
    if aj['modelo']:
        c['model'] = aj['modelo'].split('#')[0]
    if aj['donde'] == 'casa':
        c['policies'] = [{'action': 'provider.use', 'resource': '*', 'effect': 'deny'},
                         {'action': 'provider.use', 'resource': 'lmstudio', 'effect': 'allow'}]
    return c


@contextlib.contextmanager
def jaula(aj, montar=(), carpeta=TALLER, web=False, coche=False, pregunta=False, ia=True, env=None, vuelta=False):
    """Devuelve lanzar(orden, **popen) -> Popen dentro de la jaula, con los puentes puestos mientras dure el «with»."""
    if not shutil.which('bwrap'):
        raise Fallo(t('falta_bwrap'))
    if os.path.realpath(HOME) in ('/', '/usr'):
        raise Fallo('HOME')
    d = tempfile.mkdtemp(prefix='forja-', dir=os.environ.get('XDG_RUNTIME_DIR') or None); abiertos = []
    try:
        enchufes = os.path.join(d, 'enchufes'); os.mkdir(enchufes, 0o700)
        os.makedirs(CASA, mode=0o700, exist_ok=True); os.chmod(CASA, 0o700)
        with open(os.path.join(d, 'opencode.json'), 'w', encoding='utf-8') as f:
            json.dump(config(aj, pregunta), f, ensure_ascii=False, indent=1)
        entorno = {'HOME': HOME, 'PATH': '/forja/bin:/usr/local/bin:/usr/bin:/bin', 'LANG': 'C.UTF-8', 'TERM': os.environ.get('TERM', 'xterm-256color'),
                   'OPENCODE_CONFIG': '/forja/opencode.json', 'OPENCODE_CONFIG_PROJECT_DISABLE': '1', 'OPENCODE_DISABLE_AUTOUPDATE': '1',
                   'OPENCODE_DISABLE_FREE_MODELS': '1', 'GIT_CONFIG_GLOBAL': '/forja/gitconfig', 'PYTHONDONTWRITEBYTECODE': '1'}
        # UTF-8 sin depender del idioma del equipo, y siempre como «La Forja»
        with open(os.path.join(d, 'gitconfig'), 'w', encoding='utf-8') as f:
            f.write('[user]\n\tname = La Forja\n\temail = forja@localhost\n[safe]\n\tdirectory = *\n[core]\n\thooksPath = /dev/null\n[init]\n\tdefaultBranch = main\n')
        with open(os.path.join(d, 'hosts'), 'w') as f:
            f.write('127.0.0.1 localhost forja\n::1 localhost\n')
        if ia and aj['donde'] == 'casa':
            entorno['OPENCODE_DISABLE_MODELS_FETCH'] = '1'
        if ia:
            url = url_cerebro()
            if url:
                abiertos.append(puente.servir_modelo(os.path.join(enchufes, 'modelo.sock'), url))
            elif aj['donde'] == 'casa':
                raise Fallo(t('sin_cerebro'))
            if aj['donde'] == 'fuera':
                abiertos.append(puente.servir_salida(os.path.join(enchufes, 'salida.sock'), lista_salida(),
                                                     lambda x: print(f'salida negada: {x}', file=sys.stderr, flush=True)))
                entorno |= {'HTTPS_PROXY': 'http://127.0.0.1:3128', 'HTTP_PROXY': 'http://127.0.0.1:3128', 'NO_PROXY': '127.0.0.1,localhost'}
        if coche and os.path.exists(os.path.join(SERVER, 'tools/leer_coche.py')):
            abiertos.append(puente.servir_coche(os.path.join(enchufes, 'coche.sock'),
                                                [os.path.join(SERVER, '.venv/bin/python'), 'tools/leer_coche.py'], SERVER))
        vuelta = vuelta and aj['donde'] == 'fuera'
        if vuelta:
            entorno['FORJA_VUELTA'] = '1'
        entorno |= env or {}
        a = ['bwrap', '--unshare-all', '--die-with-parent', '--clearenv', '--hostname', 'forja', '--proc', '/proc', '--dev', '/dev', '--tmpfs', '/tmp',
             '--ro-bind', '/usr', '/usr', '--dir', '/etc', '--dir', '/var']
        for x in ('/bin', '/sbin', '/lib', '/lib32', '/lib64'):
            if os.path.islink(x):
                a += ['--symlink', os.readlink(x), x]
            elif os.path.isdir(x):
                a += ['--ro-bind', x, x]
        for x in ('/etc/ssl', '/etc/pki', '/etc/ca-certificates', '/etc/alternatives', '/etc/passwd', '/etc/group', '/etc/ld.so.cache',
                  '/etc/localtime', '/etc/nsswitch.conf'):
            a += ['--ro-bind-try', x, x]
        if web:      # la contraseña, en un fichero: en la orden la vería cualquiera con «ps»
            entorno['FORJA_WEB'] = '1'
            with os.fdopen(os.open(os.path.join(d, 'clave'), os.O_WRONLY | os.O_CREAT, 0o600), 'w') as f:
                f.write(_contrasena())
            a += ['--ro-bind', os.path.join(d, 'clave'), '/forja/clave']
        a += ['--bind', CASA, HOME, '--bind', enchufes, '/enchufes', '--dir', '/forja/bin', '--ro-bind', AQUI, '/forja/programa',
              '--ro-bind', os.path.join(d, 'opencode.json'), '/forja/opencode.json', '--ro-bind', os.path.join(d, 'hosts'), '/etc/hosts', '--ro-bind', os.path.join(d, 'gitconfig'), '/forja/gitconfig']
        if ia:
            a += ['--ro-bind', opencode(), '/forja/bin/opencode']
            if aj['donde'] == 'fuera' and claude():
                a += ['--ro-bind', claude(), '/forja/bin/claude']; entorno['OPENCODE_CLAUDE_PATH'] = '/forja/bin/claude'
        if coche:
            a += ['--ro-bind', os.path.join(AQUI, 'coche'), '/forja/bin/coche']
        for modo, origen, destino in montar:
            a += [{'leer': '--ro-bind', 'escribir': '--bind', 'tapar': '--ro-bind-data'}[modo], origen, destino]
        for k, v in entorno.items():
            a += ['--setenv', k, v]
        a += ['--chdir', carpeta, '--', '/usr/bin/python3', '-I', '/forja/programa/dentro.py']

        def lanzar(orden, **k):
            p = subprocess.Popen(a + list(orden), **k)
            if web:
                abiertos.append(puente.abrir_puerto(PUERTO, puente.por_fichero(os.path.join(enchufes, 'web.sock'))))
            if vuelta and not any(isinstance(x, puente.Vueltas) for x in abiertos):
                abiertos.append(puente.Vueltas(enchufes))
            return p
        yield lanzar
    finally:
        for s in abiertos:
            with contextlib.suppress(Exception):
                puente.cerrar(s)
        shutil.rmtree(d, ignore_errors=True)


def correr(orden, montar, carpeta, aj=None, ia=False, **k):
    with jaula(aj or ajustes(), montar, carpeta, ia=ia) as lanzar:
        p = lanzar(orden, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding='utf-8', errors='replace', stdin=subprocess.DEVNULL, **k)
        out, err = p.communicate()
        return p.returncode, out.strip(), err.strip()


# ---------------------------------------------------------------------------------- las copias del código
def presentes():
    return {n: r for n, r in PROYECTOS.items() if os.path.isdir(r) and os.path.exists(os.path.join(r, '.git'))}


def git_dir(repo):
    r = subprocess.run(['git', '-C', repo, 'rev-parse', '--path-format=absolute', '--git-common-dir'], capture_output=True, text=True)
    if r.returncode:
        raise Fallo(r.stderr.strip())
    return r.stdout.strip()


def cabeza(repo):
    return subprocess.run(['git', '-C', repo, 'rev-parse', 'HEAD'], capture_output=True, text=True, check=True).stdout.strip()


def preparar():
    """Una copia por proyecto en ~/KnightOS/Forja. La copia se hace dentro de la jaula y sin enlaces al original."""
    hay = presentes()
    if not hay:
        raise Fallo(t('sin_codigo'))
    os.makedirs(TALLER, mode=0o700, exist_ok=True)
    for n, repo in hay.items():
        ws = os.path.join(TALLER, n)
        if os.path.exists(os.path.join(ws, '.forja-lista')) or os.path.exists(os.path.join(ws, '.git/forja-lista')):
            continue
        print('  ' + t('copiando', n=n), flush=True)
        if os.path.isdir(ws) and os.listdir(ws):      # se cortó a mitad de la copia: se aparta (no se borra) y se empieza otra
            os.rename(ws, ws + time.strftime('.a-medias-%Y%m%d-%H%M%S'))
        os.makedirs(ws, exist_ok=True)
        g, h = git_dir(repo), cabeza(repo)
        guion = 'set -e; git init -q .; git fetch -q /origen "$1"; git checkout -q -b forja "$1"; git update-ref refs/forja/base "$1"; touch .git/forja-lista'
        rc, _, err = correr(['bash', '-c', guion, '-', h], [('escribir', ws, ws), ('leer', g, '/origen')], ws)
        if rc:
            raise Fallo(err or f'git: {rc}')
    return hay


def montajes():
    """El taller, con lo que hace falta para pasar las pruebas del servidor (su Python, de solo lectura)."""
    m = [('escribir', TALLER, TALLER)]
    venv = os.path.join(SERVER, '.venv')
    if os.path.isdir(venv) and os.path.isdir(os.path.join(TALLER, 'server')):
        # en su sitio (sus programas lo buscan ahí) y dentro de la copia, donde se usa
        m += [('leer', os.path.realpath(venv), venv), ('leer', os.path.realpath(venv), os.path.join(TALLER, 'server/.venv'))]
        for x in ('entorno', 'modelo'):      # «¿quién habla?», que también tiene pruebas
            x = os.path.join(HOME, 'Documents/KnightOS/verificador-voz', x)
            if os.path.isdir(x):
                m.append(('leer', x, x))
        base = os.path.realpath(os.path.join(venv, 'bin/python'))
        uv = os.path.join(HOME, '.local/share/uv/python')
        if base.startswith(uv + '/'):
            m.append(('leer', uv, uv))
    return m


def protegidos(nombre):
    pre = nombre + '/'
    return [l.strip()[len(pre):] for l in open(os.path.join(AQUI, 'protegidos.txt'), encoding='utf-8') if l.startswith(pre)]


def delicados(nombre, ficheros):
    """De esos ficheros, los que pueden mover el volante o quitar una protección."""
    malos = sorted(set(protegidos(nombre)) & set(ficheros))
    return malos + [f for f in ficheros if nombre in ('prexpilot', 'app') and 'epas' in f.lower() and f not in malos]


def traer(nombre, mensaje='', acepto=False):
    repo = presentes().get(nombre); ws = os.path.join(TALLER, nombre)
    if not repo or not os.path.exists(os.path.join(ws, '.git/forja-lista')):
        raise Fallo(t('no_proyecto', n=nombre, l=', '.join(presentes())))
    sale = tempfile.mkdtemp(prefix='forja-traer-')
    try:
        guion = ('set -e; git add -A; git diff --cached --quiet || git commit -q -m "$1"; '
                 'n=$(git rev-list --count refs/forja/base..HEAD); [ "$n" = 0 ] && { echo nada; exit 0; }; '
                 'git update-ref refs/heads/forja-traer HEAD; git bundle create -q /salida/cambios.bundle refs/forja/base..refs/heads/forja-traer; echo "$n"')
        rc, out, err = correr(['bash', '-c', guion, '-', mensaje or t('mensaje_commit')], [('escribir', ws, ws), ('escribir', sale, '/salida')], ws)
        if rc:
            raise Fallo(err or f'git: {rc}')
        if out.endswith('nada'):
            return None
        rama = 'forja/' + time.strftime('%Y%m%d-%H%M%S'); G = ['git', '-C', repo]
        # Lo que viene de la jaula es un fichero de cambios, nunca un repositorio con ajustes propios
        r = subprocess.run([*G, '-c', 'fetch.fsckObjects=true', 'fetch', '-q', '--no-tags', os.path.join(sale, 'cambios.bundle'), f'refs/heads/forja-traer:refs/forja/llegada'],
                           capture_output=True, text=True)
        if r.returncode:
            raise Fallo(r.stderr.strip())
        base = subprocess.run([*G, 'merge-base', 'HEAD', 'refs/forja/llegada'], capture_output=True, text=True).stdout.strip()
        cambiados = subprocess.run([*G, 'diff', '--name-only', '--no-renames', '-z', '--no-ext-diff', base, 'refs/forja/llegada'],
                                   capture_output=True, text=True, check=True).stdout.split('\0')
        malos = delicados(nombre, cambiados)
        if malos and not acepto:
            subprocess.run([*G, 'update-ref', '-d', 'refs/forja/llegada'])
            raise Peligro(malos)
        subprocess.run([*G, 'branch', '--no-track', rama, 'refs/forja/llegada'], check=True)
        subprocess.run([*G, 'update-ref', '-d', 'refs/forja/llegada'])
        resumen = subprocess.run([*G, 'diff', '--stat', '--no-ext-diff', base, rama], capture_output=True, text=True).stdout.rstrip()
        return rama, repo, resumen
    finally:
        shutil.rmtree(sale, ignore_errors=True)


def actualizar(decir=None):
    for n, repo in preparar().items():
        ws = os.path.join(TALLER, n); h = cabeza(repo)
        guion = ('set -e; [ "$(git rev-parse refs/forja/base)" = "$1" ] && { echo igual; exit 0; }; git add -A; git diff --cached --quiet || git commit -q -m "$2"; '
                 'v=""; T=refs/forja/traido; if git rev-parse -q --verify $T >/dev/null; then git diff --quiet $T HEAD && v=si; fi; '   # ¿lo hecho ya estaba traído?
                 'git fetch -q /origen "$1"; if git merge -q --no-edit FETCH_HEAD >/dev/null 2>&1; then git update-ref refs/forja/base "$1"; '
                 'if [ -n "$v" ]; then git update-ref $T HEAD; else git update-ref -d $T; fi; echo hecho; '
                 'else git merge --abort; echo choque; fi')
        rc, out, err = correr(['bash', '-c', guion, '-', h, t('mensaje_commit')], [('escribir', ws, ws), ('leer', git_dir(repo), '/origen')], ws)
        if rc:
            raise Fallo(f'{n}: {err}')
        (decir or print)('  ' + t('act_' + out.split()[-1], n=n))


# ------------------------------------------------------------------------------------------ el servidor
def _contrasena(nueva=False):
    r = os.path.join(CONF, 'forja-clave')
    if nueva or not os.path.exists(r):
        os.makedirs(CONF, mode=0o700, exist_ok=True)
        with os.fdopen(os.open(r, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), 'w') as f:
            f.write(secrets.token_urlsafe(32))
    return open(r).read().strip()


def api(ruta, datos=None, metodo=None, espera=20):
    q = urllib.request.Request(f'http://127.0.0.1:{PUERTO}{ruta}', None if datos is None else json.dumps(datos).encode(), method=metodo,
                               headers={'Content-Type': 'application/json', 'Authorization': 'Basic ' + base64.b64encode(f'opencode:{_contrasena()}'.encode()).decode()})
    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(q, timeout=espera) as r:
        b = r.read()
    return json.loads(b) if b else None


def en_marcha():
    try:
        return bool(api('/api/info', espera=3).get('version'))
    except (OSError, ValueError, AttributeError):
        return False


def servir():
    """El servidor de la Forja en primer plano (lo lanza «abrir» como servicio)."""
    preparar()
    with jaula(ajustes(), montajes(), TALLER, web=True, vuelta=True) as lanzar:
        p = lanzar(['opencode', 'serve', '--port', '4096'], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL)
        signal.signal(signal.SIGTERM, lambda *a: p.terminate())
        return p.wait()


def arrancar():
    if en_marcha():
        return
    preparar(); opencode()
    if ajustes()['donde'] == 'casa' and not url_cerebro():
        raise Fallo(t('sin_cerebro'))
    yo = [sys.executable, '-I', os.path.join(AQUI, 'knightos_forja.py'), '_servir']
    pasar = [f'--setenv={k}={os.environ[k]}' for k in ('HOME', 'KNIGHTOS_OPENCODE', 'KNIGHTOS_LMSTUDIO', 'KNIGHTOS_FORJA_PRUEBA', 'PATH', 'LANG') if k in os.environ]
    r = subprocess.run(['systemd-run', '--user', '--quiet', '--collect', f'--unit={UNIDAD}', '--description=Knight OS: la Forja', *pasar, *yo], capture_output=True, text=True) \
        if shutil.which('systemd-run') else None
    if r is None or r.returncode:
        p = subprocess.Popen(yo, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        with open(os.path.join(CONF, UNIDAD + '.pid'), 'w') as f:
            f.write(str(p.pid))
    for _ in range(60):
        time.sleep(0.5)
        if en_marcha():
            return
    raise Fallo(t('no_arranca', u=UNIDAD))


def abrir(ver=True):
    arrancar()
    url = f'http://127.0.0.1:{PUERTO}/auth/connect/' + api('/api/pair', {})['code']
    print(t('abierta', url=url))
    if ver:
        abrir_navegador(url)


def parar():
    if shutil.which('systemctl'):
        subprocess.run(['systemctl', '--user', 'stop', UNIDAD + '.service'], capture_output=True)
    r = os.path.join(CONF, UNIDAD + '.pid')      # la que se abrió sin systemd
    try:
        n = int(open(r).read()); os.unlink(r)
        if b'knightos_forja.py' in open(f'/proc/{n}/cmdline', 'rb').read():      # que no sea ya otro programa
            os.kill(n, signal.SIGTERM)
            for _ in range(50):
                os.kill(n, 0); time.sleep(0.1)
    except (OSError, ValueError):
        pass


# ------------------------------------------------------------------------------------------- qué IA
def ver_ias():
    """(de casa, de fuera): las de fuera solo si está permitido salir y hay alguna cuenta conectada."""
    url = url_cerebro(); casa = puente.modelos(url) if url else []
    fuera = []
    if ajustes()['donde'] == 'fuera':
        rc, out, err = correr(['opencode', 'models', '--standalone'], [('escribir', TALLER, TALLER)], TALLER, ia=True)
        fuera = [l.strip() for l in out.splitlines() if re.fullmatch(r'[\w.-]+/\S+', l.strip()) and not l.startswith('lmstudio/')]
    return casa, fuera


def ia(args):
    os.makedirs(TALLER, mode=0o700, exist_ok=True)
    if args and args[0] in ('casa', 'fuera'):
        aj = ajustes(); de_casa = aj['modelo'].startswith('lmstudio/')
        guardar(donde=args[0], modelo=aj['modelo'] if de_casa == (args[0] == 'casa') else '')
        print(t('donde_' + args[0])); parar(); return
    if args:
        m = args[0]; casa, fuera = ver_ias()
        if m in [x[0] for x in casa]:
            m = 'lmstudio/' + m
        if m.startswith('lmstudio/'):
            c = {x[0]: x for x in casa}.get(m[9:])
            if not c: raise Fallo(t('ia_no', m=m))
            if not c[1]: raise Fallo(t('ia_sin_cargar', m=c[0]))
            guardar(donde=ajustes()['donde'], modelo=m)
            if c[1] < 16000: print(t('ia_contexto', n=c[1]))
            print(t('ia_prex'))
        elif m.split('#')[0] in fuera:
            guardar(modelo=m)
        else:
            raise Fallo(t('ia_no', m=m))
        print(t('ia_elegida', m=m)); parar(); return
    aj = ajustes(); casa, fuera = ver_ias()
    print(t('ia_ahora', m=aj['modelo'] or '-', d=t('d_' + aj['donde'])))
    print(t('ia_casa'))
    for n, ctx, h in casa:
        print(f"  {'*' if 'lmstudio/' + n == aj['modelo'] else ' '} {n}  ({t('cargado', n=ctx) if ctx else t('sin_cargar')}{'' if h else ', ' + t('sin_herramientas')})")
    print(t('ia_fuera') if aj['donde'] == 'fuera' else t('ia_fuera_no'))
    for n in fuera:
        print(f"  {'*' if n == aj['modelo'].split('#')[0] else ' '} {n}")


def entrar(args):
    if not args: raise Fallo(t('entrar_cual'))
    if args[0] == 'claude': args = ['claude-agent', *args[1:]]
    guardar(donde='fuera'); os.makedirs(TALLER, mode=0o700, exist_ok=True)
    print(t('entrar_aviso'))
    with jaula(ajustes(), [('escribir', TALLER, TALLER)], TALLER, vuelta=True) as lanzar:
        if args[0] == 'claude-agent':       # su cuenta la lleva Claude Code; dentro de la jaula tiene la suya, aparte
            if not claude(): raise Fallo(t('falta_claude'))
            if lanzar(['claude', 'auth', 'status'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).wait():
                if lanzar(['claude', 'auth', 'login']).wait(): return 1
        rc = lanzar(['opencode', 'auth', 'login', '--standalone', *args]).wait()
    parar()
    return rc


def terminal(args):
    hay = preparar(); n = args[0] if args else ''
    if n and n not in hay: raise Fallo(t('no_proyecto', n=n, l=', '.join(hay)))
    with jaula(ajustes(), montajes(), os.path.join(TALLER, n) if n else TALLER, vuelta=True) as lanzar:
        signal.signal(signal.SIGINT, signal.SIG_IGN)
        return lanzar(['opencode', '--standalone']).wait()


# ------------------------------------------------------------------------------------ las preguntas de PREX
def preguntar(texto, espera=600):
    """{'ok', 'texto' | 'fallo'}. Solo lee: el código (sin claves) y las consultas al coche. Los registros de PREX, que
    llevan datos del coche y de la casa, solo se enseñan a una IA de casa."""
    aj = ajustes()
    if not aj['modelo']:
        return {'ok': False, 'fallo': 'sin_ia'}
    if aj['donde'] == 'casa' and aj['modelo'][9:] not in [m[0] for m in puente.modelos(url_cerebro() or 'http://127.0.0.1:9', True)]:
        return {'ok': False, 'fallo': 'sin_cargar'}
    # La copia para leer sale de git: lo que no está en git (.env, recuerdos, grabaciones) no está
    d = tempfile.mkdtemp(prefix='forja-leer-')
    try:
        a = subprocess.Popen(['git', '-C', SERVER, 'archive', 'HEAD'], stdout=subprocess.PIPE)
        subprocess.run(['tar', '-x', '-C', d], stdin=a.stdout, check=True); a.stdout.close(); a.wait()
        montar = [('leer', d, '/proyecto/server')]
        logs = os.path.join(os.path.dirname(SERVER), 'logs')
        if aj['donde'] == 'casa' and os.path.isdir(logs):
            montar.append(('leer', logs, '/proyecto/logs'))
        with jaula(aj, montar, '/proyecto/server', coche=True, pregunta=True) as lanzar:
            p = lanzar(['opencode', 'run', '--standalone', '--archived', '--auto', '--format', 'json', '--model', aj['modelo'], texto],
                       stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding='utf-8', errors='replace')
            try:
                out, err = p.communicate(timeout=espera)
            except subprocess.TimeoutExpired:
                p.kill(); p.communicate(); return {'ok': False, 'fallo': 'tiempo'}
        return leer_respuesta(out, err, p.returncode)
    finally:
        shutil.rmtree(d, ignore_errors=True)


def leer_respuesta(out, err='', rc=0):
    """De las líneas JSON de «opencode run»: el texto que la IA dice después de su última herramienta."""
    partes, fallo = [], ''
    for l in out.splitlines():
        try:
            e = json.loads(l)
        except ValueError:
            continue
        if not isinstance(e, dict):
            continue
        tipo = e.get('type'); p = e.get('part') if isinstance(e.get('part'), dict) else {}
        if tipo == 'tool_use':
            partes = []
        elif tipo == 'text' and p.get('text'):
            partes.append(p['text'])
        elif tipo == 'error':
            fallo = json.dumps(e.get('error'), ensure_ascii=False)[:400]
    texto = '\n'.join(partes).strip()
    return {'ok': True, 'texto': texto} if texto and not rc else {'ok': False, 'fallo': 'ia', 'detalle': fallo or err[-400:]}


def main(a):
    acepto = '--acepto-el-riesgo' in a; a = [x for x in a if x != '--acepto-el-riesgo']
    orden, resto = (a[0] if a else 'abrir'), a[1:]
    if orden in ('-h', '--help', 'ayuda'): print(__doc__); return 0
    if orden == 'abrir':
        sys.modules.setdefault('knightos_forja', sys.modules[__name__])
        import portada; return portada.servir('--sin-navegador' not in resto)
    if orden == 'chat': abrir('--sin-navegador' not in resto)
    elif orden == '_servir': return servir()
    elif orden == 'terminal': return terminal(resto)
    elif orden == 'ia': ia(resto)
    elif orden == 'entrar': return entrar(resto)
    elif orden == 'parar': parar(); print(t('parada'))
    elif orden == 'estado': print(t('en_marcha') if en_marcha() else t('parada')); print(t('ia_ahora', m=ajustes()['modelo'] or '-', d=t('d_' + ajustes()['donde'])))
    elif orden == 'actualizar': actualizar()
    elif orden == 'traer':
        for n in resto[:1] or [x for x in presentes() if os.path.exists(os.path.join(TALLER, x, '.git/forja-lista'))]:
            r = traer(n, ' '.join(resto[1:]), acepto)
            print(t('traido', n=n, rama=r[0], repo=r[1]) + '\n' + r[2] if r else t('nada', n=n))
    elif orden in ('poner', 'volver'):
        if not resto: raise Fallo(t('no_proyecto', n='', l=', '.join(presentes())))
        sys.modules.setdefault('knightos_forja', sys.modules[__name__])
        import marcha; print(marcha.poner(resto[0], acepto) if orden == 'poner' else marcha.volver(resto[0]))
    elif orden == 'preguntar':
        r = preguntar(' '.join(resto) or sys.stdin.read()); print(json.dumps(r, ensure_ascii=False)); return 0 if r['ok'] else 1
    else: print(__doc__); return 2
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main(sys.argv[1:]))
    except Fallo as e:
        print(e, file=sys.stderr); sys.exit(1)
    except OSError as e:
        print(f'{type(e).__name__}: {e}', file=sys.stderr); sys.exit(1)
