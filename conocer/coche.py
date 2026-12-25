"""¿Entiende PrexPilot este coche? Lo comprueba con una grabación del CAN hecha en silencio (solo escuchar).

No usa ni el descifrador de PREX ni el de PrexPilot: lee cada dato por su cuenta y lo contrasta con otra fuente del propio
coche (velocidad de las ruedas con el GPS, volante con el rumbo del GPS, motor con ruedas). Así, un fallo compartido se ve.
Grabación: el CSV de PrexPilot o de grabar.py, «t_s,bus,id,data», con comentarios que empiezan por #."""
import collections, math, re, statistics

# id: (bytes, veces por segundo) medidos en un Model S 85 de 2013 con el bus de chasis en la panda
ESPERADO = {0x00E: (8, 100), 0x045: (8, 10), 0x108: (8, 100), 0x118: (6, 100), 0x155: (8, 50), 0x201: (5, 10), 0x20A: (8, 50), 0x2F8: (8, 1),
            0x318: (8, 10), 0x31F: (8, 1), 0x348: (8, 10), 0x368: (8, 10), 0x370: (8, 25), 0x3D8: (8, 1)}
# Los que solo manda un coche que YA tiene Autopilot (PrexPilot nunca los envía; 0x488, 0x2B9 y 0x214 sí, por eso no cuentan)
AUTOPILOT = {0x399: 'DAS_status', 0x389: 'DAS_status2', 0x239: 'DAS_lanes', 0x309: 'DAS_object', 0x3A9: 'DAS_telemetry'}
MARCHAS = {1: 'P', 2: 'R', 3: 'N', 4: 'D'}
ENCENDIDO = (0x118, 0x155, 0x20A, 0x368, 0x370)      # callan con el coche apagado
TRACCION = (0x102, 0x106, 0x116)                      # el otro bus del conector (pines 6 y 14)
BATALLA_M = 2.96          # Model S
RELACION = (10.5, 17.0)   # grados de volante por grado de rueda; el Model S sin Autopilot ronda 13–15


def le(d, ini, n, signo=False):
    v = (int.from_bytes(d, 'little') >> ini) & ((1 << n) - 1)
    return v - (1 << n) if signo and v >> (n - 1) else v


