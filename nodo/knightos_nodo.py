"""Nodo de Knight OS: lo lleva cada equipo de la red.

- Dice qué componentes de Knight OS tiene este equipo, si están activos y si responden.
- Mide los recursos en tiempo real: procesador, tarjeta gráfica, memoria y discos.
- Permite arrancar, parar o reiniciar sus servicios (solo los de la lista, nunca otra cosa).
- Encuentra los demás equipos con Knight OS por Tailscale y sirve el panel de control con todos.

Seguridad: solo atiende a este equipo (127.0.0.1) y a la red de Tailscale (100.64.0.0/10), y siempre con
la clave de casa (~/.config/knightos/clave, la misma en todos los equipos; viene en el kit privado).
Entre equipos la clave no viaja: cada uno demuestra que la tiene firmando un reto de un solo uso (ver «retos»).
Lo que hablan va sin cifrar: fuera de Tailscale, que cifra, solo en una red de casa de confianza.
Solo biblioteca estándar de Python 3. Arranque: servicio de usuario knightos-nodo.

Uso: python3 -I knightos_nodo.py [--puerto 17600] [--abrir]
"""
import hashlib, hmac, io, ipaddress, json, os, re, secrets, shutil, socket, subprocess, sys, threading, time, urllib.error, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

VERSION = '1.0'
PUERTO = 17600
AQUI = os.path.dirname(os.path.abspath(__file__))
HOME = os.path.expanduser('~')
sys.path.insert(0, os.path.join(AQUI, '../lib'))
import textos
from usb import modulos_del_usb
CONF = os.path.join(HOME, '.config/knightos')
SERVER = os.path.join(HOME, 'Documents/KnightOS/prex/server')
UNIDADES = os.path.join(HOME, '.config/systemd/user')
TAILSCALE_RED = ipaddress.ip_network('100.64.0.0/10')

def _conf():
    """~/.config/knightos/nodo.conf (opcional): REDES=192.168.1.0/24 para aceptar también la red de casa;
    PARES=192.168.1.20,192.168.1.30 para equipos sin Tailscale. Por defecto, solo Tailscale."""
    d = {}
    try:
        for l in open(os.path.join(HOME, '.config/knightos/nodo.conf'), encoding='utf-8'):
            if '=' in l and not l.lstrip().startswith('#'):
                k, v = l.split('=', 1); d[k.strip()] = [x.strip() for x in v.split(',') if x.strip()]
    except OSError:
        pass
    return d
CONF_NODO = _conf()
REDES = [TAILSCALE_RED] + [ipaddress.ip_network(r, strict=False) for r in CONF_NODO.get('REDES', [])]
def en_mis_redes(ip):
    ip = ipaddress.ip_address(ip)
    return any(ip in r for r in REDES)
# Servicios que se pueden usar desde otro equipo: componente -> puerto donde escucha en SU equipo (solo 127.0.0.1)
SERVICIOS = {'cerebro': 1234, 'voz': 17495, 'oido': 17494, 'mapas_nombres': 18080, 'mapas_lugares': 18081, 'mapas_rutas': 18082}
# A qué se le pregunta para saber si va (los demás, /health)
SALUD = {'cerebro': '/v1/models', 'mapas_nombres': '/status', 'mapas_lugares': '/api/interpreter?data=%5Bout%3Ajson%5D%3Bout%20count%3B',
         'mapas_rutas': '/nearest/v1/driving/0,0'}
# Enlaces en el equipo que los usa: PREX siempre llama aquí (127.0.0.1) y el nodo lo lleva a donde esté el servicio
ENLACES = {'cerebro': 27234, 'voz': 27495, 'oido': 27494, 'mapas_nombres': 28080, 'mapas_lugares': 28081, 'mapas_rutas': 28082}

# ------------------------------------------------------------------------------------------ utilidades
_RASTRO = {}
def rastro(que, error):
    """Apunta en el registro (journalctl) un fallo de los bucles de fondo: solo cuando cambia, no cada vez."""
    texto = f'{type(error).__name__}: {error}' if error else ''
    if _RASTRO.get(que, '') != texto:
        _RASTRO[que] = texto
        print(f'{que}: {texto or "bien otra vez"}', flush=True)

def cmd(args, t=4):
    try:
        r = subprocess.run(args, capture_output=True, text=True, timeout=t)
        return r.returncode, r.stdout.strip()
    except Exception:
        return -1, ''

def responde(url, t=1.5):
    try:
        with urllib.request.urlopen(url, timeout=t) as r:
            return 200 <= r.status < 400
    except Exception:
        return False

def leer_env(ruta):
    d = {}
    try:
        for l in open(ruta, encoding='utf-8'):
            m = re.match(r'^([A-Z0-9_]+)=(.*)$', l.strip())
            if m:
                d[m.group(1)] = m.group(2).strip().strip('"').strip("'")
    except OSError:
        pass
    return d

def clave_de_casa():
    os.makedirs(CONF, mode=0o700, exist_ok=True)
    ruta = os.path.join(CONF, 'clave')
    if not os.path.exists(ruta):   # primer equipo: se crea; los demás la reciben del kit o del panel
        fd = os.open(ruta, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, 'w') as f:
            f.write(secrets.token_urlsafe(32) + '\n')
    return open(ruta).read().strip()

