"""Instalador gráfico de Knight OS.

Una página local (solo 127.0.0.1, con una clave aleatoria en la dirección) que hace de asistente:
idioma, qué tiene el equipo, componentes con casillas, kit privado y contraseñas, y la instalación con su
progreso. Por debajo ejecuta instalar-desde-cero.sh, el mismo instalador probado en terminal.
Solo usa la biblioteca estándar de Python 3 (está en cualquier Linux con escritorio y en WSL).

Uso: instalador-grafico.sh [--sin-navegador] [--puerto N]
"""
import glob, json, os, pwd, re, secrets, shutil, signal, subprocess, sys, tempfile, threading, time, urllib.request, webbrowser, zoneinfo
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

AQUI = os.path.dirname(os.path.abspath(__file__))
RAIZ_INST = os.path.dirname(AQUI)
INSTALADOR = os.path.join(RAIZ_INST, 'instalar-desde-cero.sh')
HOME = os.path.expanduser('~')
sys.path.insert(0, os.path.join(RAIZ_INST, 'lib'))
import textos
from usb import modulos_del_usb
from navegador import abrir_navegador
SERVER = os.path.join(HOME, 'Documents/KnightOS/prex/server')
CASA = os.path.join(os.path.dirname(SERVER), 'server-data/casa.json')   # nombres de esta casa (privado)
AYUDANTE = '/usr/lib/knightos/knightos-modulo'
CLAVE = secrets.token_urlsafe(24)
# Componentes del asistente y su módulo .deb: conf/modulos.json (la misma lista que usan el panel y los paquetes)
with open(os.path.join(RAIZ_INST, 'conf/modulos.json'), encoding='utf-8') as _f:
    _cat = json.load(_f)
COMPONENTES, PERFILES = _cat['componentes'], _cat['perfiles']
with open(os.path.join(RAIZ_INST, 'conf/servicios.json'), encoding='utf-8') as _f:
    SERVICIOS = json.load(_f)['servicios']   # claves y direcciones que se pueden rellenar (todas opcionales)
MODULO_DEB = {c['id']: c['paquete'] for c in COMPONENTES if c['paquete']}   # papel -> módulo .deb
with open(os.path.join(RAIZ_INST, 'conf/zonas.json'), encoding='utf-8') as _f:
    PAISES = json.load(_f)['paises']
ANSI = re.compile(r'\x1b\[[0-9;]*[A-Za-z]')

# ------------------------------------------------------------------------------------------ el equipo
def _cmd(args, t=5):
    try:
        return subprocess.run(args, capture_output=True, text=True, timeout=t).stdout.strip()
    except Exception:
        return ''

def disco_libre(marca='/etc/knightos-disco'):
    """Lo que queda de verdad. En Windows, WSL dice que tiene 1 TB: manda el disco de Windows donde está guardado."""
    n = shutil.disk_usage(HOME).free
    try:
        with open(marca, encoding='utf-8') as f:
            d = f.read().strip()
        if os.path.ismount(d):
            n = min(n, shutil.disk_usage(d).free)
    except OSError:
        pass
    return n


