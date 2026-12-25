"""Conocer mi coche: dice que sí al coche bueno y que no a los que no lo son. Coches, móviles y pandas de mentira."""
import json, math, os, struct, sys, tempfile, unittest
from unittest import mock

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path[:0] = [os.path.join(RAIZ, x) for x in ('conocer', 'lib', 'grafico')]
import coche, equipo, knightos_conocer as kc, movil


def pon(largo, *campos):
    """campos: (inicio, bits, valor, motorola)."""
    n = 0
    for ini, b, v, mot in campos:
        v = int(v) & ((1 << b) - 1)
        if mot: n |= int.from_bytes((v << (largo * 8 - ((ini // 8) * 8 + 7 - ini % 8) - b)).to_bytes(largo, 'big'), 'little')
        else: n |= v << ini
    return n.to_bytes(largo, 'little')


def viaje(seg=400, escala=1.0, signo=1, relacion=14.5, quita=(), largo=None, extra=(), acciones=True):
    """Líneas de una grabación: parado haciendo la lista y luego en marcha, con curvas a los dos lados."""
    out = ['# panda: ' + 'a' * 24, '# tension inicial mV: 13500', 't_s,bus,id,data']; rumbo = 90.0
    for k in range(seg * 10):
        t = k / 10; parado = t < 40; v = 0.0 if parado else 60.0; m = [1, 2, 3, 4][int(t // 10)] if parado and acciones else 4 if not parado else 1
        rueda = 0 if parado else 2.0 * math.sin(t / 9); vol = (120 * math.sin(t / 3) if parado and acciones else rueda * relacion)
        rumbo = (rumbo + math.degrees(v / 3.6 * math.tan(math.radians(rueda)) / coche.BATALLA_M) * 0.1) % 360; ac = int(t) % 4 < 2 and parado and acciones; dic = {}
        dic[0x00E] = pon(8, (5, 14, round((vol * signo + 819.2) * 10), True)); dic[0x108] = pon(8, (32, 16, round(v * 74.6), False), (16, 13, 40, False)); dic[0x118] = pon(6, (12, 3, m, False))
        dic[0x155] = pon(8, (47, 16, round(v * escala * 100), True)); dic[0x20A] = pon(8, (2, 2, 2 if ac else 1, False)); dic[0x370] = pon(8, (19, 12, 2050 + round(300 * math.sin(t)), True), (55, 3, 0, True))
        veces = {0x00E: 10, 0x108: 10, 0x118: 10, 0x155: 5, 0x20A: 5, 0x370: 3}
        dic[0x045] = pon(8, (0, 6, 1 if ac else 0, False), (18, 2, 1 if ac else 0, False)); dic[0x201] = bytes([0x00 if ac else 0x10, 0, 0, 0, 0]); dic[0x318] = pon(8, (12, 2, int(ac), False), (55, 2, int(ac), True), (59, 2, int(ac), True), (61, 2, int(ac), True))
        dic[0x348] = bytes(8); dic[0x368] = pon(8, (12, 4, 1 if ac else 0, False), (16, 12, round(v * 10.1), False))
        if k % 10 == 0: dic[0x2F8] = pon(8, (24, 16, round(v * 256), False), (8, 16, round(rumbo * 128), False)); dic[0x31F] = bytes([120, 0] * 4); dic[0x3D8] = pon(8, (0, 28, 41000000, False))
        for i, d in dic.items():
            if i in quita: continue
            if largo and i in largo: d = d[:largo[i]]
            out += [f'{t + j / 1000:.4f},0,{i:X},{d.hex()}' for j in range(veces.get(i, 1))]
        out += [f'{t:.4f},0,{i:X},{bytes(8).hex()}' for i in extra]
    return out


def mira(**k):
    r = coche.comprobar(coche.Lector().leer(viaje(**k))); return r['veredicto'], {x['id']: x for x in r['datos']}


class Coche(unittest.TestCase):
    def test_el_bueno(self):
        v, d = mira(); self.assertEqual(v, 'si', {k: x for k, x in d.items() if x['estado'] != 'bien'}); self.assertTrue(all(x['estado'] == 'bien' for x in d.values()), d)

    def test_velocidad_en_millas(self):
        v, d = mira(escala=1 / 1.609); self.assertEqual((v, d['velocidad']['estado']), ('no', 'mal'))

    def test_volante_al_reves(self):
        v, d = mira(signo=-1); self.assertEqual((v, d['volante_gps']['estado']), ('no', 'mal'))

    def test_otra_direccion(self):
        v, d = mira(relacion=24); self.assertEqual((v, d['volante_gps']['estado']), ('no', 'mal'))

    def test_falta_un_mensaje_basico(self):
        v, d = mira(quita=(0x370,)); self.assertEqual((v, d['direccion']['valor']), ('no', 'no_aparece'))

    def test_otro_formato(self):
        v, d = mira(largo={0x118: 5}); self.assertEqual((v, d['marchas']['valor']), ('no', 'otro_formato'))

    def test_ya_lleva_autopilot(self):
        v, d = mira(extra=(0x399, 0x239)); self.assertEqual((v, d['sin_autopilot']['estado']), ('no', 'mal'))
        v, _ = mira(extra=(0x488, 0x214)); self.assertEqual(v, 'si')      # eso lo manda PrexPilot, no el coche

    def test_apagado_y_otro_bus(self):
        self.assertEqual(mira(quita=coche.ENCENDIDO)[0], 'apagado')
        self.assertEqual(mira(quita=tuple(coche.ESPERADO), extra=coche.TRACCION)[0], 'otro_bus')

    def test_sin_hacer_la_lista_no_da_el_visto_bueno(self):
        self.assertEqual(mira(acciones=False)[0], 'faltan'); self.assertEqual(mira(seg=39)[0], 'faltan')

    def test_vacia_rota_o_corta(self):
        for l in ([], ['# nada'], ['basura'] * 50, ['1,0,ZZ,00', '1,0,E', 'nan,0,E,00', 'inf,0,E,00'], ['1.0,0,E,205a']): self.assertEqual(coche.comprobar(coche.Lector().leer(l))['veredicto'], 'nada')

    def test_juntar(self):
        A = coche.comprobar(coche.Lector().leer(viaje(seg=39))); B = coche.comprobar(coche.Lector().leer(viaje(acciones=False))); M = coche.comprobar(coche.Lector().leer(viaje(signo=-1)))
        self.assertEqual(coche.juntar([A, B])['veredicto'], 'si'); self.assertEqual(coche.juntar([A, B, M])['veredicto'], 'no')      # un «distinto» no lo tapa otra grabación
        self.assertEqual(coche.juntar([])['veredicto'], 'nada'); self.assertEqual(coche.juntar([coche.comprobar(coche.Lector().leer(viaje(quita=coche.ENCENDIDO)))])['veredicto'], 'apagado')


def filas(n=400, fijo=False, fps=10.0, signo=1, cal=100):
    g = lambda s: 6 * math.sin(s / 15); out = []
    for s in range(n):
        plan = [0.0] * 495; giro = 0.0; antes = 0.0
        for i, tt in enumerate(movil.T_PLAN):
            giro += g(s + tt / 2 + .5) * (tt - antes) if i else 0; antes = tt; plan[i * 15 + 11] = -signo * math.radians(giro)
        out.append(json.dumps({'t': 1000 * s, 'kmh': '50', 'fps': fps, 'cal_pct': cal, 'plan_valido': True, 'plan': [0.1] * 495 if fijo else plan, 'imu': {'giro_vertical_dps': g(s), 'ventana_ms': 1000}}))
    return out


class Movil(unittest.TestCase):
    def test_modelo(self):
        r = lambda **k: movil.analizar(filas(**k)); e = lambda x: {d['id']: d['estado'] for d in x['datos']}
        self.assertEqual(r()['veredicto'], 'si', r()); self.assertEqual(e(r(fijo=True))['modelo_vivo'], 'mal'); self.assertEqual(r(fijo=True)['veredicto'], 'no')
        self.assertEqual(e(r(fps=4))['fps'], 'mal'); self.assertEqual(e(r(signo=-1))['sombra'], 'mal'); self.assertEqual(r(cal=40)['veredicto'], 'faltan'); self.assertEqual(r(n=10)['veredicto'], 'nada'); self.assertEqual(movil.analizar(['[]', 'x'])['veredicto'], 'nada')

    def adb(self, **c):
        c = {'modelo': 'VOG-L29', 'sdk': '29', 'abi': 'arm64-v8a', 'cl': '/vendor/lib64/libOpenCL.so', 'usb': 'feature:android.hardware.usb.host\n', 'app': 'versionName=2.29', **c}
        t = '\n==\n'.join([f"HUAWEI\n{c['modelo']}\n10\n{c['sdk']}\n{c['abi']}\nkirin980", 'MemTotal: 7800000 kB', c['usb'] + 'feature:android.hardware.camera\nfeature:android.hardware.sensor.gyroscope\nfeature:android.hardware.location.gps', c['cl'], '/dev/x 100 1 90000000 1% /data', c['app'], '', 'V-LINK 4.0', '']) + 'fin'
        with mock.patch.object(equipo, '_adb', return_value=t): return equipo.movil('X')

    def test_movil(self):
        m = self.adb(); self.assertEqual((m['veredicto'], m['prexpilot'], m['obd'].upper()), ('bien', True, 'V-LINK')); self.assertEqual(self.adb(modelo='Pixel 9')['veredicto'], 'quiza')
        for mal in ({'abi': ''}, {'cl': ''}, {'usb': ''}, {'sdk': '22'}, {'sdk': ''}): self.assertEqual(self.adb(**mal)['veredicto'], 'no', mal)
        with mock.patch.object(equipo, '_adb', return_value=''): self.assertIsNone(equipo.movil('X'))


class Panda(unittest.TestCase):
    def usb(self, pid='ddcc', tipo=7, ver=(18, 4, 5), fallo=None, ven='3801'):
        T = tempfile.mkdtemp(); d = T + '/1-1'; os.mkdir(d)
        for f, v in {'idVendor': ven, 'idProduct': pid, 'serial': 'b' * 24, 'busnum': '1', 'devnum': '7'}.items(): open(f'{d}/{f}', 'w').write(v)
        def leer(ruta, p, n):
            if fallo: raise fallo
            self.assertEqual(ruta, '/dev/bus/usb/001/007'); return {0xC1: bytes([tipo]), 0xD6: b'DEV-1\0\0', 0xDD: bytes(ver), 0xD2: struct.pack('<II', 1, 13500).ljust(n, b'\0')}[p]
        r = equipo.pandas(T, leer); return r[0] if r else None

    def test_pandas(self):
        p = self.usb(); self.assertEqual((p['veredicto'], p['datos'][0]['valor'], p['datos'][2]['valor']), ('bien', 'Red Panda', '13.5 V'))
        self.assertEqual(self.usb(tipo=3)['veredicto'], 'quiza'); self.assertEqual(self.usb(tipo=4)['veredicto'], 'no'); self.assertEqual(self.usb(ver=(12, 4, 5))['veredicto'], 'no'); self.assertEqual(self.usb(ver=(18, 2, 5))['veredicto'], 'no')
        self.assertEqual(self.usb(pid='ddee')['datos'][0]['porque'], 'recuperacion'); self.assertEqual(self.usb(fallo=PermissionError())['datos'][0]['porque'], 'sin_permiso'); self.assertEqual(self.usb(fallo=OSError())['datos'][0]['porque'], 'no_contesta'); self.assertIsNone(self.usb(ven='046d'))

    def test_no_se_puede_escribir(self):
        with mock.patch.object(equipo, '_control') as c:
            for p in (0xDC, 0xD8, 0xD1, 0xF3, 0xE7, 0xC0): self.assertRaises(ValueError, equipo._lee_usb, 'x', p, 1)
            c.assert_not_called(); equipo._lee_usb('x', 0xC1, 1); self.assertEqual(c.call_args[0][1] & 0x80, 0x80)

    def test_la_respuesta_se_copia_despues_de_llegar(self):
        import ctypes
        def ioctl(fd, orden, q): ctypes.memmove(struct.unpack('@BBHHHIP', bytes(q))[6], b'hola', 4); self.assertEqual(orden, 0xC0185500); return 4
        with mock.patch.object(equipo.fcntl, 'ioctl', side_effect=ioctl): self.assertEqual(equipo._lee_usb('/dev/null', 0xD6, 64), b'hola')



class Todo(unittest.TestCase):
    BIEN = {'modelo': 's', 'ano': 2013, 'autopilot': 'no', 'crucero': 'si', 'pines': 'si'}

    def test_preguntas_y_pasos(self):
        v = lambda **k: kc.valorar({**self.BIEN, **k})['veredicto']
        self.assertEqual(v(), 'bien'); self.assertEqual(v(ano=2014), 'quiza'); self.assertEqual(v(pines='no'), 'quiza'); self.assertEqual(v(pines='ns'), 'falta'); self.assertEqual(kc.valorar({})['veredicto'], 'falta')
        for k in ({'modelo': 'x'}, {'autopilot': 'si'}, {'crucero': 'no'}, {'ano': 2016}): self.assertEqual(v(**k), 'no', k)
        si = {'veredicto': 'si'}; d = {'respuestas': self.BIEN, 'can': si, 'piloto': si}; self.assertEqual(kc.pasos(d)['listo'], 'bien')
        for q, x in (('can', {'veredicto': 'no'}), ('piloto', {'veredicto': 'no'})): self.assertEqual(kc.pasos({**d, q: x})['listo'], 'no')
        for q in ('can', 'piloto', 'respuestas'): self.assertEqual(kc.pasos({a: b for a, b in d.items() if a != q})['listo'], 'falta')

    def test_guardar_y_analizar(self):
        T = tempfile.mkdtemp()
        with mock.patch.multiple(kc, CONF=T, GUARDADO=T + '/m.json', CASA=T + '/no'):
            kc.responder({'modelo': 's'}); kc.responder({'ano': 2013}); self.assertEqual(kc.leer()['respuestas'], {'modelo': 's', 'ano': 2013})
            for malo in ({'modelo': 'z'}, {'ano': '2013'}, {'otra': 1}): self.assertRaises(kc.Fallo, kc.responder, malo)
            kc.TRABAJO.update(activo=True, error=''); kc._analiza([('can', viaje()), ('viaje', filas())]); s = open(T + '/m.json').read()
            self.assertEqual((kc.leer()['can']['veredicto'], kc.leer()['piloto']['veredicto'], kc.TRABAJO['activo']), ('si', 'si', False)); self.assertNotIn('a' * 24, s)      # el número de la panda no se guarda
            self.assertRaises(kc.Fallo, kc.analizar, {'fichero': '/etc/passwd'}); kc.borrar({}); self.assertEqual(kc.leer(), {})

    def test_recibo_y_copia(self):
        import hashlib, re as r_
        S = 'b' * 24; T = tempfile.mkdtemp(); fs = {kc.PANDA: 'NAP ' + S + '\n'}; bueno = os.urandom(64); nombre = f'{kc.COPIAS_MOVIL}/20260101-101010-{hashlib.md5(bueno).hexdigest()}.bin'; bin_ = [bueno]
        def adb(_, orden, *a):
            if orden.startswith('ls '): return nombre + '\n' + kc.COPIAS_MOVIL + '/raro;reboot.bin\n' if bin_[0] else ''
            return fs.get(r_.search(r'(/sdcard/\S+)', orden)[1], '')
        def corre(a, **k):
            if a[3] == 'exec-out': return mock.Mock(stdout=bin_[0])
            x = subprocess_real(['sh', '-c', a[-1].replace('/sdcard', T)], capture_output=True, text=True); fs[kc.RECIBO] = open(T + '/flowpilot/epas-recibo').read(); return x
        import subprocess; subprocess_real = subprocess.run; si = {'veredicto': 'si'}; d = {'respuestas': self.BIEN, 'can': si, 'piloto': si}
        with mock.patch.object(equipo, 'moviles', return_value=[{'serie': 'M', 'estado': 'device'}]), mock.patch.object(equipo, '_adb', side_effect=adb), mock.patch.object(kc.subprocess, 'run', side_effect=corre), \
             mock.patch.multiple(kc, COPIAS=T + '/copias', EPAS_BYTES=64, EPAS_MD5=hashlib.md5(bueno).hexdigest()), mock.patch.object(kc, 'leer', side_effect=lambda: d):
            m = {'movil': 'M'}; lineas = lambda: sorted(fs[kc.RECIBO].split())
            d['can'] = {'veredicto': 'no'}; self.assertRaises(kc.Fallo, kc.visto, m); self.assertNotIn(kc.RECIBO, fs); d['can'] = si
            
            for mala in ('', 'OTRA ' + S, S, 'NAP x'): fs[kc.PANDA] = mala; self.assertRaises(kc.Fallo, kc.visto, m)
            fs[kc.PANDA] = 'NAP ' + S
            kc.visto(m); self.assertEqual(lineas(), ['coche=bien', 'panda=' + S]); self.assertTrue(os.path.exists(T + '/flowpilot/epas-pantalla'))
            for mala in (b'x' * 64, bueno[:-1], b''): bin_[0] = mala; self.assertRaises(kc.Fallo, kc.copia, m); self.assertFalse(os.path.exists(T + '/copias'))
            bin_[0] = bueno; f = kc.copia(m)['donde']; self.assertEqual(open(f, 'rb').read(), bueno); self.assertEqual(os.stat(T + '/copias').st_mode & 0o77, 0)
            self.assertEqual(lineas(), ['coche=bien', 'copia=' + hashlib.sha256(bueno).hexdigest(), 'panda=' + S])
            self.assertRaises(kc.Fallo, kc.visto, {'movil': 'otro'})

    def test_por_donde_iba(self):
        with mock.patch.object(kc, 'CONF', tempfile.mkdtemp()) as c, mock.patch.object(kc, 'GUARDADO', os.path.join(c, 'x.json')):
            self.assertEqual(kc.estado({})['hechos'], []); kc.hecho('panda'); kc.hecho('escucha'); kc.hecho('panda'); self.assertEqual(kc.estado({})['hechos'], ['escucha', 'panda']); self.assertEqual(kc.borrar({})['hechos'], [])

    def test_textos(self):
        es, en = (json.load(open(f'{RAIZ}/conf/idiomas/{i}.json', encoding='utf-8'))['conocer'] for i in ('es', 'en')); self.assertEqual(es.keys(), en.keys())
        for k in ('l_parado', 'l_marcha', 'w_haz_falta'): self.assertEqual(len(es[k]), len(en[k]))
        d = {x['id'] for x in coche.comprobar(coche.Lector().leer(viaje()))['datos']} | {x['id'] for x in movil.analizar(filas())['datos']} | {x['id'] for x in kc.valorar(self.BIEN)['datos']} | {'cortes'}
        self.assertEqual({x for x in d if 'd_' + x not in es}, set())


class Avisos(unittest.TestCase):
    def test_los_avisos_existen_en_todos_los_idiomas(self):
        import re as r_; html = open(f'{RAIZ}/conocer/conocer.html', encoding='utf-8').read() + open(f'{RAIZ}/conocer/knightos_conocer.py', encoding='utf-8').read(); usa = set(r_.findall(r"""["']((?:w|p|m|visto|copia)_[a-z_]*[a-z])["']""", html)); self.assertGreater(len(usa), 30)
        for i in ('es', 'en'): self.assertEqual(usa - set(json.load(open(f'{RAIZ}/conf/idiomas/{i}.json', encoding='utf-8'))['conocer']), set(), i)


if __name__ == '__main__': unittest.main()