# ------------------------------------------------------------------------------------------ recursos
class Recursos:
    """Muestras cada segundo en segundo plano, para que el panel no espere."""
    def __init__(self):
        self.cpu, self.nucleos, self.gpu, self._prev = 0.0, [], None, None
        threading.Thread(target=self._bucle, daemon=True).start()

    @staticmethod
    def _stat():
        filas = {}
        for l in open('/proc/stat'):
            if l.startswith('cpu'):
                p = l.split(); v = list(map(int, p[1:9]))
                filas[p[0]] = (v[3] + v[4], sum(v))   # (ocioso, total)
        return filas

    def _bucle(self):
        while True:
            try:
                s = self._stat()
                if self._prev:
                    def uso(k):
                        di, dt = s[k][0] - self._prev[k][0], s[k][1] - self._prev[k][1]
                        return round(100 * (1 - di / dt), 1) if dt > 0 else 0.0
                    self.cpu = uso('cpu')
                    self.nucleos = [uso(k) for k in s if k != 'cpu']
                self._prev = s
                rc, out = cmd(['nvidia-smi', '--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu',
                               '--format=csv,noheader,nounits'], 3)
                if rc == 0 and out:
                    n, u, mu, mt, te = [x.strip() for x in out.splitlines()[0].split(',')]
                    self.gpu = {'nombre': n, 'uso': float(u), 'mem_usada': int(mu) * 1048576, 'mem_total': int(mt) * 1048576,
                                'temperatura': float(te)}
                else:
                    self.gpu = None
                rastro('recursos', None)
            except Exception as e:
                self.gpu = None   # mejor sin dato que con uno viejo que parezca de ahora
                rastro('recursos', e)
            time.sleep(1)

    def ahora(self):
        m = {}
        for l in open('/proc/meminfo'):
            k, v = l.split(':', 1); m[k] = int(v.split()[0]) * 1024
        discos, vistos = [], set()
        for punto in ('/', HOME):
            try:
                st = os.statvfs(punto)
            except OSError:
                continue
            if st.f_fsid in vistos:
                continue
            vistos.add(st.f_fsid)
            total = st.f_blocks * st.f_frsize
            discos.append({'punto': punto if punto == '/' else '~', 'usado': total - st.f_bavail * st.f_frsize, 'total': total})
        temp = None
        for z in sorted(os.listdir('/sys/class/thermal')) if os.path.isdir('/sys/class/thermal') else []:
            try:
                tipo = open(f'/sys/class/thermal/{z}/type').read().strip()
                if tipo in ('x86_pkg_temp', 'k10temp', 'cpu-thermal', 'acpitz'):
                    temp = int(open(f'/sys/class/thermal/{z}/temp').read()) / 1000; break
            except OSError:
                pass
        carga = os.getloadavg()
        return {'cpu': self.cpu, 'nucleos': self.nucleos, 'cpu_temp': temp, 'carga': [round(x, 2) for x in carga],
                'ram_total': m.get('MemTotal', 0), 'ram_usada': m.get('MemTotal', 0) - m.get('MemAvailable', 0),
                'gpu': self.gpu, 'discos': discos, 'encendido': int(float(open('/proc/uptime').read().split()[0]))}

# ------------------------------------------------------------------------------------------ componentes
def unidad(nombre):
    return os.path.exists(os.path.join(UNIDADES, nombre))

def configurada(nombre):
    """Lo opcional (túnel, relé, viajes) deja su servicio copiado pero apagado: hasta que se configura no es un fallo."""
    return unidad(nombre) and (estado_unidad(nombre) == 'active' or cmd(['systemctl', '--user', 'is-enabled', nombre], 3)[1] == 'enabled')

def estado_unidad(nombre):
    rc, out = cmd(['systemctl', '--user', 'is-active', nombre], 3)
    return out or 'desconocido'

MAPAS = os.path.join(HOME, '.local/share/knightos/mapas/mapas.txt')
def fecha_mapas():
    """De cuándo es el mapa: la carpeta de la versión en uso se llama v<segundos>."""
    try:
        return 'mapa del ' + time.strftime('%d/%m/%Y', time.localtime(int(os.readlink(os.path.join(os.path.dirname(MAPAS), 'actual'))[1:]))) 
    except (OSError, ValueError):
        return 'aún no hay mapa: pulsa «Actualizar mapas»'