def info_equipo():
    distro = 'Linux'
    try:
        for l in open('/etc/os-release', encoding='utf-8'):
            if l.startswith('PRETTY_NAME='):
                distro = l.split('=', 1)[1].strip().strip('"')
    except OSError:
        pass
    ram = 0
    try:
        for l in open('/proc/meminfo'):
            if l.startswith('MemTotal:'):
                ram = round(int(l.split()[1]) / 1048576)
    except OSError:
        pass
    cpu = ''
    try:
        for l in open('/proc/cpuinfo', encoding='utf-8', errors='replace'):
            if l.startswith('model name'):
                cpu = l.split(':', 1)[1].strip(); break
    except OSError:
        pass
    gpu = None
    # Con el controlador roto, nvidia-smi contesta una frase en vez de datos: no es una gráfica. Con varias, la mayor
    for l in _cmd(['nvidia-smi', '--query-gpu=name,memory.total', '--format=csv,noheader,nounits']).splitlines():
        nombre, coma, mem = l.rpartition(',')
        if not coma or not re.fullmatch(r'\s*(\d+(\.\d+)?|\[.*\])\s*', mem):
            continue
        gb = 0 if '[' in mem else round(float(mem) / 1024)
        if gpu is None or gb > gpu['memoria_gb']:
            gpu = {'nombre': nombre.strip(), 'memoria_gb': gb}
    libre = round(disco_libre() / 1e9)
    try:
        wsl = 'microsoft' in open('/proc/version').read().lower()
    except OSError:
        wsl = False
    user = os.environ.get('USER', '')
    patrones = [f'/media/{user}/*/knightos-kit-privado', f'/run/media/{user}/*/knightos-kit-privado',
                '/media/*/knightos-kit-privado', '/mnt/*/knightos-kit-privado', '/mnt/*/*/knightos-kit-privado',
                os.path.join(HOME, 'knightos-kit-privado')]
    kits = sorted({k for p in patrones for k in glob.glob(p) if es_kit(k)})
    paquete = paquete_sin_internet()
    return {
        'distro': distro, 'cpu': cpu, 'nucleos': os.cpu_count() or 0, 'ram_gb': ram, 'gpu': gpu,
        'disco_libre_gb': libre, 'wsl': wsl, 'usuario': user, 'kits': kits, 'paquete': paquete, 'componentes': COMPONENTES, 'perfiles': PERFILES,
        'servicios': SERVICIOS, 'paises': PAISES, 'ya': servicios_puestos(), 'cerebro_claude': cerebro_claude(), 'zona': zona_del_sistema(), 'nombre': nombre_del_sistema(), 'zonas': sorted(zoneinfo.available_timezones()),
        'idioma_sistema': idioma_del_sistema(), 'actualizable': any(os.path.exists(os.path.join(r, '.git')) for r in (SERVER, os.path.join(HOME, 'Documents/KnightOS/prexpilot-build/nap-java'))),
        'sudo_sin_contrasena': subprocess.run(['sudo', '-n', 'true'], capture_output=True).returncode == 0
        if shutil.which('sudo') else False,
        'es_root': os.geteuid() == 0,
    }

def idioma_del_sistema():
    try:      # el que ya se eligió en este equipo (en Windows, al lanzar la instalación)
        cod = open(os.path.join(HOME, '.config/prex/idioma'), encoding='utf-8').read().strip()[:2]
    except OSError:
        cod = os.environ.get('LANG', 'es')[:2].lower()
    return 'es' if cod in ('es', 'ca', 'gl', 'eu') else cod if cod in textos.idiomas('asistente') else 'en'

def nombre_del_sistema():
    """Propuesta para «¿Cómo te llamas?»: el nombre de la cuenta (o el usuario)."""
    u = pwd.getpwuid(os.getuid())
    n = (u.pw_gecos.split(',')[0].split(' ')[0] or u.pw_name).strip()
    return n[:1].upper() + n[1:] if re.fullmatch(r'[^\W\d_]{2,20}', n) else ''

def zona_del_sistema():
    try:
        z = os.path.realpath('/etc/localtime').split('/zoneinfo/')[1]
        return z if z in zoneinfo.available_timezones() else 'Europe/Madrid'
    except IndexError:
        return 'Europe/Madrid'

def moviles():
    """Teléfonos por USB. Quien instala elige uno: nunca se instala en el primero que aparezca."""
    lista = []
    for l in _cmd(['adb', 'devices', '-l'], 15).splitlines()[1:]:
        m = re.match(r'(\S+)\s+device\b(.*)', l)
        if m:
            modelo = re.search(r'model:(\S+)', m[2])
            lista.append({'serie': m[1], 'modelo': modelo[1].replace('_', ' ') if modelo else 'Android'})
    return lista

def paquete_sin_internet():
    """Carpeta «paquete» junto al instalador (USB o disco): código, Release y modelos sin internet."""
    for base in (os.path.join(RAIZ_INST, 'paquete'), os.path.join(os.path.dirname(RAIZ_INST), 'paquete')):
        if os.path.isdir(base):
            d = {k: os.path.join(base, k) for k in ('bundles', 'release', 'modelos') if os.path.isdir(os.path.join(base, k))}
            if d:
                d['ruta'] = base
                return d
    return None

