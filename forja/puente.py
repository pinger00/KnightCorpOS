"""Los puentes de la jaula de la Forja: lo único que entra y sale de ella. Solo biblioteca estándar.

Dentro de la jaula no hay red. Cada puente es un socket de fichero, y al otro lado (fuera) hay un programa que decide:
  modelo.sock   el cerebro de casa (LM Studio): solo modelos ya cargados, para no quitarle la gráfica a PREX
  salida.sock   internet, solo hacia los servicios de IA de la lista (salida.conf), y solo si se ha elegido una IA de fuera
  coche.sock    las consultas de solo lectura de PREX (tools/leer_coche.py), sin que la jaula vea sus claves
"""
import fnmatch, http.client, ipaddress, json, os, re, select, socket, socketserver, stat, subprocess, threading, time, urllib.parse, urllib.request
from http.server import BaseHTTPRequestHandler

MAX_PETICION = 64 * 1024 * 1024


def pegar(a, b):
    """Pasa bytes en los dos sentidos hasta que ambos lados terminan."""
    abiertos = {a: b, b: a}
    try:
        while abiertos:
            for s in select.select(list(abiertos), [], [], 900)[0] or [None]:
                if s is None:
                    return
                otro = abiertos.get(s)
                if otro is None:
                    continue
                datos = s.recv(65536)
                if datos:
                    otro.sendall(datos)
                else:
                    del abiertos[s]
                    try:
                        otro.shutdown(socket.SHUT_WR)
                    except OSError:
                        pass
    except OSError:
        pass
    finally:
        for s in (a, b):
            s.close()


def _escuchar(oyente, conectar):
    while True:
        try:
            c, _ = oyente.accept()
        except OSError:
            return
        def atender(c=c):
            try:
                d = conectar()
            except OSError:
                c.close(); return
            pegar(c, d)
        threading.Thread(target=atender, daemon=True).start()


def por_fichero(ruta):
    def conectar():
        s = socket.socket(socket.AF_UNIX); s.connect(ruta); return s
    return conectar


def por_puerto(puerto):
    return lambda: socket.create_connection(('127.0.0.1', puerto), 10)


def abrir_puerto(puerto, conectar):
    """127.0.0.1:puerto -> conectar(). Lanza OSError si el puerto está ocupado."""
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind(('127.0.0.1', puerto)); s.listen(64)
    threading.Thread(target=_escuchar, args=(s, conectar), daemon=True).start()
    return s


def _libre(ruta):
    """Quita el enchufe que dejó el programa anterior de la misma jaula."""
    try:
        if stat.S_ISSOCK(os.lstat(ruta).st_mode):
            os.unlink(ruta)
    except FileNotFoundError:
        pass


def abrir_fichero(ruta, conectar):
    _libre(ruta)
    s = socket.socket(socket.AF_UNIX); s.bind(ruta); os.chmod(ruta, 0o600); s.listen(64)
    threading.Thread(target=_escuchar, args=(s, conectar), daemon=True).start()
    return s