def componentes():
    env = leer_env(os.path.join(SERVER, '.env'))
    puerto = env.get('PREX_PORT', '8443') or '8443'
    lista = []

    def añadir(id_, nombre, que, unit=None, salud=None, presente=None, acciones=None, aviso=''):
        if presente is None:
            presente = (unit and unidad(unit)) or (salud and responde(salud, 1))
        if not presente:
            return
        activo = estado_unidad(unit) if unit else None
        ok = responde(salud) if salud else (activo == 'active')
        if unit and not acciones:
            # Si responde sin que su servicio esté activo, lo lleva otra cosa (p. ej. PREX): no se ofrece «Arrancar»
            acciones = ['reiniciar', 'parar'] if activo == 'active' else ([] if ok else ['arrancar'])
        lista.append({'id': id_, 'nombre': nombre, 'que': que, 'unidad': unit, 'activo': activo, 'responde': ok,
                      'acciones': acciones or [], 'aviso': aviso})

    añadir('prex', 'KnightCorp Core', 'servidor de PREX: conversación, memoria y Guardián', 'prex.service', f'http://127.0.0.1:{puerto}/health',
           aviso='Reiniciar corta unos 2 minutos el enlace con el coche.')
    lms = os.path.join(HOME, '.lmstudio/bin/lms')
    añadir('cerebro', 'Cerebro', 'LM Studio y modelos', None, 'http://127.0.0.1:1234/v1/models',
           presente=os.path.exists(lms) or os.path.exists('/opt/LM-Studio/lm-studio'),
           acciones=['arrancar'] if os.path.exists(lms) and not responde('http://127.0.0.1:1234/v1/models', 1) else [])
    sin_u = lambda u: not unidad(u)
    añadir('voz', 'Voz clonada', 'KITT, KARR y PREX (VoxCPM2)' + (' · la arranca PREX' if sin_u('prex-voxcpm.service') else ''),
           'prex-voxcpm.service' if unidad('prex-voxcpm.service') else None, 'http://127.0.0.1:17495/health')
    añadir('oido', 'Oído', 'voz a texto (Whisper)' + (' · lo arranca PREX' if sin_u('prex-whisper.service') else ''),
           'prex-whisper.service' if unidad('prex-whisper.service') else None, 'http://127.0.0.1:17494/health')
    actualizando = os.path.isfile(MAPAS) and estado_unidad('knightos-mapas-actualizar.service') in ('active', 'activating')
    mapas = 'bajando y preparando el mapa: de minutos a horas' if actualizando else fecha_mapas()
    for x, que in (('nombres', 'direcciones y sitios por su nombre'), ('lugares', 'cargadores, radares y límites'), ('rutas', 'distancias y tiempos')):
        añadir('mapas_' + x, 'Mapas: ' + x, f'{que} · {mapas}', f'knightos-mapas@{x}.service', f'http://127.0.0.1:{SERVICIOS["mapas_" + x]}{SALUD["mapas_" + x]}',
               presente=os.path.isfile(MAPAS))
        if lista and lista[-1]['id'] == 'mapas_' + x and not actualizando:
            lista[-1]['acciones'].append('actualizar')
    añadir('tunel', 'Túnel público', 'Cloudflare: pantalla del Tesla', 'prex-tunnel.service', presente=configurada('prex-tunnel.service'))
    añadir('rele', 'Pantalla del móvil', 'relé hacia el Tesla', 'castla-relay.service', presente=configurada('castla-relay.service'))
    añadir('viajes', 'Informe de viajes', 'copia del móvil de PrexPilot al conectarlo', 'prexpilot-viaje-auto.service', presente=configurada('prexpilot-viaje-auto.service'))
    añadir('vigilancia', 'Vigilancia de accesos', 'SSH y Tailscale', 'vigilar-accesos.timer')
    rc, out = cmd(['tailscale', 'status', '--json'], 3)
    if rc == 0 and out:
        try:
            ok = json.loads(out).get('BackendState') == 'Running'
        except ValueError:
            ok = False
        lista.append({'id': 'tailscale', 'nombre': 'Tailscale', 'que': 'red entre tus equipos', 'unidad': None,
                      'activo': 'active' if ok else 'inactive', 'responde': ok, 'acciones': [], 'aviso': ''})
    serie = leer_env(os.path.join(HOME, '.config/prex/maquina.env')).get('P30_SERIE') or leer_env(os.path.join(CONF, 'movil.env')).get('P30_SERIE')
    if serie and shutil.which('adb'):
        rc, out = cmd(['adb', '-s', serie, 'get-state'], 3)
        conectado = out == 'device'
        detalle = ''
        if conectado:
            _, b = cmd(['adb', '-s', serie, 'shell', 'dumpsys', 'battery'], 4)
            m = re.search(r'level: (\d+)', b)
            detalle = f'batería {m.group(1)} %' if m else ''
        lista.append({'id': 'p30', 'nombre': 'Móvil de PrexPilot', 'que': detalle or 'PrexPilot por USB', 'unidad': None,
                      'activo': 'active' if conectado else 'inactive', 'responde': conectado, 'acciones': [], 'aviso': ''})
    return lista

def registro(id_, n=80):
    c = next((x for x in componentes() if x['id'] == id_), None)
    if not c or not c.get('unidad'):
        return False, 'este componente no tiene registro propio (lo lleva PREX: mira el de PREX)'
    rc, out = cmd(['journalctl', '--user', '-u', c['unidad'], '-n', str(n), '--no-pager', '-o', 'short-iso'], 8)
    return rc == 0, out[-20000:]