# ------------------------------------------------------------------------------------------ la instalación
class Instalacion:
    def __init__(self):
        self.lineas, self.avisos, self.pasos = [], [], []
        self.estado, self.rc, self.fase, self.total = 'parada', None, '', 1
        self.proc, self.tmp, self.cancelada, self.maximo = None, None, False, 0
        self.lock, self.papeles, self.idioma, self.borradas = threading.Lock(), [], '', 0

    def _linea(self, l):
        l = ANSI.sub('', l.rstrip('\n')).replace('\r', '')
        if not l.strip() or re.match(r'^\s*\d+\s+[\d.]+[kMG]?\s', l):   # barras de progreso de curl
            return
        with self.lock:
            self.lineas.append(l)
            if len(self.lineas) > 4000:
                del self.lineas[:1000]; self.borradas += 1000
            m = re.match(r'^== (.*)', l)
            if m and m.group(1) not in ('Pendiente', 'Pending', 'In sospeso'):
                self.pasos.append(m.group(1))
            m = re.match(r'^\s+! (.*)', l)
            if m and m.group(1) not in self.avisos:
                self.avisos.append(m.group(1))

    def _ejecutar(self, args, env):
        # args[0] es solo una etiqueta (lo que se ve empieza en args[1]); si es «apt», se ejecuta desde args[1]
        self._linea('$ ' + ' '.join(a if ' ' not in a else f'"{a}"' for a in args[1:]))
        if args[0] == 'apt':
            args = args[1:]
        self.proc = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                                     env=env, text=True, errors='replace', start_new_session=True, cwd=HOME)
        for l in self.proc.stdout:
            self._linea(l)
        return self.proc.wait()

    def empezar(self, p):
        if self.estado == 'instalando':
            return False
        self.__init__()
        self.estado = 'instalando'
        threading.Thread(target=self._todo, args=(p,), daemon=True).start()
        return True

    def _todo(self, p):
        self.tmp = tempfile.mkdtemp(prefix='knightos-')
        os.chmod(self.tmp, 0o700)
        env = dict(os.environ)
        try:
            idioma = self.idioma = p.get('idioma', 'es')
            comunes = ['--idioma', idioma]
            if p.get('actualizar'):   # poner al día lo que ya hay: nada que elegir ni que preguntar
                self.papeles, self.total = ['prex'] if os.path.isdir(SERVER) else [], 8
                self.rc = self._ejecutar(['bash', INSTALADOR] + comunes + ['--actualizar'], env)
                self.estado = 'cancelada' if self.cancelada else ('hecha' if self.rc == 0 else 'error')
                return
            if p.get('kit'):
                comunes += ['--privado', p['kit']]
            paq = paquete_sin_internet() if p.get('sin_internet') else None
            if paq:
                if 'bundles' in paq: comunes += ['--repos-desde', paq['bundles']]
                if 'release' in paq: comunes += ['--release', paq['release']]
                if 'modelos' in paq: comunes += ['--modelos-desde', paq['modelos']]
            if p.get('contrasena_sistema'):
                f = os.path.join(self.tmp, 's'); _escribir_secreto(f, p['contrasena_sistema'])
                ask = os.path.join(self.tmp, 'askpass.sh')
                with open(ask, 'w') as a:
                    a.write('#!/bin/sh\ncat "$KNIGHTOS_SUDO_FICHERO"\n')
                os.chmod(ask, 0o700)
                env.update(SUDO_ASKPASS=ask, KNIGHTOS_SUDO_FICHERO=f)
            if p.get('contrasena_admin'):
                f = os.path.join(self.tmp, 'a'); _escribir_secreto(f, p['contrasena_admin'] + '\n')
                env['KNIGHTOS_CONTRASENA_FICHERO'] = f
            papeles = self.papeles = [x for x in p.get('papeles', []) if x in MODULO_DEB]
            valores, ficheros = valores_servicios(p.get('servicios') if 'prex' in papeles else {})
            for ruta, valor in ficheros.items():   # antes de instalar: el paso de servicios mira si están
                _guardar_secreto(ruta, valor)
            if re.fullmatch(r'[\w.:\-]{4,64}', str(p.get('movil') or '')):
                env['KNIGHTOS_MOVIL'] = p['movil']
            if not {'llm', 'noche', 'voz'} & set(papeles):
                env['KNIGHTOS_SIN_GPU'] = '1'
            tandas = []
            # Con el repositorio de Knight OS (USB o disco): primero los módulos .deb elegidos, que traen
            # todo lo que el instalador bajaría de internet (en /opt/knightos/almacen)
            debs = sorted({MODULO_DEB[x] for x in papeles})
            if not (os.path.exists(AYUDANTE) and _hay_repo_knightos()):
                debs = []
            # Entero desde el principio, para que el porcentaje no retroceda
            self.total = len(debs) + (1 if p.get('sistema') else 0) * 2 + max(1, _cuantos_modulos(papeles)) + 1
            if debs:
                for n, deb in enumerate(debs, 1):   # con el ayudante, que solo instala módulos firmados de la lista
                    c = next((c for c in COMPONENTES if c['paquete'] == deb), None)
                    self._linea(f"== {(c['titulo'].get(idioma) or c['titulo']['en']) if c else deb} ({n}/{len(debs)})")
                    self.rc = self._ejecutar(['apt'] + ([] if os.geteuid() == 0 else ['sudo', '-A'] if 'SUDO_ASKPASS' in env else ['sudo', '-n']) + [AYUDANTE, 'instalar', deb], env)
                    if self.rc != 0 or self.cancelada:
                        self.estado = 'cancelada' if self.cancelada else 'error'; return
            if p.get('sistema'):
                tandas.append(comunes + ['--raiz', '--modulos', 'base'])
            if papeles:
                t = comunes + ['--papeles', ','.join(papeles)]
                zona = str((p.get('servicios') or {}).get('zona_casa') or '')
                if 'mapas' in papeles and any(z['id'] == zona and z.get('mapa') for x in PAISES for z in x['zonas']):
                    t += ['--mapas', zona]
                if 'compilar' in papeles and p.get('licencias_android'):
                    t.append('--acepto-licencias-android')
                # --raiz: LM Studio con apt y «linger» (sin él, los servicios y el nodo se paran al cerrar sesión)
                if 'SUDO_ASKPASS' in env or os.geteuid() == 0 or subprocess.run(['sudo', '-n', 'true'], capture_output=True).returncode == 0:
                    t.append('--raiz')
                tandas.append(t)
            for t in tandas:
                if self.cancelada:
                    break
                self.rc = self._ejecutar(['bash', INSTALADOR] + t, env)
                if self.rc != 0:
                    break
            fondo = str((p.get('servicios') or {}).get('fondo') or '')
            if self.rc == 0 and not self.cancelada and 'prex' in papeles and fondo:
                self._linea('  ' + poner_fondo(fondo, idioma))
            if p.get('claude', {}).get('activo') and 'prex' in papeles:
                # Solo con clave de OpenAI, piensa y habla con OpenAI
                if valores.get('ANTHROPIC_API_KEY') or 'claude' in servicios_puestos() or not valores.get('OPENAI_API_KEY'):
                    valores['PREX_LLM_PROVIDER'] = 'claude'
            elif 'claude' in p and 'prex' in papeles and not p.get('kit') and cerebro_claude():
                valores['PREX_LLM_PROVIDER'] = 'lmstudio'      # lo tenía y lo ha desmarcado
            # Aunque algo haya fallado: si PREX ya está, que no haya que volver a escribir las claves
            if valores and os.path.exists(os.path.join(SERVER, '.env')):
                _poner_env(valores)
                self._linea('  ' + ('Servicios guardados: ' if idioma == 'es' else 'Services saved: ') + ', '.join(sorted(valores)))
                subprocess.run(['systemctl', '--user', 'try-restart', 'prex'], capture_output=True)
            self.estado = 'cancelada' if self.cancelada else ('hecha' if self.rc == 0 else 'error')
        except Exception as e:   # que la ventana lo diga, en vez de quedarse colgada
            self._linea(f'  ! error del instalador gráfico: {e}')
            self.estado, self.rc = 'error', -1
        finally:
            shutil.rmtree(self.tmp, ignore_errors=True)

    def cancelar(self):
        self.cancelada = True
        if self.proc and self.proc.poll() is None:
            try:
                os.killpg(self.proc.pid, signal.SIGTERM)
            except (ProcessLookupError, PermissionError):
                pass      # lo que corre como administrador no se puede cortar: acaba ese módulo y no se empieza otro

    def progreso(self, desde):
        with self.lock:
            hechos = len(self.pasos)
            self.maximo = max(self.maximo, min(99, round(100 * max(0, hechos - 1) / max(1, self.total))))
            return {'estado': self.estado, 'rc': self.rc, 'lineas': self.lineas[max(0, desde - self.borradas):], 'n': self.borradas + len(self.lineas), 'idioma': self.idioma,
                    'paso': self.pasos[-1] if self.pasos else '', 'avisos': self.avisos, 'prex': 'prex' in self.papeles,
                    'porcentaje': 100 if self.estado == 'hecha' else self.maximo}