class _Servidor(socketserver.ThreadingMixIn, socketserver.UnixStreamServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        pass                      # un cliente que cuelga no es un error que contar


def _servir(ruta, manejador, **datos):
    _libre(ruta)
    s = _Servidor(ruta, manejador); os.chmod(ruta, 0o600)
    for k, v in datos.items():
        setattr(s, k, v)
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return s


# --------------------------------------------------------------------- la vuelta de «entrar con mi cuenta»
# Al entrar con una cuenta (ChatGPT…), el navegador vuelve a una dirección de este equipo, a un puerto que el programa
# elige cada vez. Dentro se vigila qué puertos abre; fuera se abre el mismo, y solo pasa esa vuelta (GET …/callback).
def puertos_abiertos():
    """Los puertos TCP que escuchan en 127.0.0.1 (o en ::1 y todas las direcciones) dentro de la jaula."""
    p = set()
    for f in ('/proc/net/tcp', '/proc/net/tcp6'):
        try:
            for l in open(f).readlines()[1:]:
                c = l.split()
                if c[3] == '0A':
                    p.add(int(c[1].rsplit(':', 1)[1], 16))
        except OSError:
            pass
    return p


def apuntar_puertos(ruta, menos):
    """Dentro: deja en un fichero los puertos abiertos, menos los propios de la jaula."""
    def bucle():
        antes = None
        while True:
            ahora = sorted(puertos_abiertos() - set(menos))
            if ahora != antes:
                with open(ruta + '.n', 'w') as f:
                    json.dump(ahora, f)
                os.replace(ruta + '.n', ruta); antes = ahora
            time.sleep(0.25)
    threading.Thread(target=bucle, daemon=True).start()


def pasar_vuelta(ruta):
    """Dentro: la primera línea dice el puerto; lo demás se pasa tal cual."""
    class H(socketserver.StreamRequestHandler):
        rbufsize = 0
        def handle(self):
            try:
                d = socket.create_connection(('127.0.0.1', int(self.rfile.readline(16))), 5)
            except (OSError, ValueError):
                return
            pegar(self.connection, d)
    return _servir(ruta, H)


class Vueltas:
    """Fuera: abre los puertos que apunta la jaula mientras existan (8 como mucho, ninguno de sistema)."""
    LINEA = re.compile(rb'GET /[\w/-]{0,60}callback(\?[!-~]{0,8000})? HTTP/1\.[01]\r?\n')

    def __init__(self, enchufes):
        self.e, self.abiertos, self.fin = enchufes, {}, threading.Event()
        threading.Thread(target=self._bucle, daemon=True).start()

    def _bucle(self):
        while not self.fin.wait(0.25):
            try:
                with open(os.path.join(self.e, 'puertos')) as f:
                    quiere = {p for p in json.load(f)[:50] if type(p) is int and (p == 1455 or 20000 <= p < 65536)}
            except (OSError, ValueError, TypeError):
                quiere = set()
            for p in set(self.abiertos) - quiere:
                cerrar(self.abiertos.pop(p))
            for p in sorted(quiere - set(self.abiertos))[:max(0, 8 - len(self.abiertos))]:
                try:
                    self.abiertos[p] = self._abrir(p)
                except OSError:
                    pass                      # ocupado en este equipo: se reintenta mientras la jaula lo siga pidiendo

    def _abrir(self, puerto):
        enchufe, linea = os.path.join(self.e, 'vuelta.sock'), self.LINEA
        class H(socketserver.StreamRequestHandler):
            rbufsize, timeout = 0, 20
            def handle(self):
                try:
                    primera = self.rfile.readline(9000)
                    if not linea.fullmatch(primera):
                        return
                    d = por_fichero(enchufe)(); d.sendall(b'%d\n' % puerto + primera)
                except OSError:
                    return
                self.connection.settimeout(None); pegar(self.connection, d)
        class S(socketserver.ThreadingMixIn, socketserver.TCPServer):
            daemon_threads = allow_reuse_address = True
            def handle_error(self, *a): pass
        s = S(('127.0.0.1', puerto), H); threading.Thread(target=s.serve_forever, daemon=True).start()
        return s

    def close(self):
        self.fin.set()
        for s in list(self.abiertos.values()):
            cerrar(s)


def cerrar(s):
    if hasattr(s, 'serve_forever'):
        s.shutdown(); s.server_close()
    else:
        s.close()


# ---------------------------------------------------------------------------------- el cerebro de casa
def modelos(url, solo_cargados=False, espera=5):
    """[(nombre, contexto cargado o 0, sabe usar herramientas)] de LM Studio; lanza OSError si no contesta."""
    try:
        with urllib.request.urlopen(url.rstrip('/') + '/api/v1/models', timeout=espera) as r:
            lista = json.load(r).get('models', [])
    except (ValueError, http.client.HTTPException) as e:
        raise OSError(str(e))
    fuera = []
    for m in lista:
        if m.get('type') != 'llm':
            continue
        cargados = m.get('loaded_instances') or []
        herramientas = bool((m.get('capabilities') or {}).get('trained_for_tool_use'))
        for i in cargados:
            fuera.append((i.get('id') or m['key'], int((i.get('config') or {}).get('context_length') or 0), herramientas))
        if not cargados and not solo_cargados:
            fuera.append((m['key'], 0, herramientas))
    return fuera


class _Modelo(BaseHTTPRequestHandler):
    """Pasa a LM Studio las conversaciones con un modelo ya cargado. Nada de cargar, descargar ni bajar modelos."""
    protocol_version = 'HTTP/1.1'
    RUTAS = {'/v1/chat/completions', '/v1/responses', '/v1/completions'}

    def log_message(self, *a):
        pass

    def address_string(self):
        return 'forja'

    def _error(self, codigo, texto):
        b = json.dumps({'error': {'message': texto, 'type': 'forja'}}, ensure_ascii=False).encode()
        self.send_response(codigo); self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path.split('?')[0] not in ('/v1/models', '/api/v1/models'):
            return self._error(404, 'no disponible en la Forja')
        if self.path.startswith('/v1/'):
            return self._pasar(None)
        # A la Forja solo se le enseñan los modelos cargados: son los únicos que puede usar
        try:
            with urllib.request.urlopen(self.server.url.rstrip('/') + '/api/v1/models', timeout=10) as r:
                d = json.load(r)
            d['models'] = [m for m in d.get('models', []) if m.get('loaded_instances')]
        except (OSError, ValueError, http.client.HTTPException):
            return self._error(502, 'LM Studio no contesta')
        b = json.dumps(d).encode()
        self.send_response(200); self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_POST(self):
        try:
            n = int(self.headers.get('Content-Length') or -1)
        except ValueError:
            n = -1
        if not 0 <= n <= MAX_PETICION:
            self.close_connection = True
            return self._error(411, 'petición sin tamaño o demasiado grande')
        cuerpo = self.rfile.read(n)
        if self.path.split('?')[0] not in self.RUTAS:
            return self._error(404, 'no disponible en la Forja')
        try:
            pedido = str(json.loads(cuerpo).get('model') or '')
        except (ValueError, AttributeError):
            return self._error(400, 'petición mal formada')
        try:
            cargados = [m[0] for m in modelos(self.server.url, solo_cargados=True)]
        except OSError:
            return self._error(502, 'LM Studio no contesta: ¿está abierto?')
        if pedido not in cargados:
            return self._error(409, f'El modelo «{pedido}» no está cargado en LM Studio. La Forja no carga modelos por su '
                                    f'cuenta para no dejar a PREX sin gráfica. Cargados: {", ".join(cargados) or "ninguno"}.')
        self._pasar(cuerpo)

    def _pasar(self, cuerpo):
        u = urllib.parse.urlsplit(self.server.url)
        c = (http.client.HTTPSConnection if u.scheme == 'https' else http.client.HTTPConnection)(u.hostname, u.port, timeout=1800)
        try:
            c.request(self.command, u.path.rstrip('/') + self.path, cuerpo,
                      {'Content-Type': 'application/json', 'Accept': self.headers.get('Accept', '*/*')})
            r = c.getresponse()
            self.send_response(r.status); self.send_header('Content-Type', r.getheader('Content-Type', 'application/json'))
            self.send_header('Connection', 'close'); self.end_headers(); self.close_connection = True
            while trozo := r.read1(65536):
                self.wfile.write(trozo); self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            self.close_connection = True   # han cancelado: al cerrar, LM Studio deja de generar
        except OSError:
            self.close_connection = True
            try:
                self._error(502, 'LM Studio no contesta')
            except OSError:
                pass
        finally:
            c.close()


def servir_modelo(ruta, url):
    return _servir(ruta, _Modelo, url=url)


# --------------------------------------------------------------------------------------- internet, con lista
def permitido(destino, lista):
    destino = destino.lower().rstrip('.')
    return any(fnmatch.fnmatchcase(destino, p) for p in lista)


def _ip_publica(destino, puerto):
    """La dirección a la que conectar; nunca una de casa, aunque el nombre apunte a ella."""
    for f, t, p, _, d in socket.getaddrinfo(destino, puerto, type=socket.SOCK_STREAM):
        if ipaddress.ip_address(d[0].split('%')[0]).is_global:
            return f, d
    raise OSError('sin dirección pública')


class _Salida(socketserver.StreamRequestHandler):
    """Proxy CONNECT: solo https (443) y solo a los nombres de la lista. No ve el contenido, que va cifrado."""
    timeout = 60

    def handle(self):
        partes = self.rfile.readline(8192).decode('latin-1').split()
        while self.rfile.readline(8192) not in (b'\r\n', b'\n', b''):
            pass
        destino, _, puerto = (partes[1] if len(partes) > 1 else '').rpartition(':')
        if len(partes) < 2 or partes[0] != 'CONNECT' or puerto != '443' or not permitido(destino, self.server.lista):
            self.server.negado(destino or (partes[1] if len(partes) > 1 else '?'))
            self.wfile.write(b'HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n'); return
        try:
            familia, donde = _ip_publica(destino, 443)
            s = socket.socket(familia, socket.SOCK_STREAM); s.settimeout(20); s.connect(donde); s.settimeout(None)
        except OSError:
            self.wfile.write(b'HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n'); return
        self.wfile.write(b'HTTP/1.1 200 OK\r\n\r\n'); self.connection.settimeout(None)
        pegar(self.connection, s)


def servir_salida(ruta, lista, negado=lambda destino: None):
    return _servir(ruta, _Salida, lista=[x.lower() for x in lista], negado=negado)


# ------------------------------------------------------------------------------------- los datos del coche
class _Coche(socketserver.StreamRequestHandler):
    def handle(self):
        try:
            args = json.loads(self.rfile.readline(65536))
            assert isinstance(args, list) and all(isinstance(a, str) for a in args) and len(args) < 40
        except (ValueError, AssertionError):
            return
        try:
            r = subprocess.run([*self.server.orden, *args], cwd=self.server.carpeta, stdin=subprocess.DEVNULL,
                               capture_output=True, text=True, timeout=120)
            res = {'rc': r.returncode, 'out': r.stdout, 'err': r.stderr[-1500:]}
        except (OSError, subprocess.TimeoutExpired) as e:
            res = {'rc': 1, 'out': '', 'err': type(e).__name__}
        self.wfile.write(json.dumps(res).encode() + b'\n')


def servir_coche(ruta, orden, carpeta):
    return _servir(ruta, _Coche, orden=orden, carpeta=carpeta)