def accion(id_, que):
    """Solo acciones de la lista, sobre los servicios de Knight OS de este equipo."""
    c = next((x for x in componentes() if x['id'] == id_), None)
    if not c or que not in c['acciones']:
        return False, 'acción no permitida'
    if id_ == 'cerebro':
        # knightos-lmstudio lo arranca también sin pantalla (un servidor, o Windows); «lms» solo, no
        propio = os.path.join(HOME, '.local/bin/knightos-lmstudio')
        if not os.access(propio, os.X_OK):
            rc, out = cmd([os.path.join(HOME, '.lmstudio/bin/lms'), 'server', 'start'], 60)
            return rc == 0, out[-200:]
        p = subprocess.Popen([propio], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        try:
            return p.wait(50) == 0, ''
        except subprocess.TimeoutExpired:
            return True, ''      # la primera vez tarda más: sigue solo, y el panel lo pondrá en verde
    if que == 'actualizar':   # los tres mapas van juntos; tarda, así que no se espera
        rc, out = cmd(['systemctl', '--user', 'start', '--no-block', 'knightos-mapas-actualizar.service'], 15)
        return rc == 0, out[-200:]
    verbo = {'arrancar': 'start', 'parar': 'stop', 'reiniciar': 'restart'}[que]
    rc, out = cmd(['systemctl', '--user', verbo, c['unidad']], 60)
    return rc == 0, out[-200:]

# ------------------------------------------------------------------------------------------ este equipo y la red
REC = None

def codigo_movil():
    """Un código de un solo uso para la app del móvil (server/tools/codigo_emparejar.py). Vale 10 minutos."""
    rc, out = cmd([os.path.join(SERVER, '.venv/bin/python'), os.path.join(SERVER, 'tools/codigo_emparejar.py')], 30)
    m = re.search(r': ([A-Z2-9]{5})-?([A-Z2-9]{5})\s*$', out or '')
    return m.group(1) + m.group(2) if rc == 0 and m else ''


def ip_tailscale():
    rc, out = cmd(['tailscale', 'ip', '-4'], 3)
    if rc == 0 and out:
        return out.splitlines()[0]
    _, out = cmd(['hostname', '-I'], 3)   # sin Tailscale: la IP de casa que esté en REDES (nodo.conf)
    for ip in out.split():
        try:
            if en_mis_redes(ip):
                return ip
        except ValueError:
            pass
    return ''

def ip_de_casa():
    """La de la red de casa, para enseñarla al unir equipos sin Tailscale."""
    _, out = cmd(['ip', '-4', '-o', 'addr', 'show', 'scope', 'global'], 3)   # «2: ens3    inet 192.168.1.20/24 brd…»
    ips = [m.group(2) for m in re.finditer(r'^\d+: (\S+)\s+inet ([\d.]+)/', out, re.M)
           if not m.group(1).startswith(('docker', 'br-', 'virbr', 'podman', 'veth'))]
    return ' / '.join(ip for ip in ips if ipaddress.ip_address(ip).is_private)   # si hay varias, se enseñan todas

def sistema():
    try:
        for l in open('/etc/os-release', encoding='utf-8'):
            if l.startswith('PRETTY_NAME='):
                return l.split('=', 1)[1].strip().strip('"')
    except OSError:
        pass
    return 'Linux'

# ------------------------------------------------------------------ módulos (.deb del repositorio de casa)
with open(os.path.join(AQUI, '../conf/modulos.json'), encoding='utf-8') as _f:
    _lista = json.load(_f)['modulos']
MODULOS = {m['paquete']: m['papel'] for m in _lista}     # paquete -> papel de instalar-desde-cero.sh
NOMBRES_MODULOS = {m['paquete']: m['nombre'] for m in _lista}
AYUDANTE = '/usr/lib/knightos/knightos-modulo'
INSTALADOR = '/opt/knightos/instalador/instalar-desde-cero.sh'
TRABAJO = {}            # el módulo que se está añadiendo: {'modulo', 'estado', 'lineas'}
_MOD_CACHE = [0, None]


def modulos():
    if time.time() - _MOD_CACHE[0] > 30 or _MOD_CACHE[1] is None:
        _, out = cmd(['dpkg-query', '-W', '-f', '${Package} ${db:Status-Status}\n'] + list(MODULOS), 5)
        inst = [l.split()[0] for l in out.splitlines() if l.endswith(' installed')]
        trae = modulos_del_usb()
        disp = [m for m in MODULOS if m in trae]
        _MOD_CACHE[:] = [time.time(), {'instalados': inst, 'disponibles': disp,
                                         'nombres': NOMBRES_MODULOS, 'puede': os.path.exists(AYUDANTE)}]
    return dict(_MOD_CACHE[1], trabajo=dict(TRABAJO) if TRABAJO else None)


def añadir_modulo(mod):
    if mod not in MODULOS:
        return False, 'módulo desconocido'
    if TRABAJO.get('estado') == 'instalando':
        return False, f"ya se está añadiendo {TRABAJO['modulo']}"
    TRABAJO.clear(); TRABAJO.update(modulo=mod, estado='instalando', lineas=[])

    def correr(args):
        p = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                             text=True, errors='replace', cwd=HOME)
        for l in p.stdout:
            l = re.sub(r'\x1b\[[0-9;]*m', '', l.rstrip())
            if l:
                TRABAJO['lineas'] = (TRABAJO['lineas'] + [l])[-200:]
        return p.wait()

    def hilo():
        try:
            idioma = 'es'
            try:
                idioma = open(os.path.join(HOME, '.config/prex/idioma')).read().strip() or 'es'
            except OSError:
                pass
            # 1) el paquete (como administrador, solo con el ayudante) 2) prepararlo para este usuario
            rc = correr(['sudo', '-n', AYUDANTE, 'instalar', mod])
            if rc == 0:
                rc = correr(['bash', INSTALADOR, '--idioma', idioma, '--papeles', MODULOS[mod]])
            TRABAJO['estado'] = 'hecho' if rc == 0 else 'error'
        except Exception as e:
            TRABAJO['lineas'] = TRABAJO.get('lineas', []) + [f'error: {e}']
            TRABAJO['estado'] = 'error'
        _MOD_CACHE[0] = 0
    threading.Thread(target=hilo, daemon=True).start()
    return True, ''


def estado_local():
    try:
        idioma = open(os.path.join(HOME, '.config/prex/idioma')).read().strip() or 'es'
    except OSError:
        idioma = 'es'
    _, lg = cmd(['loginctl', 'show-user', os.environ.get('USER', ''), '-p', 'Linger', '--value'], 3)
    return {'nombre': socket.gethostname(), 'ip': ip_tailscale(), 'version': VERSION, 'sistema': sistema(), 'idioma': idioma,
            'sin_sesion': lg.strip() == 'yes', 'modulos': modulos(),
            'componentes': componentes(), 'recursos': REC.ahora(), 'yo': True, 'en_linea': True,
            'enlaces': {k: {'puerto': ENLACES[k], 'donde': (v[2] if v[0] == 'remoto' else 'aquí')} for k, v in dict(RUTAS).items()}}

