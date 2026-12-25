"""La portada de la Forja: una página local con botones para lo que antes pedía la terminal.

Elegir la IA y conectar cuentas, escoger qué se quiere cambiar, abrir el chat, revisar lo hecho (traerlo o descartarlo) y
poner las copias al día. Solo escucha en 127.0.0.1 y con una clave aleatoria en la dirección. Las claves de los servicios
pasan de la página a OpenCode, dentro de la jaula, y aquí no se guardan ni se escriben en ningún registro."""
import contextlib, importlib.util, json, os, re, secrets, subprocess, sys, threading, time, urllib.error, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import knightos_forja as k
import marcha
import textos

AQUI = os.path.dirname(os.path.realpath(__file__))
CLAVE = secrets.token_urlsafe(24)
MAX_DIFF = 400_000
FICHA = os.path.join(k.CONF, 'forja-portada' + ('-prueba' if os.environ.get('KNIGHTOS_FORJA_PRUEBA') else ''))
# Los servicios que se ofrecen con botón, en este orden. Lo demás, en la página de la Forja o con «knightos-forja entrar».
CUENTAS = [('openai', 'ChatGPT', 'chatgpt-browser'), ('claude-agent', 'Claude', ''), ('github-copilot', 'GitHub Copilot', 'device')]
CLAVES = [('anthropic', 'Anthropic'), ('openai', 'OpenAI'), ('google', 'Google Gemini'), ('openrouter', 'OpenRouter'), ('mistral', 'Mistral')]


def fondo():
    """La imagen propia, si alguien ha puesto la suya en ~/.config/knightos/forja-portada.jpg."""
    r = os.path.join(k.CONF, 'forja-portada.jpg')
    return r if os.path.isfile(r) else os.path.join(AQUI, 'portada.jpg')


def coche():
    """«Model S 85 · 2013»: el coche de esta casa (casa.json o el número de bastidor), si se sabe."""
    try:
        d = json.load(open(os.path.join(os.path.dirname(k.SERVER), 'server-data/casa.json'), encoding='utf-8')).get('coche') or {}
    except (OSError, ValueError, AttributeError):
        d = {}
    if not (isinstance(d, dict) and d.get('modelo')):
        try:
            vin = next(l.split('=', 1)[1].strip().strip('"\'') for l in open(os.path.join(k.SERVER, '.env'), encoding='utf-8') if l.startswith('VIN='))
            e = importlib.util.spec_from_file_location('casa', os.path.join(k.SERVER, 'app/prex_casa.py'))
            m = importlib.util.module_from_spec(e); e.loader.exec_module(m); d = m.coche_de_vin(vin) or {}
        except Exception:       # sin bastidor o sin PREX en este equipo: la portada va igual
            d = {}
    n = ' '.join(str(d.get(x)) for x in ('marca', 'modelo', 'version') if d.get(x))
    if n.startswith('Model '):
        n = 'Tesla ' + n
    return (n + (f" · {d['ano']}" if n and d.get('ano') else ''))[:60]


# ----------------------------------------------------------------------------------- lo que ha hecho la IA
_CONTAR = ('set -e; b=refs/forja/base; git rev-parse -q --verify refs/forja/traido >/dev/null && b=refs/forja/traido; '
           't=$(mktemp -d); cp .git/index "$t/i"; export GIT_INDEX_FILE="$t/i"; git add -A; a=$(git write-tree); '
           'git diff --no-ext-diff --no-textconv --no-renames --numstat -z "$b" "$a"')
_VER = _CONTAR.replace('--numstat -z', '--stat --patch')
_DESCARTAR = ('set -e; git add -A; git diff --cached --quiet || git commit -q -m descartado; '
              'git update-ref "refs/forja/descartado/$1" HEAD; b=refs/forja/base; git rev-parse -q --verify refs/forja/traido >/dev/null && b=refs/forja/traido; '
              'git reset -q --hard "$b"; git clean -qfd')