def _cuantos_modulos(papeles):
    if not papeles:
        return 0
    out = _cmd(['bash', INSTALADOR, '--idioma', 'es', '--plan', '--papeles', ','.join(papeles)], 20)
    m = re.search(r'sin tocar nada\): ([^|]*)\|', out)
    return len(m.group(1).split()) if m else 10


def _hay_repo_knightos():
    return MODULO_DEB['prex'] in modulos_del_usb()


def _escribir_secreto(ruta, texto):
    fd = os.open(ruta, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'w') as f:
        f.write(texto)

def _guardar_secreto(ruta, texto):
    os.makedirs(os.path.dirname(ruta), mode=0o700, exist_ok=True)
    fd = os.open(ruta, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    os.fchmod(fd, 0o600)
    with os.fdopen(fd, 'w') as f:
        f.write(texto + '\n')

def valores_servicios(pedidos):
    """Lo escrito en «Servicios» -> (variables de server/.env, ficheros). Lo que no cumple su patrón no se guarda."""
    valores, ficheros, casa = {}, {}, {}
    for s in SERVICIOS:
        v = str((pedidos or {}).get(s['id']) or '').strip()
        if not v or not re.fullmatch(s['patron'], v, 0 if 'casa' in s else re.ASCII):
            continue
        if 'casa' in s:
            casa[s['casa']] = v
        elif 'fichero' in s:
            ficheros[os.path.join(HOME, s['fichero'])] = v
        elif 'accion' in s:
            continue
        elif 'mapas' in s:
            for m in s['mapas']:
                var, puerto = m.split(':')
                valores[var] = f'http://{v}:{puerto}'
        else:
            valores[s['var']] = v
    if casa.get('conductor'):
        otros = [n.strip() for n in casa.get('personas', '').split(',') if n.strip() and n.strip() != casa['conductor']]
        zona = next((z for p in PAISES for z in p['zonas'] if z['id'] == casa.get('zona')), None)
        datos = {'conductor': casa['conductor'], 'personas': [casa['conductor']] + otros}
        if zona:
            datos['zona'] = {'id': zona['id'], 'pais': zona['pais'], 'iso': zona['iso'], 'nombre': zona['nombre']['es'], 'mapa': zona['mapa']}
        if valores.get('TESSIE_API_KEY') and valores.get('VIN'):
            datos['coche'] = coche_de_tessie(valores['TESSIE_API_KEY'], valores['VIN'])
        if casa.get('coche'):
            datos['coche'] = {**datos.get('coche', {}), 'nombre': casa['coche']}
        try:   # lo que ya se afinó en este equipo (cómo se oye y cómo suena el nombre, pronunciaciones…) se queda
            antes = json.load(open(CASA, encoding='utf-8'))
            datos['coche'] = {**antes.get('coche', {}), **datos.get('coche', {})}
            datos = {**{k: antes[k] for k in ('llamar', 'pronunciar', 'textos', 'voz_kitt') if k in antes}, **datos}
        except (OSError, ValueError, AttributeError, TypeError):
            pass
        ficheros[CASA] = json.dumps({k: v for k, v in datos.items() if v}, ensure_ascii=False)
    return valores, ficheros

def poner_fondo(cual, idioma='es'):
    """Uno de los del paquete, negro, o una imagen del usuario (su ruta)."""
    es = idioma == 'es'
    fondos = {k: next((r for r in (f'/usr/share/backgrounds/knightos/knightcorp-{k}.jpg', os.path.join(RAIZ_INST, f'paquetes/fondos/knightcorp-{k}.jpg'))
                       if os.path.isfile(r)), '') for k in ('ciudad', 's-nuevo', 'x', 'cian')}
    origen = fondos.get(cual) or (cual if cual == 'negro' or (cual.startswith('/') and os.path.isfile(cual)) else '')
    if not origen:
        return '! ' + ('fondo: no encuentro esa imagen' if es else 'wallpaper: I cannot find that picture')
    r = subprocess.run([os.path.join(SERVER, '.venv/bin/python'), '-I', os.path.join(RAIZ_INST, 'lib/fondo.py'),
                        os.path.join(HOME, '.local/share/backgrounds/knightos.jpg'), os.path.join(os.path.dirname(SERVER), 'server-data/fondo.webp'), origen],
                       capture_output=True, text=True, timeout=120)
    if r.returncode:
        return '! ' + ('fondo: ' if es else 'wallpaper: ') + (r.stdout.strip() or 'error')
    return ('fondo puesto' if es else 'wallpaper set') + ('' if 'escritorio' in r.stdout else (' (en PREX; el escritorio, a mano)' if es else ' (in PREX; set the desktop by hand)'))

def coche_de_tessie(clave, vin):
    """Nombre, modelo y versión del coche, preguntados a Tessie con la clave recién escrita. Sin red o si falla, {}:
    PREX saca entonces el modelo y el año del bastidor."""
    req = urllib.request.Request(f'https://api.tessie.com/{vin}/state?use_cache=true', headers={'Authorization': f'Bearer {clave}'})
    try:
        with urllib.request.urlopen(req, timeout=12) as r:
            d = json.loads(r.read(2_000_000))
        conf = d.get('vehicle_config') or {}
        modelo = {'models': 'Model S', 'models2': 'Model S', 'modelx': 'Model X', 'model3': 'Model 3', 'modely': 'Model Y',
                  'cybertruck': 'Cybertruck'}.get(str(conf.get('car_type')), '')
        coche = {'nombre': str(d.get('display_name') or (d.get('vehicle_state') or {}).get('vehicle_name') or '')[:40],
                 'modelo': modelo, 'version': str(conf.get('trim_badging') or '').upper()[:20]}
        return {k: v for k, v in coche.items() if v}
    except (OSError, ValueError, AttributeError):
        return {}

def servicios_puestos():
    """Los que ya tienen algo guardado en este equipo (solo cuáles: el valor no sale de aquí)."""
    try:
        env = open(os.path.join(SERVER, '.env'), encoding='utf-8').read()
    except OSError:
        env = ''
    def hay(s):
        if 'casa' in s:
            return s['id'] == 'nombre' and os.path.isfile(CASA)
        if 'fichero' in s:
            return os.path.isfile(os.path.join(HOME, s['fichero']))
        if 'accion' in s:
            return False
        var = s['mapas'][0].split(':')[0] if 'mapas' in s else s['var']
        return s['id'] != 'zona' and re.search(rf'^{var}=[ \t]*[^\s#]', env, re.M) is not None
    return [s['id'] for s in SERVICIOS if hay(s)]

def cerebro_claude():
    """¿PREX ya piensa con Claude en este equipo?"""
    try:
        x = re.findall(r'^PREX_LLM_PROVIDER=[ \t]*([^\s#]*)', open(os.path.join(SERVER, '.env'), encoding='utf-8').read(), re.M)
    except OSError:
        return False
    return bool(x) and x[-1].strip('"\'').lower() == 'claude'

def _poner_env(valores):
    ruta = os.path.join(SERVER, '.env')
    texto = open(ruta, encoding='utf-8').read() if os.path.exists(ruta) else ''
    for k, v in valores.items():
        if re.search(rf'^{k}=.*$', texto, re.M):
            texto = re.sub(rf'^{k}=.*$', lambda _m: f'{k}={v}', texto, flags=re.M)
        else:
            texto += f'\n{k}={v}\n'
    fd = os.open(ruta, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    os.fchmod(fd, 0o600)   # lleva claves: si ya existía, que tampoco lo lean otros usuarios
    with os.fdopen(fd, 'w', encoding='utf-8') as f:
        f.write(texto)

def es_kit(k):
    """Un kit privado de verdad (scripts/hacer-kit-privado.sh): lista de huellas y carpeta home."""
    return bool(k) and os.path.isfile(os.path.join(k, 'SHA256SUMS')) and os.path.isdir(os.path.join(k, 'home'))

def comprobar_sudo(contrasena):
    if not shutil.which('sudo'):
        return False
    subprocess.run(['sudo', '-k'], capture_output=True)
    r = subprocess.run(['sudo', '-S', '-p', '', '-v'], input=contrasena + '\n', capture_output=True, text=True, timeout=30)
    return r.returncode == 0

INST = Instalacion()

# ------------------------------------------------------------------------------------------ la página
class Pagina(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _json(self, obj, code=200):
        b = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Content-Length', str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def _autorizado(self):
        q = parse_qs(urlparse(self.path).query)
        return secrets.compare_digest(q.get('t', [''])[0], CLAVE) and self.headers.get('Host', '').split(':')[0] in ('127.0.0.1', 'localhost')

    def do_GET(self):
        if not self._autorizado():
            return self._json({'error': 'no autorizado'}, 403)
        u = urlparse(self.path)
        if u.path == '/':
            b = textos.pagina(os.path.join(AQUI, 'index.html'), 'asistente')
            self.send_response(200)
            self.send_header('Content-Type', 'text/html; charset=utf-8')
            self.send_header('Content-Security-Policy', "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data:")
            self.send_header('Content-Length', str(len(b)))
            self.end_headers()
            self.wfile.write(b)
        elif u.path == '/api/equipo':
            self._json(info_equipo())
        elif u.path == '/api/moviles':
            self._json({'moviles': moviles()})
        elif u.path == '/api/progreso':
            desde = int(parse_qs(u.query).get('desde', ['0'])[0] or 0)
            self._json(INST.progreso(desde))
        else:
            self._json({'error': 'no existe'}, 404)

    def do_POST(self):
        if not self._autorizado() or self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
            return self._json({'error': 'no autorizado'}, 403)
        n = min(int(self.headers.get('Content-Length', 0) or 0), 65536)
        try:
            p = json.loads(self.rfile.read(n) or b'{}')
        except ValueError:
            return self._json({'error': 'json'}, 400)
        u = urlparse(self.path).path
        if u == '/api/sudo':
            self._json({'ok': comprobar_sudo(p.get('contrasena', ''))})
        elif u == '/api/kit':
            k = p.get('ruta', '')
            self._json({'ok': es_kit(k)})
        elif u == '/api/instalar':
            self._json({'ok': INST.empezar(p)})
        elif u == '/api/cancelar':
            INST.cancelar(); self._json({'ok': True})
        elif u == '/api/salir':
            self._json({'ok': True}); threading.Thread(target=lambda: (time.sleep(0.5), os._exit(0))).start()
        else:
            self._json({'error': 'no existe'}, 404)

def main():
    puerto = 0
    if '--puerto' in sys.argv:
        puerto = int(sys.argv[sys.argv.index('--puerto') + 1])
    srv = ThreadingHTTPServer(('127.0.0.1', puerto), Pagina)
    url = f'http://127.0.0.1:{srv.server_address[1]}/?t={CLAVE}'
    print(f'Instalador de Knight OS: {url}\n(Si no se abre solo, copia esa dirección en el navegador. Ctrl+C para salir.)', flush=True)
    if '--sin-navegador' not in sys.argv:
        abrir_navegador(url)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        INST.cancelar()

if __name__ == '__main__':
    main()