def pares_tailscale():
    fijos = [{'nombre': ip, 'ip': ip, 'en_linea': True, 'so': ''} for ip in CONF_NODO.get('PARES', [])]
    rc, out = cmd(['tailscale', 'status', '--json'], 3)
    if rc != 0 or not out:
        return fijos
    try:
        d = json.loads(out)
    except ValueError:
        return fijos
    pares = []
    for p in (d.get('Peer') or {}).values():
        ips = [i for i in p.get('TailscaleIPs', []) if '.' in i]
        if ips:
            pares.append({'nombre': p.get('HostName', '?'), 'ip': ips[0], 'en_linea': bool(p.get('Online')), 'so': p.get('OS', '')})
    return fijos + [p for p in pares if p['ip'] not in CONF_NODO.get('PARES', [])]

# Retos: en Tailscale puede haber equipos de otras personas, así que antes de decir nada se comprueba quién contesta.
#   1. GET /api/reto?n=<azar mío>  ->  {reto, prueba}: «prueba» solo la sabe calcular quien tiene la clave de casa.
#   2. la petición, con X-KnightOS-Firma: <reto>.<firma>, que vale para ese reto, esa ruta y ese contenido, una vez.
RETOS, RETOS_LOCK = {}, threading.Lock()
RETO_VALE, RETOS_MAX, CUERPO_MAX = 60, 2000, 64 * 1024 * 1024

def sello(clave, *partes):
    return hmac.new(clave.encode(), '\n'.join(partes).encode(), hashlib.sha256).hexdigest()

def sello_peticion(clave, reto, metodo, ruta, cuerpo):
    return sello(clave, 'pide', reto, metodo, ruta, hashlib.sha256(cuerpo or b'').hexdigest())

def nuevo_reto():
    ahora, reto = time.monotonic(), secrets.token_hex(16)
    with RETOS_LOCK:
        for k in [k for k, v in RETOS.items() if v < ahora]:
            del RETOS[k]
        while len(RETOS) >= RETOS_MAX:
            del RETOS[next(iter(RETOS))]
        RETOS[reto] = ahora + RETO_VALE
    return reto

def gastar_reto(reto):
    with RETOS_LOCK:
        return RETOS.pop(reto, 0) >= time.monotonic()

def firmar(ip, clave, metodo, ruta, cuerpo=None, t=2.5):
    """La cabecera para pedir algo al nodo de «ip». Lanza OSError si quien contesta no es de casa."""
    n = secrets.token_hex(16)
    with urllib.request.urlopen(f'http://{ip}:{PUERTO}/api/reto?n={n}', timeout=t) as r:
        d = json.loads(r.read(4096))
    reto = str(d.get('reto', '')) if isinstance(d, dict) else ''
    if not re.fullmatch(r'[0-9a-f]{32}', reto) or not hmac.compare_digest(str(d.get('prueba', '')).encode(), sello(clave, 'soy', n, reto).encode()):
        raise OSError('ese equipo no tiene la clave de casa')
    return {'X-KnightOS-Firma': f'{reto}.{sello_peticion(clave, reto, metodo, ruta, cuerpo)}'}

def pedir(ip, ruta, clave, datos=None, t=2.5):
    cuerpo = json.dumps(datos).encode() if datos is not None else None
    cab = firmar(ip, clave, 'POST' if cuerpo is not None else 'GET', ruta, cuerpo, t)
    req = urllib.request.Request(f'http://{ip}:{PUERTO}{ruta}', headers={**cab, 'Content-Type': 'application/json'}, data=cuerpo)
    with urllib.request.urlopen(req, timeout=t) as r:
        return json.loads(r.read())

SIN_NODO = {}   # ip -> hora: equipos que no llevan Knight OS; se reintenta cada 30 s, para no esperarlos siempre

def red(clave):
    pares = pares_tailscale()
    def uno(p):
        if not p['en_linea'] or time.time() - SIN_NODO.get(p['ip'], 0) < 30:
            return None
        try:
            e = pedir(p['ip'], '/api/estado', clave, t=1.5)
            e.update(yo=False, en_linea=True, ip=p['ip'])
            SIN_NODO.pop(p['ip'], None)
            return e
        except Exception:
            SIN_NODO[p['ip']] = time.time()
            return None
    with ThreadPoolExecutor(8) as ex:
        res = list(ex.map(uno, pares))
    equipos = [estado_local()] + [r for r in res if r]
    otros = [{'nombre': p['nombre'], 'ip': p['ip'], 'en_linea': p['en_linea'], 'so': p['so']}
             for p, r in zip(pares, res) if not r]
    return {'equipos': equipos, 'otros': otros, 'hora': time.time()}

# ------------------------------------------------------------------------------------------ enlaces entre equipos
import http.client

SALTO = {'connection', 'keep-alive', 'proxy-authenticate', 'proxy-authorization', 'te', 'trailers',
         'transfer-encoding', 'upgrade', 'host', 'content-length', 'x-knightos-clave', 'x-knightos-firma'}
RUTAS = {}            # componente -> ('local', puerto) | ('remoto', ip)
RUTAS_LOCK = threading.Lock()