# Deshacer solo si después no se ha hecho nada nuevo: si no, se lo llevaría por delante
_RECUPERAR = ('set -e; b=refs/forja/base; git rev-parse -q --verify refs/forja/traido >/dev/null && b=refs/forja/traido; git add -A; '
              'git diff --cached --quiet "$b" || { echo hay; exit 0; }; u=$(git for-each-ref --sort=-refname --format="%(refname)" --count=1 refs/forja/descartado); [ -n "$u" ]; git reset -q --hard "$u"; git update-ref -d "$u"')


def _dentro(guion, nombre, *args):
    ws = os.path.join(k.TALLER, nombre)
    if nombre not in k.presentes() or not os.path.exists(os.path.join(ws, '.git/forja-lista')):
        raise k.Fallo(k.t('no_proyecto', n=nombre, l=', '.join(k.presentes())))
    rc, out, err = k.correr(['bash', '-c', guion, '-', *args], [('escribir', ws, ws)], ws)
    if rc:
        raise k.Fallo(err or f'git: {rc}')
    return out


def contar(nombre):
    f = [x.split('\t') for x in _dentro(_CONTAR, nombre).split('\0') if x.count('\t') == 2]
    n = lambda i: sum(int(x[i]) for x in f if x[i].isdigit())
    return {'ficheros': len(f), 'mas': n(0), 'menos': n(1)}


def proyectos():
    out = []
    for n in k.presentes():
        lista = os.path.exists(os.path.join(k.TALLER, n, '.git/forja-lista'))
        try:
            out.append({'id': n, 'listo': lista, **(contar(n) if lista else {'ficheros': 0, 'mas': 0, 'menos': 0})})
        except k.Fallo as e:
            out.append({'id': n, 'listo': lista, 'ficheros': 0, 'mas': 0, 'menos': 0, 'fallo': str(e)[:200]})
    return out


def ver(nombre):
    d = _dentro(_VER, nombre)
    return {'texto': d[:MAX_DIFF], 'cortado': len(d) > MAX_DIFF}


def traer(nombre, acepto=False):
    try:
        r = k.traer(nombre, acepto=acepto)
    except k.Peligro as e:
        return {'peligro': e.ficheros[:40]}
    if not r:
        return {'nada': True}
    _dentro('git update-ref refs/forja/traido HEAD', nombre)   # lo ya traído deja de contar como nuevo
    return {'rama': r[0], 'resumen': r[2][-2000:]}


def poner(nombre, acepto=False):
    malos = [] if acepto else marcha.mirar(nombre)
    return {'peligro': malos[:40]} if malos else marcha.empezar(marcha.poner, nombre, acepto=acepto)


def recuperar(nombre):
    if _dentro(_RECUPERAR, nombre).endswith('hay'):
        raise k.Fallo(k.t('hay_nuevos'))
    return {'ok': True}


# ------------------------------------------------------------------------------------------------- las IA
def _donde():
    return 'location' + urllib.parse.quote('[directory]') + '=' + urllib.parse.quote(k.TALLER)


def _conexiones(cual='openai', metodo='chatgpt-browser', espera=25):
    """Los servicios que conoce OpenCode. Recién arrancado tarda unos segundos en saber cómo se entra en cada uno: hasta que
    aparece el que se busca (o se cumple el plazo), se espera."""
    fin = time.time() + espera
    while True:
        d = {x['id']: x for x in k.api('/api/integration?' + _donde(), espera=30)['data']}
        if any(m.get('id') == metodo or (m.get('type') == 'key' and metodo == 'key') for m in (d.get(cual) or {}).get('methods') or []) or time.time() > fin:
            return d
        time.sleep(0.5)


def ias():
    """Las de casa siempre; las cuentas y modelos de fuera, solo si está permitido salir (y con la Forja en marcha)."""
    aj = k.ajustes(); url = k.url_cerebro()
    out = {'donde': aj['donde'], 'modelo': aj['modelo'], 'cerebro': bool(url), 'claude': bool(k.claude()), 'fuera': [],
           'casa': [{'id': 'lmstudio/' + n, 'nombre': n, 'contexto': c, 'herramientas': h} for n, c, h in (k.puente.modelos(url) if url else [])],
           'cuentas': [{'id': i, 'nombre': n} for i, n, _ in CUENTAS], 'claves': [{'id': i, 'nombre': n} for i, n in CLAVES], 'conectadas': []}
    if aj['donde'] == 'fuera':
        k.arrancar()
        out['conectadas'] = sorted(i for i, x in _conexiones().items() if x.get('connections'))
        out['fuera'] = [{'id': f"{m['providerID']}/{m['id']}", 'nombre': m.get('name') or m['id'], 'de': m['providerID']}
                        for m in k.api('/api/model?' + _donde(), espera=30)['data'] if m['providerID'] != 'lmstudio']
    return out


