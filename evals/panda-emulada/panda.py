"""La Red Panda emulada (h7.c) con sus binarios de verdad. Dos usos:
  panda.py linea …    órdenes por la entrada estándar, para PandaRealTest.java
  panda.py usbip …    un servidor USB/IP: un Android (o un Linux) emulado la ve enchufada de verdad
Binarios: el arranque que se le diga y android/res/raw/panda_{nap,comma}.bin."""
import ctypes, os, random, socket, struct, subprocess, sys, tempfile, threading, time
AQUI = os.path.dirname(os.path.abspath(__file__)); RAW = os.path.join(AQUI, '../../android/res/raw')


def biblioteca():
    so = os.path.join(tempfile.gettempdir() if not os.environ.get('PANDA_SO') else '', os.environ.get('PANDA_SO') or f'panda-h7-{os.getuid()}.so'); c = os.path.join(AQUI, 'h7.c')
    if not os.path.exists(so) or os.path.getmtime(so) < os.path.getmtime(c):
        t = f'{so}.{os.getpid()}'; subprocess.run(['gcc', '-O2', '-w', '-shared', '-fPIC', '-o', t, c, '-lm'], check=True); os.replace(t, so)
    L = ctypes.CDLL(so); L.pv_error.restype = ctypes.c_char_p; L.pv_flash.restype = ctypes.POINTER(ctypes.c_uint8); return L


class Parada(Exception): pass


class Panda:
    def __init__(s, arranque, programa, uid=bytes(range(0x10, 0x1c))):
        s.L = biblioteca(); s.o = (ctypes.c_uint8 * 256)(); b = open(arranque, 'rb').read()
        x = open(os.path.join(RAW, f'panda_{programa}.bin'), 'rb').read() if programa in ('nap', 'comma') else bytes.fromhex(programa) if programa else b''
        s.L.pv_nueva(b, len(b), x, len(x), uid); s.arr = b; s.serie = uid.hex(); s.enchufa()

    def mira(s, r):
        e = s.L.pv_error().decode()
        if e: raise Parada(e)
        return r

    def n(s, x, i=None): return ctypes.c_int.in_dll(s.L, x).value if i is None else (ctypes.c_int * 8).in_dll(s.L, x)[i]
    def pon(s, x, v): ctypes.c_int.in_dll(s.L, x).value = v
    def enchufa(s): s.L.pv_enchufa(); return s.presenta()

    def presenta(s):
        """Espera a que se presente al USB y hace lo que haría el sistema: configurarla."""
        s.L.pv_can_saca.restype = ctypes.c_int; s.viva = s.mira(s.L.pv_espera(20000)) == 1
        if s.viva: d = s.control(0x80, 6, 0x100, 0, 18); s.vid, s.pid = struct.unpack_from('<HH', d, 8); s.modelo = d[13]; s.control(0, 9, 1, 0, 0)
        return s.viva

    def control(s, t, p, v, i, n):
        """bytes, o None si se ha reiniciado sin contestar."""
        r = s.mira(s.L.pv_control(t, p, v, i, n, s.o))
        if r == -2: raise Parada(f'no contesta a {p:#x}')
        if r == -1: s.viva = False; return None
        return bytes(s.o[:r])

    def sale(s, ep, d):
        for i in range(0, len(d), 64):
            if s.mira(s.L.pv_sale(ep, bytes(d[i:i + 64]), len(d[i:i + 64]))): raise Parada('paquete no aceptado')

    def entra(s): r = s.mira(s.L.pv_entra(s.o)); return bytes(s.o[:max(r, 0)])

    def sacan(s):
        r = ['=']; b = (ctypes.c_uint8 * 8)(); s.mira(s.L.pv_corre(100))
        while (x := s.L.pv_can_saca(b)) >= 0: r.append(f'{x & 255}{x >> 8:03x}{bytes(b).hex()}')
        return ' '.join(r)

    def programa(s):
        f = bytes(s.L.pv_flash()[0x20000:0x40000])
        assert bytes(s.L.pv_flash()[0:len(s.arr)]) == s.arr, 'EL ARRANQUE HA CAMBIADO'
        for x in ('nap', 'comma'):
            b = open(os.path.join(RAW, f'panda_{x}.bin'), 'rb').read()
            if f[:len(b)] == b and set(f[len(b):]) <= {255}: return x
        return 'roto'

    def corta(s, borrando, azar):
        """Sin corriente de golpe. A medio borrar, el sector queda con cualquier cosa."""
        s.L.pv_corta(); s.viva = False
        if borrando:
            f = s.L.pv_flash()
            for i in range(0x20000, 0x40000, 7): f[i] = azar.randrange(256)