def reenviar(handler, host, puerto, ruta, clave=None):
    """Pasa la petición tal cual y devuelve la respuesta a trozos (sirve para respuestas en streaming).
    Con «clave», al nodo de otro equipo: firmada."""
    n = int(handler.headers.get('Content-Length', 0) or 0)
    cuerpo = getattr(handler, 'cuerpo', handler.rfile).read(n) if n else None
    cab = {k: v for k, v in handler.headers.items() if k.lower() not in SALTO}
    c = http.client.HTTPConnection(host, puerto, timeout=600)
    try:
        if clave:
            cab.update(firmar(host, clave, handler.command, ruta, cuerpo))
        c.request(handler.command, ruta, body=cuerpo, headers=cab)
        r = c.getresponse()
    except Exception as e:
        c.close()
        b = f'Knight OS: el servicio no responde ({type(e).__name__})'.encode()
        handler.send_response(502); handler.send_header('Content-Type', 'text/plain')
        handler.send_header('Content-Length', str(len(b))); handler.end_headers()      # sin él, quien pide se queda esperando
        handler.wfile.write(b); return
    handler.send_response(r.status)
    for k, v in r.getheaders():
        if k.lower() not in SALTO:
            handler.send_header(k, v)
    handler.send_header('Transfer-Encoding', 'chunked')
    handler.end_headers()
    while True:
        trozo = r.read1(65536) if hasattr(r, 'read1') else r.read(65536)
        if not trozo:
            break
        handler.wfile.write(f'{len(trozo):x}\r\n'.encode() + trozo + b'\r\n'); handler.wfile.flush()
    handler.wfile.write(b'0\r\n\r\n')
    c.close()

def actualizar_rutas(clave):
    """Cada 10 s: cada servicio, aquí si responde aquí; si no, en el primer equipo de la red que lo tenga."""
    while True:
        try:
            nuevas = {}
            for comp, puerto in SERVICIOS.items():
                if comp == 'oido':   # solo el de otro equipo: el de aquí ya lo lleva Core, y creería tener dos
                    continue
                if responde(f'http://127.0.0.1:{puerto}' + SALUD.get(comp, '/health'), 1):
                    nuevas[comp] = ('local', puerto)
            if len(nuevas) < len(SERVICIOS):
                for e in red(clave)['equipos'][1:]:
                    for c in e['componentes']:
                        if c['id'] in SERVICIOS and c['id'] not in nuevas and c['responde']:
                            nuevas[c['id']] = ('remoto', e['ip'], e['nombre'])
            with RUTAS_LOCK:
                RUTAS.clear(); RUTAS.update(nuevas)
            rastro('enlaces', None)
        except Exception as e:
            rastro('enlaces', e)
        time.sleep(10)

def servidor_enlace(comp, puerto_local, clave):
    class Enlace(BaseHTTPRequestHandler):
        protocol_version = 'HTTP/1.1'
        def log_message(self, *a):
            pass
        def _ir(self):
            # Solo programas de este equipo: una web abierta en el navegador manda Origin, o llega con otro nombre en Host
            if self.headers.get('Origin') or self.headers.get('Host', '').rsplit(':', 1)[0] not in ('127.0.0.1', 'localhost'):
                self.close_connection = True
                self.send_response(403); self.send_header('Content-Length', '0'); self.end_headers(); return
            with RUTAS_LOCK:
                r = RUTAS.get(comp)
            if not r:
                self.send_response(503); self.send_header('Content-Length', '0'); self.end_headers(); return
            if r[0] == 'local':
                reenviar(self, '127.0.0.1', r[1], self.path)
            else:
                reenviar(self, r[1], PUERTO, f'/svc/{comp}{self.path}', clave)
        do_GET = do_POST = do_PUT = do_DELETE = do_PATCH = _ir
    srv = ThreadingHTTPServer(('127.0.0.1', puerto_local), Enlace)
    threading.Thread(target=srv.serve_forever, daemon=True).start()

# ------------------------------------------------------------------------------------------ unir equipos
# En el equipo que ya está: «Añadir un equipo» enseña un código de un solo uso, que vale 10 minutos. En el nuevo:
# «Unirse a una casa», con ese código y la dirección. El nuevo recibe la clave de casa y los dos se apuntan.
LETRAS = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'   # sin las que se confunden (0/O, 1/I/L)
EMPAREJAR = {'codigo': '', 'hasta': 0.0, 'intentos': 0}
EMPAREJAR_LOCK = threading.Lock()

def nuevo_codigo():
    with EMPAREJAR_LOCK:
        EMPAREJAR.update(codigo=''.join(secrets.choice(LETRAS) for _ in range(8)), hasta=time.time() + 600, intentos=0)
        return EMPAREJAR['codigo']

def esperando_equipo():
    return bool(EMPAREJAR['codigo']) and time.time() < EMPAREJAR['hasta']

def probar_codigo(dado):
    """Vale una vez. A los 5 fallos se anula: hay que pedir otro."""
    with EMPAREJAR_LOCK:
        if not esperando_equipo():
            return False
        bien = secrets.compare_digest(re.sub(r'[^A-Z0-9]', '', str(dado).upper()).encode(), EMPAREJAR['codigo'].encode())
        EMPAREJAR['intentos'] += 1
        if bien or EMPAREJAR['intentos'] >= 5:
            EMPAREJAR['codigo'] = ''
        return bien

def _quitar(ruta):
    try:
        os.unlink(ruta)
    except OSError:
        pass

def apuntar_equipo(ip):
    """Un equipo sin Tailscale (red de casa) se apunta en nodo.conf; con Tailscale se encuentran solos."""
    dir_ = ipaddress.ip_address(ip)
    if dir_.is_loopback or dir_ in TAILSCALE_RED or dir_.version != 4 or not dir_.is_private:
        return
    conf = _conf()
    conf['PARES'] = sorted(set(conf.get('PARES', [])) | {ip})
    if not any(dir_ in ipaddress.ip_network(r, strict=False) for r in conf.get('REDES', [])):
        conf['REDES'] = conf.get('REDES', []) + [str(ipaddress.ip_network(f'{ip}/24', strict=False))]
    ruta = os.path.join(CONF, 'nodo.conf')
    try:      # entero o nada: nunca a medias
        with open(ruta + '.nuevo', 'w', encoding='utf-8') as f:
            f.write(''.join(f"{k}={','.join(v)}\n" for k, v in conf.items()))
        os.replace(ruta + '.nuevo', ruta)
    except OSError:
        _quitar(ruta + '.nuevo'); raise
    CONF_NODO.clear(); CONF_NODO.update(conf)
    REDES[:] = [TAILSCALE_RED] + [ipaddress.ip_network(r, strict=False) for r in conf.get('REDES', [])]