class Entrada:
    """Una cuenta que se está conectando. Solo una a la vez."""
    def __init__(self):
        self.d = {'estado': 'nada'}; self.p = None; self.cerrojo = threading.Lock()

    def parar(self):
        if self.p and self.p.poll() is None:
            self.p.terminate()
        self.p = None
        if self.d.get('intento') and self.d['estado'] == 'esperando':      # si no, el puerto de vuelta sigue cogido y el siguiente intento falla
            with contextlib.suppress(OSError, ValueError):
                k.api(f"/api/integration/{self.d['cual']}/connect/oauth/{self.d['intento']}?" + _donde(), metodo='DELETE')
            self.d['estado'] = 'nada'

    def empezar(self, cual):
        metodo = {i: m for i, _, m in CUENTAS}.get(cual)
        if metodo is None:
            raise k.Fallo('?')
        with self.cerrojo:
            self.parar()
            if k.ajustes()['donde'] != 'fuera':
                k.guardar(donde='fuera'); k.parar(); time.sleep(1)
            k.arrancar()
            self.d = {'estado': 'esperando', 'cual': cual, 'url': '', 'nota': '', 'pega': False}
            if cual == 'claude-agent':
                if not k.claude():
                    self.d = {'estado': 'nada'}; raise k.Fallo(k.t('falta_claude'))
                threading.Thread(target=self._claude, args=(self.d,), daemon=True).start()
                return self.d
            _conexiones(cual, metodo)
            r = k.api(f'/api/integration/{cual}/connect/oauth?' + _donde(), {'methodID': metodo, **({'answer': {'deploymentType': 'github.com'}} if cual == 'github-copilot' else {})}, espera=60)['data']
            self.d |= {'url': r['url'], 'nota': r.get('instructions') or '', 'pega': r.get('mode') == 'code', 'intento': r['attemptID']}
            return self.d

    def _claude(self, d):
        """Claude Code lleva su propia entrada: se abre dentro de la jaula y solo se saca de ahí la dirección."""
        try:
            with k.jaula(k.ajustes(), [('escribir', k.TALLER, k.TALLER)], k.TALLER, vuelta=True) as lanzar:
                if lanzar(['claude', 'auth', 'status'], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).wait():
                    self.p = p = lanzar(['claude', 'auth', 'login'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
                    for l in p.stdout:
                        m = re.search(r'https://\S+', l)
                        if m and not d['url']:
                            d.update(url=m[0], pega=True)
                    if p.wait():
                        d['estado'] = 'fallo'; return
            _conexiones('claude-agent', 'claude-login')
            k.api('/api/integration/claude-agent/connect/external?' + _donde(), {'methodID': 'claude-login'}, espera=60)
            d['estado'] = 'hecho'
        except (k.Fallo, OSError, ValueError) as e:
            d.update(estado='fallo', nota=str(e)[:200])

    def codigo(self, texto):
        texto = str(texto).strip()[:4000]
        if self.d.get('cual') == 'claude-agent':
            if self.p and self.p.poll() is None and '\n' not in texto:
                self.p.stdin.write(texto + '\n'); self.p.stdin.flush()
        elif self.d.get('intento'):
            k.api(f"/api/integration/{self.d['cual']}/connect/oauth/{self.d['intento']}/complete?" + _donde(), {'code': texto}, espera=60)
        return self.ver()

    def ver(self):
        d = self.d
        if d.get('intento') and d['estado'] == 'esperando':
            e = k.api(f"/api/integration/{d['cual']}/connect/oauth/{d['intento']}?" + _donde())['data']
            if e['status'] != 'pending':
                d.update(estado='hecho' if e['status'] == 'complete' else 'fallo', nota=str(e.get('message') or '')[:200])
        return {x: v for x, v in d.items() if x != 'intento'}


ENTRADA = Entrada()


def clave(cual, valor):
    if cual not in dict(CLAVES) or not isinstance(valor, str) or not 8 <= len(valor.strip()) <= 400:
        raise k.Fallo(k.t('clave_mal'))
    if k.ajustes()['donde'] != 'fuera':
        k.guardar(donde='fuera'); k.parar(); time.sleep(1)
    k.arrancar(); _conexiones(cual, 'key')
    k.api(f'/api/integration/{cual}/connect/key?' + _donde(), {'key': valor.strip()}, espera=60)
    return {'ok': True}


def elegir(modelo):
    d = ias(); casa = {x['id']: x for x in d['casa']}
    if modelo in casa:
        if not casa[modelo]['contexto']:
            raise k.Fallo(k.t('ia_sin_cargar', m=casa[modelo]['nombre']))
    elif modelo not in [x['id'] for x in d['fuera']]:
        raise k.Fallo(k.t('ia_no', m=modelo))
    k.guardar(modelo=modelo); k.parar()
    return {'ok': True}


def sitio(donde):
    if donde not in ('casa', 'fuera'):
        raise k.Fallo('?')
    aj = k.ajustes(); de_casa = aj['modelo'].startswith('lmstudio/')
    k.guardar(donde=donde, modelo=aj['modelo'] if de_casa or donde == 'fuera' else ''); k.parar()
    return {'ok': True}


def trabajar(nombre):
    """El enlace de un solo uso que abre la sesión del navegador, y la dirección del chat ya en su proyecto."""
    if nombre not in k.presentes():
        raise k.Fallo(k.t('no_proyecto', n=nombre, l=', '.join(k.presentes())))
    if not k.ajustes()['modelo']:
        raise k.Fallo(k.t('elige_ia'))
    k.arrancar()
    base = f'http://127.0.0.1:{k.PUERTO}'
    carpeta = os.path.join(k.TALLER, nombre)
    # Una conversación nueva, o la última que se quedó sin estrenar: que cada toque no deje otra vacía
    vacia = [x['id'] for x in k.api('/api/session?limit=30')['data'] if not x.get('title') and not (x.get('tokens') or {}).get('input') and x['location']['directory'] == carpeta]
    s = vacia[0] if vacia else k.api('/api/session', {'location': {'directory': carpeta}})['data']['id']
    return {'entrar': f"{base}/auth/connect/{k.api('/api/pair', {})['code']}", 'chat': f'{base}/?session={s}'}


def al_dia():
    lineas = []
    k.actualizar(lineas.append)
    return {'lineas': lineas}


def estado():
    aj = k.ajustes()
    return {'modelo': aj['modelo'], 'donde': aj['donde'], 'en_marcha': k.en_marcha(), 'coche': coche(), 'idioma': k._idioma(), 'proyectos': proyectos()}


GET = {'/api/estado': lambda q: estado(), '/api/ias': lambda q: ias(), '/api/ver': lambda q: ver(q.get('p', '')), '/api/entrada': lambda q: ENTRADA.ver(), '/api/marcha': lambda q: marcha.ver()}
POST = {'/api/preparar': lambda p: {'proyectos': list(k.preparar())}, '/api/trabajar': lambda p: trabajar(p.get('p', '')), '/api/traer': lambda p: traer(p.get('p', ''), p.get('acepto') is True),
        '/api/descartar': lambda p: {'ok': _dentro(_DESCARTAR, p.get('p', ''), time.strftime('%Y%m%d-%H%M%S')) is not None},
        '/api/recuperar': lambda p: recuperar(p.get('p', '')), '/api/aldia': lambda p: al_dia(),
        '/api/sitio': lambda p: sitio(p.get('donde')), '/api/elegir': lambda p: elegir(p.get('modelo', '')), '/api/entrar': lambda p: ENTRADA.empezar(p.get('cual')),
        '/api/poner': lambda p: poner(p.get('p', ''), p.get('acepto') is True), '/api/volver': lambda p: marcha.empezar(marcha.volver, p.get('p', '')),
        '/api/codigo': lambda p: ENTRADA.codigo(p.get('codigo', '')), '/api/clave': lambda p: clave(p.get('cual'), p.get('clave'))}


class Pagina(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _manda(self, b, tipo, code=200, **mas):
        self.send_response(code)
        for c, v in {'Content-Type': tipo, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', 'Content-Length': str(len(b)), **mas}.items():
            self.send_header(c, v)
        self.end_headers(); self.wfile.write(b)

    def _json(self, o, code=200):
        self._manda(json.dumps(o, ensure_ascii=False).encode(), 'application/json; charset=utf-8', code)

    def _pasa(self):
        q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
        return secrets.compare_digest(q.get('t', [''])[0].encode(), CLAVE.encode()) and self.headers.get('Host', '').split(':')[0] in ('127.0.0.1', 'localhost')

    def _hacer(self, f, datos):
        self.server.visto = time.time()
        try:
            self._json(f(datos))
        except k.Fallo as e:
            self._json({'error': str(e)[:1500]}, 400)
        except Exception as e:
            print(f'portada: {type(e).__name__}', file=sys.stderr, flush=True)      # sin detalles: podrían llevar una clave
            self._json({'error': k.t('no_se_pudo')}, 500)

    def do_GET(self):
        if not self._pasa():
            return self._json({'error': 'no autorizado'}, 403)
        u = urllib.parse.urlparse(self.path)
        if u.path == '/':
            return self._manda(textos.pagina(os.path.join(AQUI, 'portada.html'), 'portada'), 'text/html; charset=utf-8',
                               **{'Content-Security-Policy': "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; frame-ancestors 'none'"})
        if u.path in ('/portada.jpg', '/portada-logo.jpg'):
            with open(fondo() if u.path == '/portada.jpg' else os.path.join(AQUI, 'portada-logo.jpg'), 'rb') as f:
                return self._manda(f.read(), 'image/jpeg')
        if u.path in GET:
            return self._hacer(GET[u.path], {c: v[0] for c, v in urllib.parse.parse_qs(u.query).items()})
        self._json({'error': 'no existe'}, 404)

    def do_POST(self):
        if not self._pasa() or self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
            return self._json({'error': 'no autorizado'}, 403)
        try:
            p = json.loads(self.rfile.read(min(int(self.headers.get('Content-Length') or 0), 65536)) or b'{}')
        except ValueError:
            p = None
        f = POST.get(urllib.parse.urlparse(self.path).path)
        if not isinstance(p, dict) or not f:
            return self._json({'error': 'no existe'}, 404)
        self._hacer(f, p)


def _abierta():
    """La dirección de la portada que ya está abierta, si contesta: abrir la Forja dos veces no deja dos."""
    try:
        url = open(FICHA, encoding='utf-8').read().strip()
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url, timeout=3) as r:
            return url if r.status == 200 else None
    except (OSError, ValueError):
        return None


def servir(ver_navegador=True, abrir=None, horas=12):
    url = _abierta()
    if url:
        print(k.t('portada_abierta', url=url), flush=True)
        if ver_navegador:
            (abrir or k.abrir_navegador)(url)
        return 0
    srv = ThreadingHTTPServer(('127.0.0.1', 0), Pagina); srv.daemon_threads = True; srv.visto = time.time()
    url = f'http://127.0.0.1:{srv.server_address[1]}/?t={CLAVE}'
    os.makedirs(k.CONF, mode=0o700, exist_ok=True)
    with contextlib.suppress(OSError):
        os.unlink(FICHA)
    with os.fdopen(os.open(FICHA, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600), 'w') as f:
        f.write(url)
    print(k.t('portada_abierta', url=url), flush=True)
    if ver_navegador:
        (abrir or k.abrir_navegador)(url)

    def cierra():       # nadie la usa: no se queda abierta para siempre
        while time.time() - srv.visto < horas * 3600:
            time.sleep(60)
        srv.shutdown()
    threading.Thread(target=cierra, daemon=True).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        ENTRADA.parar()
        with contextlib.suppress(OSError):
            if open(FICHA, encoding='utf-8').read() == url:      # no la de otra que se abrió después
                os.unlink(FICHA)
    return 0