def linea(a):
    """abre|cierra|enchufa|estado|programa|mv N|ign N|corte N modo|lee P V L|orden P V|bulto HEX. Contesta una línea."""
    p = Panda(a[0], a[1]); azar = random.Random(7); q = {'n': 0, 'en': -1, 'modo': ''}
    def cuenta(borra, hace, medio=None):
        q['n'] += 1; c = q['n'] == q['en']
        if c and q['modo'] == 'antes': p.corta(False, azar); return 'io'
        if c and q['modo'] == 'medio': (medio or hace)(); p.corta(borra, azar); return 'io'
        r = hace()
        if c: p.corta(False, azar); return 'io'
        return r
    for l in sys.stdin:
        o, *x = l.split()
        try:
            if o == 'enchufa': r = str(p.enchufa())
            elif o == 'nueva': p = Panda(a[0], x[0]); q.update(n=0, en=-1); r = 'ok'
            elif o == 'estado': r = f'{int(p.viva)} {p.serie} {p.vid:04x} {p.pid:04x} {p.modelo}'
            elif o == 'programa': r = f"{p.programa()} {p.n('pv_borrados', 0)} {p.n('pv_borrados', 1)} {sum(p.n('pv_borrados', i) for i in range(2, 8))} {p.n('pv_mal_escrito')}"
            elif o in ('mv', 'ign'): p.pon('pv_' + o, int(x[0])); r = 'ok'
            elif o == 'corte': q.update(n=0, en=int(x[0]), modo=x[1]); r = 'ok'
            elif o == 'cuantas': r = str(q['n'])
            elif not p.viva: r = 'io'
            elif o == 'lee': d = cuenta(False, lambda: p.control(0xC0, int(x[0]), int(x[1]), 0, int(x[2]))); r = d if isinstance(d, str) else 'io' if d is None else '=' + d.hex()
            elif o == 'orden':
                d = cuenta(x[0] == '178', lambda: p.control(0xC0, int(x[0]), int(x[1]), 0, 0)); r = d if isinstance(d, str) else 'io' if d is None else '='
                if d is None: p.presenta()
            elif o == 'cw': d = p.control(0x40, int(x[0]), int(x[1]), int(x[2]), 0); r = 'io' if d is None else '='
            elif o == 'cr': d = p.control(0xC0, int(x[0]), int(x[1]), int(x[2]), int(x[3])); r = 'io' if d is None else '=' + d.hex()
            elif o == 'can': p.sale(3, bytes.fromhex(x[0])); r = p.sacan()
            elif o == 'mete':
                for t in x: p.L.pv_can_mete(int(t[0]), int(t[1:4], 16), bytes.fromhex(t[4:])); p.L.pv_corre(60)
                r = p.sacan()
            elif o == 'leecan':
                d = b''
                while True:
                    t = p.entra() or b''; d += t
                    if len(t) < 64: break
                r = '=' + d.hex()
            elif o == 'cuentas': r = ' '.join(str(p.n('pv_can_' + k)) for k in ('mudo', 'velocidad', 'perdidos'))
            elif o == 'bulto': b = bytes.fromhex(x[0]); d = cuenta(False, lambda: p.sale(2, b), lambda: p.sale(2, b[:len(b) // 128 * 64])); r = d or '='
            else: r = 'no entiendo'
        except Parada as e: r = 'PARADA ' + str(e)
        print(r, flush=True)


class Coche:
    """Un coche inventado: su bastidor en 0x718, tráfico, y una dirección que contesta en 0x730/0x738 como la de EpasEnsayo."""
    BASTIDOR = '5YJSA1CN?DFP99999'; INI = 0x7000; SEMILLA = bytes.fromhex('3a7c91e2')

    def __init__(s, fw):
        s.original = open(fw, 'rb').read(); s.mem = bytearray(s.original); s.azar = random.Random(5); s.corta = -1; s.bloques = 0; s.escritos = 0; s.mandan = {}; s.t = 0; s.k = 0; s.abre()
        val = {**{str(i): i for i in range(10)}, **dict(zip('ABCDEFGHJKLMNPRSTUVWXYZ', map(int, '12345678123457923456789')))}
        x = sum(val.get(c, 0) * w for c, w in zip(s.BASTIDOR, (8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2))) % 11; v = (s.BASTIDOR.replace('?', 'X' if x == 10 else str(x)) + '\0' * 4).encode()
        s.trozos = [bytes([i]) + v[7 * i:7 * i + 7] for i in range(3)]

    def abre(s): s.rx = b''; s.rl = 0; s.tx = b''; s.abierta = False; s.pend = True; s.dest = s.hecho = 0
    def trafico(s):
        s.k += 1; r = [(s.azar.randrange(3), 0x100 + s.azar.randrange(0x500), s.azar.randbytes(8)) for _ in range(4)]
        if s.k % 100 == 0: r.append((0, 0x718, s.trozos[s.k // 100 % 3]))
        return r

    def trama(s, bus, dir_, d):
        """Contesta tramas 0x738, o None si aquí toca cortar el cable."""
        s.mandan[f'{bus}{dir_:03x}'] = s.mandan.get(f'{bus}{dir_:03x}', 0) + 1
        if bus or dir_ != 0x730: return []
        t = d[0] >> 4
        if t == 0: return s.responde(s.pide(d[1:1 + (d[0] & 15)]))
        if t == 1: s.rl = (d[0] & 15) << 8 | d[1]; s.rx = d[2:]; return [b'\x30' + bytes(7)]
        if t == 2 and s.rl:
            s.rx += d[1:]
            if len(s.rx) >= s.rl: x = s.rx[:s.rl]; s.rl = 0; return s.responde(s.pide(x))
        if t == 3: r = [(bytes([0x20 | (i + 1) & 15]) + s.tx[7 * i:7 * i + 7]).ljust(8, b'\0') for i in range((len(s.tx) + 6) // 7)]; s.tx = b''; return r
        return []

    def responde(s, l):
        if l is None: return None
        o = []
        for r in l:
            if len(r) <= 7: o.append((bytes([len(r)]) + r).ljust(8, b'\0'))
            else: o.append(bytes([0x10 | len(r) >> 8, len(r) & 255]) + r[:6]); s.tx = r[6:]
        return o

    @staticmethod
    def clave(b): return bytes.fromhex(os.environ['EPAS_CLAVE'])       # la respuesta a SEMILLA, calculada aparte

    def pide(s, r):
        k = r[0]; be = lambda i, n: int.from_bytes(r[i:i + n], 'big')
        if k in (0x23, 0x34) and not s.abierta: return [bytes([0x7F, k, 0x33])]
        if k == 0x3E: return [b'\x7e\0']
        if k == 0x10: s.abierta = False; return [bytes([0x50, r[1], 0, 0x32, 1, 0xF4])]
        if k == 0x27:
            if r[1] & 1: return [bytes([0x67, r[1]]) + s.SEMILLA]
            s.abierta = s.clave(s.SEMILLA) == r[2:]; return [bytes([0x67, r[1]]) if s.abierta else b'\x7f\x27\x35']
        if k == 0x23: a = be(2, 4) - s.INI; return [b'\x63' + bytes(s.mem[a:a + r[6]])]
        if k == 0x31:
            o = [b'\x7f\x31\x78'] if s.pend else []; s.pend = False
            if r[2:4] == b'\xff\0':
                if not s.abierta: return [b'\x7f\x31\x33']
                a, n = be(4, 4) - s.INI, be(8, 4); s.mem[a:a + n] = b'\xff' * n
            return o + [bytes([0x71]) + r[1:4]]
        if k == 0x34: s.dest = be(3, 4); s.hecho = 0; return [b'\x74\x20\x01\x02']
        if k == 0x36:
            n = len(r) - 2
            if s.INI <= s.dest < s.INI + len(s.mem):
                s.bloques += 1
                if s.bloques == s.corta: return None
                a = s.dest - s.INI + s.hecho; s.mem[a:a + n] = r[2:]; s.escritos += n
            s.hecho += n; return [bytes([0x76, r[1]])]
        if k == 0x37: return [b'\x77']
        if k == 0x11: s.abierta = False; return [] if r[1] & 0x80 else [bytes([0x51, r[1]])]
        return [bytes([0x7F, k, 0x11])]

    def lleva(s):
        if s.mem == s.original: return 'original'
        c = [(i, s.mem[i]) for i in range(len(s.mem)) if s.mem[i] != s.original[i]]; return f'{len(c)} bytes distintos, sha {__import__("hashlib").sha256(s.mem).hexdigest()[:16]}'


# ------------------------------------------------------------------------------------------- USB/IP
def usbip(a):
    """panda.py usbip puerto arranque programa [control]: el puerto de control acepta las órdenes corte/estado/programa/enchufa…"""
    p = Panda(a[1], a[2]); coche = Coche(os.environ['COCHE']) if os.environ.get('COCHE') else None; cerrojo = threading.RLock(); reg = open(os.environ.get('PANDA_REG', os.devnull), 'w'); azar = random.Random(3)
    e = {'con': None, 'n': 0, 'en': -1, 'modo': '', 'enchufada': True, 'coche': False}
    def di(*x): print(f'{time.time():.3f}', *x, file=reg, flush=True)
    def cable():
        """Lo que hay entre la panda y el coche. False si la dirección simulada pide cortar aquí."""
        if not (coche and e['coche']): p.sacan(); return True
        for _ in range(400):
            l = p.sacan().split()[1:]
            if not l: return True
            for t in l:
                r = coche.trama(int(t[0]), int(t[1:4], 16), bytes.fromhex(t[4:]))
                if r is None: return False
                for x in r: p.L.pv_can_mete(0, 0x738, x); p.L.pv_corre(230)
        return True
    def fuera(c):
        try: c.shutdown(socket.SHUT_RDWR)
        except OSError: pass
    def aparato():
        d = p.control(0x80, 6, 0x100, 0, 18); bcd, = struct.unpack_from('<H', d, 12)
        return b'/panda'.ljust(256, b'\0') + b'1-1'.ljust(32, b'\0') + struct.pack('>IIIHHHBBBBBB', 1, 2, 2, p.vid, p.pid, bcd, 255, 255, 255, 1, 1, 1)
    def recibe(c, n):
        b = b''
        while len(b) < n:
            x = c.recv(n - len(b))
            if not x: raise ConnectionError
            b += x
        return b
    def atiende(c):
        c.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1); v, cod, _ = struct.unpack('>HHI', recibe(c, 8))
        if cod == 0x8005:
            with cerrojo: c.sendall(struct.pack('>HHII', 0x111, 5, 0, 1) + aparato() + b'\xff\xff\xff\0'); return
        recibe(c, 32)
        with cerrojo:
            if not e['enchufada'] or not p.viva: c.sendall(struct.pack('>HHI', 0x111, 3, 1)); return
            c.sendall(struct.pack('>HHI', 0x111, 3, 0) + aparato()); e['con'] = c; di('ENCHUFADA', f'{p.vid:04x}:{p.pid:04x}')
        esperan = {}; vivo = [True]; manda = threading.Lock()
        def resp(seq, st, datos=b'', n=None):
            with manda: c.sendall(struct.pack('>IIIIIiiiii8x', 3, seq, 0, 0, 0, st, len(datos) if n is None else n, 0, 0, 0) + datos)
        def entradas():      # las lecturas del extremo 1 esperan a que haya algo, como en un cable de verdad
            while vivo[0]:
                time.sleep(.0005 if esperan else .004)
                with cerrojo:
                    if not vivo[0] or not p.viva: return
                    try:
                        p.L.pv_corre(500 if esperan else 4000)
                        if coche and e['coche'] and time.time() - coche.t > .01:
                            coche.t = time.time()
                            for b, i, d in coche.trafico(): p.L.pv_can_mete(b, i, d)
                            p.L.pv_corre(100)
                        cable()
                        if esperan:
                            s = next(iter(esperan)); d = p.entra(); todo = d or b''
                            while d and len(d) == 64 and len(todo) + 64 <= esperan[s]: d = p.entra(); todo += d or b''
                            if d is not None or todo: esperan.pop(s); resp(s, 0, todo)
                    except Parada as x: di('PARADA', x); return
                    except OSError: return
        threading.Thread(target=entradas, daemon=True).start()
        try:
            while True:
                h = recibe(c, 48); cmd, seq, dev, dir_, ep, fl, n, sf, np, iv = struct.unpack('>IIIIIIiiii', h[:40]); s = h[40:]
                if cmd == 2:
                    q = dev and struct.unpack('>I', h[20:24])[0]
                    with cerrojo: hay = esperan.pop(q, None)
                    with manda: c.sendall(struct.pack('>IIIIIi24x', 4, seq, 0, 0, 0, -104 if hay else 0))
                    continue
                d = recibe(c, n) if dir_ == 0 and n else b''
                with cerrojo:
                    if not p.viva or not e['enchufada']: return
                    if ep == 0:
                        t, r, val, idx, lar = struct.unpack('<BBHHH', s)
                        if t & 0x60: di('control', f'{t:02x} {r:02x} {val} {idx} {lar}')
                        cuenta = t == 0xC0 and r in (0xD1, 0xB0, 0xB1, 0xB2, 0xD8)
                    else: cuenta = ep == 2
                    if cuenta: e['n'] += 1
                    corte = cuenta and e['n'] == e['en']
                    if corte and e['modo'] == 'antes': p.corta(False, azar); e['enchufada'] = False; di('CORTE'); return
                    if ep == 0:
                        o = p.control(t, r, val, idx, lar)
                        if o is None:
                            di('SE REINICIA'); e['con'] = None; vivo[0] = False; fuera(c); time.sleep(.3); p.presenta(); return
                        if corte: p.corta(e['modo'] == 'medio' and r == 0xB2, azar); e['enchufada'] = False; di('CORTE'); return
                        resp(seq, 0, o if t & 0x80 else b'')
                    elif dir_ == 0:
                        if ep == 2: di('bulto', len(d))
                        p.sale(ep, d[:len(d) // 128 * 64] if corte and e['modo'] == 'medio' else d)
                        if ep == 3 and not cable(): corte = True
                        if corte: p.corta(False, azar); e['enchufada'] = False; di('CORTE'); return
                        resp(seq, 0, n=len(d))
                    else: esperan[seq] = n
        except (ConnectionError, OSError): pass
        except Parada as x: di('PARADA', x)
        finally: vivo[0] = False; e['con'] = None; di('DESENCHUFADA'); fuera(c); c.close()
    def ordenes(c):
        for l in c.makefile():
            o, *x = l.split() or ['']
            with cerrojo:
                if o == 'corte': e.update(n=0, en=int(x[0]), modo=x[1]); r = 'ok'
                elif o == 'enchufa': e['enchufada'] = True; r = str(p.enchufa())
                elif o == 'desenchufa': e['enchufada'] = False; p.corta(False, azar); e['con'] and fuera(e['con']); r = 'ok'
                elif o in ('mv', 'ign'): p.pon('pv_' + o, int(x[0])); r = 'ok'
                elif o == 'alcoche': e['coche'] = x[0] == '1'; p.pon('pv_mv', 13200 if e['coche'] else 5236); coche.corta = int(x[1]) if len(x) > 1 else -1; coche.bloques = 0; coche.abre(); r = 'ok'
                elif o == 'coche': r = f'lleva {coche.lleva()}; escritos {coche.escritos}; la panda ha mandado {coche.mandan}'
                elif o == 'estado': r = f"viva={int(p.viva)} enchufada={int(e['enchufada'])} {p.vid:04x}:{p.pid:04x} conectada={int(bool(e['con']))} ordenes={e['n']} programa={p.programa()} borrados={[p.n('pv_borrados', i) for i in range(8)]} mal={p.n('pv_mal_escrito')} error={p.L.pv_error().decode()}"
                else: r = '?'
            c.sendall((r + '\n').encode())
    def escucha(puerto, f):
        s = socket.create_server(('127.0.0.1', puerto))
        while True: c, _ = s.accept(); threading.Thread(target=f, args=(c,), daemon=True).start()
    threading.Thread(target=escucha, args=(int(a[0]) + 1, ordenes), daemon=True).start(); print('lista', p.serie, flush=True); escucha(int(a[0]), atiende)


if __name__ == '__main__': {'linea': linea, 'usbip': usbip}[sys.argv[1]](sys.argv[2:])