def unirse(ip, codigo):
    """Este equipo entra en la casa del que está en «ip»: guarda su clave (la anterior, en clave.anterior)."""
    dir_ = ipaddress.ip_address(ip)
    if not (dir_ in TAILSCALE_RED or dir_.is_private) or dir_.is_loopback:
        return False, 'esa dirección no es de tu red'
    req = urllib.request.Request(f'http://{ip}:{PUERTO}/api/unirse', headers={'Content-Type': 'application/json'},
                                 data=json.dumps({'codigo': codigo, 'nombre': socket.gethostname()}).encode())
    try:
        with urllib.request.urlopen(req, timeout=8) as r:
            clave = str(json.loads(r.read(4096)).get('clave') or '')
    except urllib.error.HTTPError as e:
        return False, 'el código no vale o ha caducado' if e.code == 403 else f'el otro equipo responde {e.code}'
    except (OSError, ValueError):
        return False, 'no encuentro Knight OS en esa dirección'
    if not re.fullmatch(r'[\w-]{20,100}', clave):
        return False, 'el otro equipo no ha dado una clave válida'
    ruta = os.path.join(CONF, 'clave')
    # Lo último es cambiar la clave, de una vez: si algo falla antes, este equipo sigue en su casa de siempre
    conf = os.path.join(CONF, 'nodo.conf')
    try:
        with open(conf, 'rb') as f:
            conf_antes = f.read()
    except OSError:
        conf_antes = None
    memoria = dict(CONF_NODO), list(REDES)
    try:
        anterior = clave_de_casa()
        for r, x in ((ruta + '.nueva', clave), (ruta + '.anterior', anterior)):
            _quitar(r)
            with os.fdopen(os.open(r, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'w') as f:
                f.write(x + '\n')
        apuntar_equipo(ip)
        os.replace(ruta + '.nueva', ruta)
    except OSError as e:
        _quitar(ruta + '.nueva')
        try:      # y la red, como estaba
            if conf_antes is None:
                _quitar(conf)
            else:
                with open(conf + '.nuevo', 'wb') as f:
                    f.write(conf_antes)
                os.replace(conf + '.nuevo', conf)
        except OSError:
            _quitar(conf + '.nuevo')
        CONF_NODO.clear(); CONF_NODO.update(memoria[0]); REDES[:] = memoria[1]
        return False, f'no se ha podido guardar en este equipo ({e.strerror}). Arréglalo y pide otro código'
    return True, ''

def reiniciar_nodo():
    """Empieza de nuevo con la clave recién puesta (también los enlaces)."""
    time.sleep(1.0)
    os.execv(sys.executable, [sys.executable, '-I', os.path.abspath(__file__)] + [a for a in sys.argv[1:] if a != '--abrir'])

# ------------------------------------------------------------------------------------------ servidor web
class Nodo(BaseHTTPRequestHandler):
    clave = ''
    protocol_version = 'HTTP/1.1'
    timeout = 60              # quien se conecta y no dice nada no se queda para siempre
    def log_message(self, *a):
        pass

    def _de_mis_redes(self):
        try:
            ip = ipaddress.ip_address(self.client_address[0])
        except ValueError:
            return False
        return ip.is_loopback or en_mis_redes(ip)

    def _firmado(self, firma):
        reto, _, dado = firma.partition('.')
        try:
            n = int(self.headers.get('Content-Length', 0) or 0)
        except ValueError:
            return False
        if not 0 <= n <= CUERPO_MAX or not gastar_reto(reto):
            self.close_connection = True     # queda contenido sin leer
            return False
        cuerpo = self.rfile.read(n) if n else b''
        if not hmac.compare_digest(dado.encode(), sello_peticion(self.clave, reto, self.command, self.path, cuerpo).encode()):
            return False
        self.cuerpo = io.BytesIO(cuerpo)
        return True

    def _permitido(self):
        if not self._de_mis_redes():
            return False
        if self.headers.get('X-KnightOS-Firma'):
            return self._firmado(self.headers['X-KnightOS-Firma'])
        dada = self.headers.get('X-KnightOS-Clave') or parse_qs(urlparse(self.path).query).get('t', [''])[0]
        return secrets.compare_digest(dada.encode(), self.clave.encode())

    def _json(self, obj, code=200):
        b = json.dumps(obj, ensure_ascii=False).encode()
        if code == 403:
            self.close_connection = True         # puede quedar contenido sin leer
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Content-Length', str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def _al_otro(self, ip, ruta, datos, t, campo='detalle'):
        """Lo pedido es para otro equipo: se lo pasa a su nodo, con la misma clave (y solo dentro de mis redes)."""
        try:
            if not en_mis_redes(ip):   # también falla si no es una dirección
                raise ValueError
            self._json(pedir(ip, ruta, self.clave, datos, t))
        except Exception as e:
            self._json({'ok': False, campo: f'el otro equipo no responde ({type(e).__name__})'})

    def _svc(self):
        partes = self.path.split('/', 3)            # ['', 'svc', comp, resto]
        comp = partes[2] if len(partes) > 2 else ''
        if comp not in SERVICIOS:
            return self._json({'error': 'no existe'}, 404)
        reenviar(self, '127.0.0.1', SERVICIOS[comp], '/' + (partes[3] if len(partes) > 3 else ''))

    def do_GET(self):
        self.cuerpo = self.rfile
        if urlparse(self.path).path == '/api/reto' and self._de_mis_redes():
            n, reto = parse_qs(urlparse(self.path).query).get('n', [''])[0], nuevo_reto()
            if not re.fullmatch(r'[0-9a-f]{32}', n):
                return self._json({'error': 'reto'}, 400)
            return self._json({'reto': reto, 'prueba': sello(self.clave, 'soy', n, reto)})
        if not self._permitido():
            return self._json({'error': 'no autorizado'}, 403)
        if self.path.startswith('/svc/'):
            return self._svc()
        u = urlparse(self.path).path
        if u == '/':
            b = textos.pagina(os.path.join(AQUI, 'panel.html'), 'panel')
            self.send_response(200)
            self.send_header('Content-Type', 'text/html; charset=utf-8')
            self.send_header('Content-Security-Policy', "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'")
            self.send_header('Content-Length', str(len(b)))
            self.end_headers()
            self.wfile.write(b)
        elif u == '/api/estado':
            self._json(estado_local())
        elif u == '/api/red':
            self._json(red(self.clave))
        elif u == '/api/registro':
            q = parse_qs(urlparse(self.path).query)
            ip, comp = q.get('ip', [''])[0], q.get('componente', [''])[0]
            if ip and ip != ip_tailscale():
                return self._al_otro(ip, '/api/registro?componente=' + urllib.parse.quote(comp), None, 10, 'texto')
            ok, texto = registro(comp)
            self._json({'ok': ok, 'texto': texto})
        else:
            self._json({'error': 'no existe'}, 404)

    def do_POST(self):
        self.cuerpo = self.rfile
        if urlparse(self.path).path == '/api/unirse':   # la única petición sin clave: la pide quien aún no la tiene
            ip = ipaddress.ip_address(self.client_address[0])
            n = int(self.headers.get('Content-Length', 0) or 0)
            if not esperando_equipo() or not 0 < n <= 512 or not (ip in TAILSCALE_RED or ip.is_private):
                return self._json({'error': 'no autorizado'}, 403)
            try:
                p = json.loads(self.rfile.read(n))
                bien = isinstance(p, dict) and probar_codigo(p.get('codigo', ''))
            except ValueError:
                bien = False
            if not bien:
                return self._json({'error': 'código incorrecto'}, 403)
            print(f"se une a la casa: {str(p.get('nombre', ''))[:40]!r} ({ip})", flush=True)
            apuntar_equipo(str(ip))
            return self._json({'clave': self.clave})
        if not self._permitido():
            return self._json({'error': 'no autorizado'}, 403)
        if self.path.startswith('/svc/'):
            return self._svc()
        n = min(int(self.headers.get('Content-Length', 0) or 0), 4096)
        try:
            p = json.loads(self.cuerpo.read(n) or b'{}')
        except ValueError:
            return self._json({'error': 'json'}, 400)
        ruta = urlparse(self.path).path
        if ruta == '/api/emparejar':
            return self._json({'ok': True, 'codigo': nuevo_codigo(), 'ip': ip_tailscale() or ip_de_casa(), 'minutos': 10})
        if ruta == '/api/movil':
            codigo = codigo_movil()
            return self._json({'ok': bool(codigo), 'codigo': codigo, 'minutos': 10})
        if ruta == '/api/unirme':
            try:
                ok, detalle = unirse(str(p.get('ip', '')).strip(), p.get('codigo', ''))
            except ValueError:
                ok, detalle = False, 'escribe la dirección con números, como sale en el otro equipo'
            self._json({'ok': ok, 'detalle': detalle, 't': clave_de_casa() if ok else ''})
            if ok:
                threading.Thread(target=reiniciar_nodo, daemon=True).start()
            return None
        if ruta not in ('/api/accion', '/api/modulo'):
            return self._json({'error': 'no existe'}, 404)
        ip = p.get('ip', '')
        if ruta == '/api/modulo':
            if ip and ip != ip_tailscale():
                return self._al_otro(ip, '/api/modulo', {'modulo': p.get('modulo')}, 15)
            ok, detalle = añadir_modulo(str(p.get('modulo', '')))
            return self._json({'ok': ok, 'detalle': detalle})
        if ip and ip != ip_tailscale():
            return self._al_otro(ip, '/api/accion', {'componente': p.get('componente'), 'accion': p.get('accion')}, 90)
        ok, detalle = accion(str(p.get('componente', '')), str(p.get('accion', '')))
        self._json({'ok': ok, 'detalle': detalle})

def main():
    global REC, PUERTO
    if '--puerto' in sys.argv:
        PUERTO = int(sys.argv[sys.argv.index('--puerto') + 1])
    Nodo.clave = clave_de_casa()
    REC = Recursos()
    threading.Thread(target=actualizar_rutas, args=(Nodo.clave,), daemon=True).start()
    for comp, p in ENLACES.items():
        try:
            servidor_enlace(comp, p, Nodo.clave)
        except OSError as e:
            print(f'enlace {comp} en {p}: {e}', flush=True)
    srv = ThreadingHTTPServer(('0.0.0.0', PUERTO), Nodo)
    url = f'http://127.0.0.1:{PUERTO}/?t={Nodo.clave}'
    print(f'Nodo de Knight OS en el puerto {PUERTO}', flush=True)
    if '--abrir' in sys.argv:
        from navegador import abrir_navegador; abrir_navegador(url)
    srv.serve_forever()

if __name__ == '__main__':
    main()