def be(d, ini, n):
    """Motorola: «ini» es el bit más alto (byte = ini//8, bit = ini%8), como en las DBC."""
    total = len(d) * 8
    return (int.from_bytes(d, 'big') >> (total - ((ini // 8) * 8 + 7 - ini % 8) - n)) & ((1 << n) - 1)


class Lector:
    """Pasa una vez por la grabación y se queda solo con resúmenes: un viaje entero cabe de sobra en memoria."""
    def __init__(self):
        self.n = collections.Counter(); self.largo = collections.defaultdict(collections.Counter); self.buses = collections.Counter()
        self.ids_otros = collections.defaultdict(set); self.v = {}; self.vistos = collections.defaultdict(collections.Counter)
        self.minmax = {}; self.serie = []; self.t0 = self.t1 = None; self.panda = ''; self.firmware = ''; self.voltios = []; self.cortes = 0
        self.malas = 0; self.fecha = ''; self.activo = collections.Counter(); self._seg = {}

    def _pon(self, k, x):
        self.v[k] = x
        if isinstance(x, float):
            a, b = self.minmax.get(k, (x, x)); self.minmax[k] = (min(a, x), max(b, x))
        else:
            self.vistos[k][x] += 1

    def comentario(self, l):
        m = re.match(r'# panda: (\w+)', l)
        if m: self.panda = m[1]
        m = re.match(r'# firmware: (\S+)', l)
        if m: self.firmware = m[1]
        m = re.search(r'inicio (\d{4}-\d\d-\d\d[ _]\d\d[:-]\d\d)', l)
        if m: self.fecha = m[1].replace('_', ' ')
        m = re.match(r'# tension(?: inicial mV: |,[\d.]+,)(\d+)', l)
        if m: self.voltios.append(int(m[1]) / 1000)
        if l.startswith('# aviso,') and 'sin tramas' in l: self.cortes += 1

    def trama(self, t, bus, i, d):
        self.t0 = t if self.t0 is None else self.t0; self.t1 = max(self.t1 or t, t); self.buses[bus] += 1
        if bus != 0:
            if bus < 128: self.ids_otros[bus].add(i)
            return
        self.n[i] += 1
        if i in ESPERADO:
            if self._seg.get(i) != int(t): self._seg[i] = int(t); self.activo[i] += 1      # con el coche dormido no se cuenta el rato callado
            self.largo[i][len(d)] += 1
            if len(d) != ESPERADO[i][0]: return
        p = self._pon
        if i == 0x00E:
            x = be(d, 5, 14)
            if x < 16383: p('volante', x * 0.1 - 819.2)
        elif i == 0x045:
            p('palanca_crucero', le(d, 0, 6)); p('largas', le(d, 18, 2)); p('palanca_intermitente', le(d, 16, 2))
        elif i == 0x108: p('rpm', float(le(d, 32, 16, True))); p('par', le(d, 16, 13, True) * 0.25)
        elif i == 0x118: p('marcha', MARCHAS.get(le(d, 12, 3), '-'))
        elif i == 0x155: p('kmh', be(d, 47, 16) * 0.01)
        elif i == 0x201:
            b = (d[0] >> 4) & 3
            if b < 2: p('cinturon', b)
        elif i == 0x20A: p('freno', le(d, 2, 2))
        elif i == 0x2F8:
            p('gps_kmh', le(d, 24, 16) / 256); p('rumbo', le(d, 8, 16) / 128)
            self.serie.append((t, self.v['gps_kmh'], self.v['rumbo'], self.v.get('kmh'), self.v.get('volante'), self.v.get('rpm'), self.v.get('tablero'), self.v.get('marcha')))
        elif i == 0x318:
            p('puerta', le(d, 12, 2)); p('luces', be(d, 55, 2)); p('int_izq', be(d, 59, 2)); p('int_der', be(d, 61, 2))
        elif i == 0x31F: p('ruedas', tuple(1 if 0 < d[x] < 0xFE else 0 for x in (0, 2, 4, 6)))
        elif i == 0x368: p('crucero', le(d, 12, 4)); p('tablero', le(d, 16, 12) * 0.1)
        elif i == 0x370:
            x = be(d, 19, 12)
            if x: p('par_volante', x * 0.01 - 20.5)      # 0 = la dirección aún no lo sabe
            p('eac', be(d, 55, 3)); p('eac_error', be(d, 23, 4))
        elif i == 0x3D8:
            p('posicion', 1 if le(d, 0, 28) or le(d, 28, 29) else 0)

    def leer(self, lineas):
        for l in lineas:
            if l[:1] == '#': self.comentario(l); continue
            q = l.rstrip('\r\n').split(',')
            try:
                t, b, i, d = float(q[0]), int(q[1]), int(q[2], 16), bytes.fromhex(q[3])
            except (ValueError, IndexError):
                self.malas += not l.startswith('t_s'); continue
            if math.isfinite(t) and d: self.trama(t, b, i, d)
        return self


def _dif(a, b): return (a - b + 180) % 360 - 180


def viaje(serie):
    """Contrastes en marcha, un punto por segundo. None en cada uno si no hay viaje suficiente."""
    r = {'rueda_gps': None, 'tablero_rueda': None, 'motor_rueda': None, 'motor_dispersion': None, 'volante_sentido': None, 'relacion': None, 'giros': 0, 'puntos': 0}
    s = [x for x in serie if x[3] is not None]
    # el GPS llega con retraso: solo cuentan los ratos de velocidad pareja
    fijo = [s[k] for k in range(2, len(s) - 2) if s[k][3] > 25 and max(abs(s[k + j][3] - s[k][3]) for j in (-2, -1, 1, 2)) < 2.5 and s[k + 2][0] - s[k - 2][0] < 6]
    r['puntos'] = len(fijo)
    if len(fijo) >= 20:
        r['rueda_gps'] = statistics.median(x[1] / x[3] for x in fijo)
        y = [x[6] / x[3] for x in fijo if x[6]]; r['tablero_rueda'] = statistics.median(y) if y else None
        y = [x[5] / x[3] for x in fijo if x[5] and x[7] == 'D']
        if len(y) >= 20:
            m = statistics.median(y); r['motor_rueda'] = m; r['motor_dispersion'] = statistics.median(abs(z - m) for z in y) / abs(m) if m else None
    # volante contra rumbo del GPS: 5 s de giro, con el volante de en medio (el rumbo del GPS va ~1 s tarde)
    pares = []
    for k in range(4, len(s) - 4):
        a, b = s[k - 2], s[k + 3]; T = b[0] - a[0]
        if not 4 < T < 7 or min(x[3] for x in s[k - 2:k + 4]) < 18 or any(x[4] is None for x in s[k - 3:k + 3]): continue
        gps = math.radians(_dif(b[2], a[2])) / T; vol = statistics.fmean(x[4] for x in s[k - 3:k + 2]); v = statistics.fmean(x[3] for x in s[k - 3:k + 2]) / 3.6
        if abs(vol) > 12 and abs(gps) > 0.03: pares.append((vol, gps, v))
    r['giros'] = len(pares)
    if len(pares) >= 12:
        r['volante_sentido'] = sum(1 for a, b, _ in pares if a * b > 0) / len(pares)
        z = [abs(math.radians(a)) / math.atan(BATALLA_M * abs(b) / v) for a, b, v in pares]; r['relacion'] = statistics.median(z)
    return r


def _base(L, seg, via):
    return {'segundos': round(seg), 'fecha': L.fecha, 'panda': L.panda, 'firmware': L.firmware, 'mensajes': len(L.n), 'buses': sorted(x for x in L.buses if x < 128),
            'desconocidos': sorted(f'{i:03X}' for i in L.n if i not in ESPERADO), 'lineas_malas': L.malas, 'puntos': via['puntos'], 'giros': via['giros']}


def comprobar(L):
    """[{id, grupo, estado, valor, basico}] con estado bien | mal | falta | revisar, y el veredicto."""
    seg = max((L.t1 or 0) - (L.t0 or 0), 0.001); via = viaje(L.serie); out = []

    def pon(que, estado, valor='', basico=False, ids=()):
        for i in ids:                       # sin su mensaje no hay nada que comprobar
            n, hz = ESPERADO[i]
            if not L.n[i]: estado, valor = 'mal', 'no_aparece'
            elif L.largo[i].most_common(1)[0][0] != n: estado, valor = 'mal', 'otro_formato'
            elif L.activo[i] > 20 and L.n[i] / L.activo[i] < 0.6 * hz: estado, valor = ('revisar' if estado == 'bien' else estado), 'llega_poco'
        out.append({'id': que, 'estado': estado, 'valor': valor, 'basico': basico})

    vis = lambda k: set(L.vistos.get(k, ()))
    rango = lambda k: L.minmax.get(k)
    par = lambda k, *q: 'bien' if set(q) <= vis(k) else 'falta'
    lee = sum(L.n.values()) > 1000 and seg > 5
    if lee and not L.n[0x00E] and sum(1 for i in TRACCION if L.n[i]) >= 2: return {**_base(L, seg, via), 'veredicto': 'otro_bus', 'datos': []}
    if lee and not any(L.n[i] for i in ENCENDIDO) and (L.n[0x00E] or L.n[0x318]): return {**_base(L, seg, via), 'veredicto': 'apagado', 'datos': []}
    out.append({'id': 'escucha', 'estado': 'bien' if lee else 'mal', 'valor': f'{len(L.n)}' if lee else 'sin_datos', 'basico': True})
    if L.n:
        ap = sorted({AUTOPILOT[i] for i in AUTOPILOT if L.n[i] / seg > 0.5})
        out.append({'id': 'sin_autopilot', 'estado': 'mal' if ap else 'bien', 'valor': ', '.join(ap), 'basico': True})
    v = rango('volante'); pon('volante', 'bien' if v and v[0] < -45 and v[1] > 45 else 'falta', f'{v[0]:.0f}° … {v[1]:.0f}°' if v else '', True, (0x00E,))
    s = via['volante_sentido']; q = via['relacion']
    pon('volante_gps', 'falta' if s is None else 'bien' if s > .9 and RELACION[0] < q < RELACION[1] else 'mal', '' if s is None else f'{100 * s:.0f} %, {q:.1f}:1', True, (0x00E, 0x2F8))
    g = via['rueda_gps']; pon('velocidad', 'falta' if g is None else 'bien' if .95 < g < 1.05 else 'mal', '' if g is None else f'{100 * (g - 1):+.1f} %', True, (0x155, 0x2F8))
    g = via['tablero_rueda']; pon('tablero', 'falta' if g is None else 'bien' if .97 < g < 1.08 else 'mal', '' if g is None else f'{100 * (g - 1):+.1f} %', False, (0x368,))
    g, d = via['motor_rueda'], via['motor_dispersion']; pon('motor', 'falta' if g is None else 'bien' if d < .03 else 'mal', '' if g is None else f'{g:.1f} rpm por km/h', False, (0x108,))
    m = vis('marcha') - {'-'}; pon('marchas', 'bien' if m >= {'P', 'R', 'N', 'D'} else 'falta' if m else 'mal', ' '.join(x for x in 'PRND' if x in m), True, (0x118,))
    pon('freno', par('freno', 1, 2), '', True, (0x20A,))
    pon('puerta', par('puerta', 0, 1), '', True, (0x318,))
    pon('intermitentes', 'bien' if 1 in vis('int_izq') and 1 in vis('int_der') else 'falta', '', True, (0x318,))
    pon('luces', par('luces', 0, 1), '', False, (0x318,))
    pon('largas', 'bien' if 1 in vis('largas') else 'falta', '', False, (0x045,))
    pon('palanca', 'bien' if vis('palanca_crucero') - {0} else 'falta', '', True, (0x045,))
    pon('crucero', 'bien' if vis('crucero') & {1, 2} else 'falta', '', True, (0x368,))
    pon('cinturon', par('cinturon', 0, 1), '', False, (0x201,))
    e = vis('eac_error'); t = rango('par_volante')
    pon('direccion', 'bien' if t and t[1] - t[0] > 1 and max(abs(t[0]), abs(t[1])) < 20.4 else 'falta', f'{t[0]:.1f} … {t[1]:.1f} Nm' if t else '', True, (0x370,))
    pon('gps', 'bien' if 1 in vis('posicion') else 'falta', '', False, (0x3D8,))
    pon('ruedas', 'bien' if any(all(x) for x in vis('ruedas')) else 'falta', '', False, (0x31F,))
    if L.voltios:
        lo, hi = min(L.voltios), max(L.voltios); out.append({'id': 'voltios', 'estado': 'bien' if lo >= 12.5 else 'revisar', 'valor': f'{lo:.1f} … {hi:.1f} V', 'basico': False})
    if L.cortes: out.append({'id': 'cortes', 'estado': 'revisar', 'valor': str(L.cortes), 'basico': False})
    b = [x for x in out if x['basico']]
    ver = 'nada' if not lee else 'no' if any(x['estado'] == 'mal' for x in b) else 'faltan' if any(x['estado'] == 'falta' for x in b) else 'si'
    return {**_base(L, seg, via), 'veredicto': ver, 'datos': out}


def juntar(resultados):
    """Varias grabaciones del mismo coche (parado y en marcha): manda la que comprobó cada dato, y un «mal» no lo tapa nadie."""
    orden = {'mal': 3, 'bien': 2, 'revisar': 1, 'falta': 0}; d = {}
    for r in resultados:
        if not r['datos'] or r['veredicto'] == 'nada': continue
        for x in r['datos']:
            if x['id'] not in d or orden[x['estado']] > orden[d[x['id']]['estado']]: d[x['id']] = x
    b = [x for x in d.values() if x['basico']]
    sin = [r['veredicto'] for r in resultados if r['veredicto'] in ('otro_bus', 'apagado')]
    ver = (sin[0] if sin else 'nada') if not d else 'no' if any(x['estado'] == 'mal' for x in b) else 'faltan' if any(x['estado'] == 'falta' for x in b) else 'si'
    return {'veredicto': ver, 'datos': list(d.values()), 'grabaciones': len(resultados)}


def analizar(ruta):
    with open(ruta, encoding='utf-8', errors='replace') as f:
        return comprobar(Lector().leer(f))
