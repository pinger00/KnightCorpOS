"""La Forja: la jaula no enseña claves ni deja salir, y lo que se trae no toca la dirección."""
import http.client, importlib, io, json, os, re, shutil, socket, subprocess, sys, tempfile, threading, time, unittest
from unittest import mock

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(RAIZ, 'forja'))
import puente

OPENCODE = os.environ.get('KNIGHTOS_OPENCODE') or os.path.expanduser('~/.local/lib/knightos/opencode')


def jaula_posible():
    return bool(shutil.which('bwrap')) and subprocess.run(['bwrap', '--unshare-all', '--ro-bind', '/', '/', 'true'], capture_output=True).returncode == 0


def git(r, *a):
    return subprocess.run(['git', '-C', r, '-c', 'user.name=x', '-c', 'user.email=x@x', *a], capture_output=True, text=True, check=True).stdout.strip()


class Puentes(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, self.d, True); self.abiertos = []
        self.addCleanup(lambda: [puente.cerrar(s) for s in self.abiertos])

    def pedir(self, ruta, texto):
        s = puente.por_fichero(ruta)(); s.sendall(texto.encode()); s.settimeout(10); r = b''
        while x := s.recv(4096): r += x
        s.close(); return r.decode()

    def test_salida_solo_a_la_lista(self):
        negados = []; r = os.path.join(self.d, 's')
        self.abiertos.append(puente.servir_salida(r, ['api.openai.com', '*.chatgpt.com', 'casa.example'], negados.append))
        for x in ('CONNECT example.com:443', 'CONNECT api.openai.com:80', 'CONNECT api.openai.com.malo.com:443', 'CONNECT 127.0.0.1:443', 'GET http://api.openai.com/'):
            self.assertIn('403', self.pedir(r, x + ' HTTP/1.1\r\n\r\n'), x)
        self.assertEqual(len(negados), 5)
        # un nombre permitido que apunta a la red de casa tampoco pasa
        for ip in ('192.168.1.1', '127.0.0.1', '100.100.1.1', '169.254.1.1'):
            with mock.patch.object(puente.socket, 'getaddrinfo', return_value=[(socket.AF_INET, 1, 6, '', (ip, 443))]):
                self.assertIn('502', self.pedir(r, 'CONNECT casa.example:443 HTTP/1.1\r\n\r\n'), ip)

    def test_modelo_solo_cargados(self):
        sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
        import falso_lmstudio as f
        s = f.ThreadingHTTPServer(('127.0.0.1', 0), f.H); threading.Thread(target=s.serve_forever, daemon=True).start(); self.abiertos.append(s)
        r = os.path.join(self.d, 'm'); url = f'http://127.0.0.1:{s.server_address[1]}'
        self.abiertos.append(puente.servir_modelo(r, url))
        def http_(metodo, ruta, cuerpo=''):
            c = f'{metodo} {ruta} HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Length: {len(cuerpo)}\r\n\r\n{cuerpo}'; return self.pedir(r, c)
        self.assertEqual([m[0] for m in puente.modelos(url)], ['falso', 'grande-sin-cargar'])
        self.assertNotIn('grande', http_('GET', '/api/v1/models'))
        self.assertIn('fin', http_('POST', '/v1/chat/completions', '{"model": "falso", "messages": [], "tools": [{"name": "x"}]}'))
        self.assertIn('409', http_('POST', '/v1/chat/completions', '{"model": "grande-sin-cargar"}').split('\r\n')[0])
        for ruta in ('/api/v1/models/load', '/api/v1/models/download', '/api/v1/models/unload'):
            self.assertIn('404', http_('POST', ruta, '{"model": "falso"}').split('\r\n')[0], ruta)

    def test_la_vuelta_de_la_cuenta(self):
        with socket.socket() as s: s.bind(('127.0.0.1', 0)); puerto = s.getsockname()[1]
        json.dump([puerto, 22, 80], open(os.path.join(self.d, 'puertos'), 'w')); llega = []
        o = socket.socket(socket.AF_UNIX); o.bind(os.path.join(self.d, 'vuelta.sock')); o.listen(); self.abiertos.append(o)
        def dentro():
            while True:
                try: c, _ = o.accept()
                except OSError: return
                llega.append(c.recv(4096)); c.sendall(b'HTTP/1.1 200 OK\r\n\r\nhecho'); c.close()
        threading.Thread(target=dentro, daemon=True).start()
        v = puente.Vueltas(self.d); self.abiertos.append(v)
        for _ in range(40):
            if v.abiertos: break
            time.sleep(0.1)
        self.assertEqual(list(v.abiertos), [puerto])                     # nunca un puerto de sistema
        def pedir(ruta, metodo='GET'):
            c = http.client.HTTPConnection('127.0.0.1', puerto, timeout=5); c.request(metodo, ruta); return c.getresponse().read()
        self.assertEqual(pedir('/auth/callback?code=1&state=2'), b'hecho')
        self.assertTrue(llega[0].startswith(b'%d\nGET /auth/callback?code=1' % puerto))
        for a in (('/',), ('/otra',), ('/auth/callback', 'POST')):
            with self.assertRaises((http.client.HTTPException, OSError)): pedir(*a)


@unittest.skipUnless(jaula_posible(), 'este sistema no deja crear jaulas')
class Jaula(unittest.TestCase):
    def setUp(self):
        self.h = os.path.realpath(tempfile.mkdtemp()); self.addCleanup(shutil.rmtree, self.h, True)
        self.server = os.path.join(self.h, 'Documents/KnightOS/prex/server'); self.pilot = os.path.join(self.h, 'Documents/KnightOS/prexpilot-build/nap-java')
        for r, f in ((self.server, 'a.py'), (self.pilot, 'panda/board/main.c')):
            os.makedirs(os.path.dirname(os.path.join(r, f))); open(os.path.join(r, f), 'w').write('uno\n')
            git(r, 'init', '-q'); git(r, 'add', '-A'); git(r, 'commit', '-q', '-m', 'x')
        open(os.path.join(self.server, '.env'), 'w').write('CLAVE=secreta\n')
        e = mock.patch.dict(os.environ, {'HOME': self.h, 'KNIGHTOS_FORJA_PRUEBA': '1', 'KNIGHTOS_OPENCODE': OPENCODE}); e.start(); self.addCleanup(e.stop)
        os.environ.pop('XDG_RUNTIME_DIR', None)
        import knightos_forja
        self.k = importlib.reload(knightos_forja)
        with mock.patch('builtins.print'): self.k.preparar()

    def dentro(self, guion, carpeta='server', montar=None):
        ws = os.path.join(self.k.TALLER, carpeta)
        return self.k.correr(['bash', '-c', guion], self.k.montajes() if montar is None else montar, ws)

    def test_no_ve_claves_ni_red_ni_procesos(self):
        with socket.socket() as s:
            s.bind(('127.0.0.1', 0)); s.listen(); p = s.getsockname()[1]
            rc, out, err = self.dentro(f'cat {self.server}/.env; ls {self.server}; (exec 3<>/dev/tcp/127.0.0.1/{p}) && echo LLEGA; ls /proc | grep -c "^[0-9]"; ls -A ~; cat a.py')
        self.assertNotIn('secreta', out); self.assertNotIn('LLEGA', out); self.assertIn('uno', out)
        self.assertLess(int([l for l in out.split() if l.isdigit()][0]), 12)
        self.assertNotIn('forja.json', out)

    def test_traer_va_a_una_rama_y_no_mezcla(self):
        antes = git(self.server, 'rev-parse', 'HEAD')
        self.dentro('echo dos >> a.py; printf "#!/bin/sh\\ntouch %s/MAL\\n" "$HOME" > .git/hooks/pre-commit; chmod +x .git/hooks/pre-commit; git config core.fsmonitor "touch /tmp/MAL"')
        rama, repo, resumen = self.k.traer('server')
        self.assertEqual(git(self.server, 'rev-parse', 'HEAD'), antes); self.assertEqual(open(self.server + '/a.py').read(), 'uno\n')
        self.assertEqual(git(self.server, 'show', rama + ':a.py'), 'uno\ndos'); self.assertIn('a.py', resumen)
        self.assertFalse(os.path.exists('/tmp/MAL'))
        self.assertEqual(git(self.server, 'for-each-ref', 'refs/forja'), '')

    def test_la_panda_y_la_epas_solo_aceptando_el_riesgo(self):
        self.dentro('echo dos >> panda/board/main.c', 'prexpilot')
        with self.assertRaises(self.k.Peligro) as f: self.k.traer('prexpilot')
        self.assertEqual(f.exception.ficheros, ['panda/board/main.c']); self.assertIn('panda/board/main.c', str(f.exception)); self.assertNotIn('forja/', git(self.pilot, 'branch'))
        self.dentro('git checkout -q -- . ; git reset -q --hard refs/forja/base; echo x > EpasNueva.java', 'prexpilot')
        with self.assertRaises(self.k.Peligro): self.k.traer('prexpilot')
        P = self.portada(); m = P.marcha; self.assertEqual(P.traer('prexpilot'), {'peligro': ['EpasNueva.java']})
        self.assertIn('peligro', P.POST['/api/traer']({'p': 'prexpilot', 'acepto': 'si'}))      # solo vale un «sí» de verdad
        self.assertIn('rama', P.traer('prexpilot', True)); self.assertIn('forja/', git(self.pilot, 'branch'))
        # y otra vez al ponerlo en marcha: aceptar uno no vale para el otro
        self.assertEqual(P.poner('prexpilot'), {'peligro': ['EpasNueva.java']})
        with mock.patch.object(m, 'compilar', return_value='x.apk') as c:
            self.assertRaises(self.k.Peligro, m.poner, 'prexpilot'); c.assert_not_called(); self.assertIn('x.apk', m.poner('prexpilot', True))
        self.assertTrue(os.path.exists(self.pilot + '/EpasNueva.java'))

    def test_actualizar_junta_y_si_choca_no_rompe(self):
        self.dentro('echo mio > b.py')
        open(self.server + '/c.py', 'w').write('nuevo\n'); git(self.server, 'add', 'c.py'); git(self.server, 'commit', '-q', '-m', 'y')
        with mock.patch('builtins.print') as p: self.k.actualizar()
        ws = self.k.TALLER + '/server'
        self.assertTrue(os.path.exists(ws + '/c.py') and os.path.exists(ws + '/b.py'))
        self.dentro('echo suyo > c.py'); open(self.server + '/c.py', 'w').write('otro\n'); git(self.server, 'commit', '-q', '-am', 'z')
        with mock.patch('builtins.print') as p: self.k.actualizar()
        self.assertIn(self.k.t('act_choque', n='server'), str(p.mock_calls)); self.assertEqual(open(ws + '/c.py').read(), 'suyo\n')

    def portada(self):
        sys.modules['knightos_forja'] = self.k; sys.modules.pop('portada', None)
        import portada
        return portada

    def test_portada_cuenta_trae_descarta_y_deshace(self):
        p = self.portada(); de = lambda: {x['id']: x for x in p.proyectos()}
        self.assertEqual(de()['server']['ficheros'], 0)
        self.dentro('echo dos >> a.py; echo n > nuevo.py'); self.assertEqual((de()['server']['ficheros'], de()['server']['mas']), (2, 2))
        self.assertEqual(git(os.path.join(self.k.TALLER, 'server'), 'diff', '--cached', '--name-only'), '')     # mirar no toca nada
        self.assertIn('+dos', p.ver('server')['texto'])
        p.POST['/api/descartar']({'p': 'server'}); self.assertEqual(de()['server']['ficheros'], 0); self.assertFalse(os.path.exists(self.k.TALLER + '/server/nuevo.py'))
        p.POST['/api/recuperar']({'p': 'server'}); self.assertEqual(de()['server']['ficheros'], 2)
        p.POST['/api/descartar']({'p': 'server'}); self.dentro('echo otro > otro.py')      # deshacer no se lleva lo nuevo
        with self.assertRaises(self.k.Fallo): p.recuperar('server')
        self.assertTrue(os.path.exists(self.k.TALLER + '/server/otro.py')); self.dentro('rm otro.py'); p.recuperar('server')
        self.assertTrue(p.traer('server')['rama'].startswith('forja/')); self.assertEqual(de()['server']['ficheros'], 0)
        open(self.server + '/c.py', 'w').write('nuevo\n'); git(self.server, 'add', 'c.py'); git(self.server, 'commit', '-q', '-m', 'y')
        self.assertIn('server', p.al_dia()['lineas'][0]); self.assertEqual(de()['server']['ficheros'], 0)      # lo que llega de fuera no es un cambio de la IA
        self.dentro('echo dos >> panda/board/main.c', 'prexpilot')
        self.assertIn('peligro', p.traer('prexpilot'))
        with self.assertRaises(self.k.Fallo): p.ver('../fuera')

    def marcha(self):
        import marcha; return importlib.reload(marcha)

    def test_poner_en_marcha_y_volver(self):
        m = self.marcha(); R = self.server; h = lambda: self.k.cabeza(R); uno = h()
        self.assertRaises(self.k.Fallo, m.poner, 'server')                                      # nada traído
        self.dentro('echo dos > a.py'); self.k.traer('server'); self.assertTrue(m.pendiente(R)); vistas = []
        with mock.patch.object(m, 'prex_activo', return_value=True), mock.patch.object(m, 'reiniciar', side_effect=lambda: vistas.append(open(R + '/a.py').read()) or True), mock.patch.object(m, 'probar_server', return_value='9 passed'):
            open(R + '/a.py', 'w').write('a medias'); self.assertRaises(self.k.Fallo, m.poner, 'server'); self.assertEqual(open(R + '/a.py').read(), 'a medias'); git(R, 'checkout', '-q', '--', 'a.py')
            self.assertIn('9 passed', m.poner('server')); self.assertEqual((vistas, open(R + '/a.py').read(), m.pendiente(R)), (['dos\n'], 'dos\n', '')); self.assertTrue(m.se_puede_volver(R))
            m.volver('server'); self.assertEqual((h(), open(R + '/a.py').read()), (uno, 'uno\n')); self.assertFalse(m.se_puede_volver(R)); self.assertRaises(self.k.Fallo, m.volver, 'server')

    def test_si_algo_falla_todo_queda_como_estaba(self):
        m = self.marcha(); R = self.server; uno = self.k.cabeza(R); self.dentro('echo dos > a.py'); self.k.traer('server'); vistas = []
        igual = lambda: self.assertEqual((self.k.cabeza(R), open(R + '/a.py').read(), m.se_puede_volver(R)), (uno, 'uno\n', False))
        with mock.patch.object(m, 'probar_server', side_effect=self.k.Fallo('mal')): self.assertRaises(self.k.Fallo, m.poner, 'server'); igual()
        with mock.patch.object(m, 'prex_activo', return_value=True), mock.patch.object(m, 'reiniciar', side_effect=lambda: vistas.append(open(R + '/a.py').read()) or len(vistas) > 1), mock.patch.object(m, 'probar_server', return_value=''):
            self.assertRaises(self.k.Fallo, m.poner, 'server'); igual(); self.assertEqual(vistas, ['dos\n', 'uno\n'])      # se reinicia otra vez, con el código de antes
        open(R + '/a.py', 'w').write('tres\n'); git(R, 'commit', '-qam', 'x'); tres = self.k.cabeza(R)
        self.assertRaises(self.k.Fallo, m.poner, 'server'); self.assertEqual((self.k.cabeza(R), open(R + '/a.py').read()), (tres, 'tres\n'))      # chocan

    def test_ni_librerias_ni_direccion_ni_app_que_no_compila(self):
        m = self.marcha(); self.dentro('echo x > requirements-lock.txt'); self.k.traer('server'); self.assertRaises(self.k.Fallo, m.poner, 'server')
        P = self.pilot; uno = self.k.cabeza(P); git(P, 'checkout', '-q', '-b', 'forja/20260101-000000'); open(P + '/panda/board/main.c', 'w').write('dos\n'); git(P, 'commit', '-qam', 'x'); git(P, 'checkout', '-q', '-')
        with mock.patch.object(m, 'compilar') as c: self.assertRaises(self.k.Fallo, m.poner, 'prexpilot'); c.assert_not_called()      # aunque la rama no venga de «traer»
        git(P, 'branch', '-D', 'forja/20260101-000000'); self.dentro('echo x > otro.txt', 'prexpilot'); self.k.traer('prexpilot')
        with mock.patch.object(m, 'compilar', side_effect=self.k.Fallo('no')): self.assertRaises(self.k.Fallo, m.poner, 'prexpilot')
        self.assertEqual(self.k.cabeza(P), uno); self.assertFalse(os.path.exists(P + '/otro.txt'))

    def test_las_pruebas_van_encerradas(self):
        m = self.marcha(); os.makedirs(self.server + '/tests'); os.makedirs(self.server + '/.venv/bin')
        open(self.server + '/.venv/bin/python', 'w').write('#!/bin/sh\n[ -e .env ] && echo ve la clave && exit 1\n[ -e "$HOME/Documents/KnightOS/prex/server/.env" ] && exit 1\ncat a.py; echo 3 passed\n'); os.chmod(self.server + '/.venv/bin/python', 0o755)
        self.assertEqual(m.probar_server('HEAD'), '3 passed')
        open(self.server + '/.venv/bin/python', 'w').write('#!/bin/sh\necho roto; exit 1\n'); self.assertRaises(self.k.Fallo, m.probar_server, 'HEAD')
        # una que ya fallaba no bloquea; una nueva, sí
        open(self.server + '/tests/test_a.py', 'w').write('x'); git(self.server, 'add', '-f', 'tests/test_a.py'); git(self.server, 'commit', '-qm', 'x'); viejo = self.k.cabeza(self.server)
        open(self.server + '/.venv/bin/python', 'w').write('#!/bin/sh\necho "FAILED tests/test_a.py::t - x"; [ -e nuevo ] && echo "FAILED tests/test_a.py::u - y"; echo "1 failed"; exit 1\n')
        self.assertIn('1 failed (', m.probar_server(viejo)); open(self.server + '/nuevo', 'w').write('x'); git(self.server, 'add', 'nuevo'); git(self.server, 'commit', '-qm', 'y'); nuevo = self.k.cabeza(self.server); git(self.server, 'reset', '-q', '--hard', viejo)
        with self.assertRaises(self.k.Fallo) as e: m.probar_server(nuevo)
        self.assertIn('test_a.py::u', str(e.exception)); self.assertNotIn('::t', str(e.exception))

    def test_parar_sin_systemd(self):
        q = subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(60)', 'knightos_forja.py'], start_new_session=True); self.addCleanup(q.kill)
        os.makedirs(self.k.CONF, exist_ok=True); r = os.path.join(self.k.CONF, self.k.UNIDAD + '.pid'); open(r, 'w').write(str(q.pid))
        threading.Thread(target=q.wait, daemon=True).start()
        with mock.patch.object(self.k.shutil, 'which', return_value=None): self.k.parar()
        time.sleep(0.3); self.assertIsNotNone(q.poll()); self.assertFalse(os.path.exists(r))
        open(r, 'w').write(str(os.getpid())); self.k.parar()          # un número reutilizado por otro programa: ni tocarlo

    def test_portada_espera_a_que_opencode_este_listo(self):
        p = self.portada(); nada = {'data': [{'id': 'openai', 'methods': [{'type': 'key'}]}]}; ya = {'data': [{'id': 'openai', 'methods': [{'type': 'key'}, {'id': 'chatgpt-browser', 'type': 'oauth'}]}]}
        with mock.patch.object(p.k, 'api', side_effect=[nada, nada, ya]) as api, mock.patch.object(p.time, 'sleep'):
            self.assertEqual(len(p._conexiones()['openai']['methods']), 2); self.assertEqual(api.call_count, 3)
        with mock.patch.object(p.k, 'api', return_value=nada): self.assertIn('openai', p._conexiones(espera=0))      # y no se queda para siempre

    def test_portada_solo_con_su_clave_y_sin_guardar_claves(self):
        p = self.portada(); srv = p.ThreadingHTTPServer(('127.0.0.1', 0), p.Pagina); srv.visto = 0
        threading.Thread(target=srv.serve_forever, daemon=True).start(); self.addCleanup(srv.server_close); self.addCleanup(srv.shutdown)
        def pide(ruta, datos=None, **c):
            h = http.client.HTTPConnection('127.0.0.1', srv.server_address[1]); h.request('POST' if datos is not None else 'GET', ruta, datos, c); r = h.getresponse(); return r.status, r.read()
        t = '?t=' + p.CLAVE
        self.assertEqual([pide('/')[0], pide('/api/estado')[0], pide('/api/estado' + t, Host='malo.com')[0], pide('/api/traer' + t, '{}')[0]], [403] * 4)
        cod, html = pide('/' + t); self.assertEqual(cod, 200); self.assertNotIn(b'__TEXTOS__', html)
        self.assertEqual(pide('/portada.jpg' + t)[0], 200); self.assertEqual(pide('/portada-logo.jpg' + t)[0], 200)
        j = {'Content-Type': 'application/json'}
        with mock.patch.object(p.k, 'arrancar'), mock.patch.object(p.k, 'parar'), mock.patch.object(p.time, 'sleep'), mock.patch.object(p, '_conexiones'), mock.patch.object(p.k, 'api', side_effect=OSError('sk-secreta')) as api, mock.patch('sys.stderr', new_callable=io.StringIO) as err:
            cod, r = pide('/api/clave' + t, json.dumps({'cual': 'openai', 'clave': 'sk-secreta-larga'}), **j)
        self.assertEqual(cod, 500); self.assertNotIn(b'sk-', r); self.assertNotIn('sk-', err.getvalue()); self.assertEqual(api.call_args[0][1], {'key': 'sk-secreta-larga'})
        for d, _, fs in os.walk(self.h):
            for f in fs:
                if os.path.isfile(os.path.join(d, f)): self.assertNotIn(b'sk-secreta', open(os.path.join(d, f), 'rb').read())
        self.assertEqual(pide('/api/clave' + t, json.dumps({'cual': 'otro', 'clave': 'x' * 20}), **j)[0], 400)

    @unittest.skipUnless(os.access(OPENCODE, os.X_OK), 'sin OpenCode')
    def test_una_pregunta_de_verdad_solo_lee(self):
        with socket.socket() as s: s.bind(('127.0.0.1', 0)); p = s.getsockname()[1]
        g = self.h + '/guion.json'
        json.dump([{'tool': 'shell', 'args': {'command': 'cat a.py .env; echo no > a.py; echo $?', 'description': 'x'}}, {'texto': 'Hecho.'}], open(g, 'w'))
        f = subprocess.Popen([sys.executable, os.path.join(RAIZ, 'tests/falso_lmstudio.py'), str(p), g]); self.addCleanup(lambda: (f.kill(), f.wait()))
        for _ in range(50):
            try: socket.create_connection(('127.0.0.1', p), 1).close(); break
            except OSError: time.sleep(0.1)
        self.k.guardar(donde='casa', modelo='lmstudio/falso')
        with mock.patch.dict(os.environ, {'KNIGHTOS_LMSTUDIO': f'http://127.0.0.1:{p}'}):
            self.assertEqual(self.k.preguntar('hola'), {'ok': True, 'texto': 'Hecho.'})
        v = http.client.HTTPConnection('127.0.0.1', p); v.request('GET', '/vistas'); vio = json.dumps(json.load(v.getresponse()))
        self.assertIn('uno', vio); self.assertNotIn('secreta', vio); self.assertIn('Read-only file system', vio)


class Piezas(unittest.TestCase):
    def test_senales_de_cada_tesla(self):
        """La lista por modelo y la que de verdad lee el salpicadero tienen que decir lo mismo."""
        d = json.load(open(os.path.join(RAIZ, 'forja/coches/tesla.json'), encoding='utf-8')); usa = {int(x, 16) for x in d['salpicadero']}
        kt = os.path.join(RAIZ, '../app/app/src/main/java/com/castla/mirror/prex/ChassisCan.kt')
        if os.path.exists(kt):
            s = open(kt, encoding='utf-8').read(); extra = re.search(r'TABLE\.keys \+ setOf\(([^)]*)\)', s)[1]
            self.assertEqual(usa, {int(x, 16) for x in re.findall(r'(?m)^\s*(0x\w{3}) to listOf', s) + extra.split(', ')})
        falta = {c['coche']: c['faltan_del_salpicadero'] for c in d['coches'] if 'mensajes' in c}
        self.assertEqual([len(v) for k, v in falta.items() if 'sin Autopilot' not in k], [0, 0, 1, 1])
        for c in d['coches']: self.assertTrue(c['fuente'].startswith('https://github.com/'))
        self.assertIn('BO_ 305 EPAS3P_sysStatus', open(os.path.join(RAIZ, 'forja/coches/tesla-raven.dbc'), encoding='utf-8').read())

    def test_otro_vehiculo_se_puede_traer(self):
        """Añadir los datos de un coche no enseña el aviso de peligro; tocar la dirección o la panda, sí."""
        guia = open(os.path.join(RAIZ, 'forja/otro-coche.md'), encoding='utf-8').read(); K = 'app/src/main/java/com/castla/mirror/prex/'
        for x in ('CarModel.kt', 'prex_salpicadero_fuentes.py', 'grabaciones/'): self.assertIn(x, guia)
        self.assertIn('/forja/programa/otro-coche.md', open(os.path.join(RAIZ, 'forja/guia.md'), encoding='utf-8').read())
        lista = open(os.path.join(RAIZ, 'forja/protegidos.txt'), encoding='utf-8').read().split('\n')
        for x in ('app/' + K + 'CarModel.kt', 'server/app/prex_salpicadero_fuentes.py'): self.assertNotIn(x, lista)
        for x in ('app/' + K + 'ChassisCan.kt', 'prexpilot/panda/board/safety/safety_tesla.h', 'prexpilot/common/java/ai.flow.common/NapLateral.java'): self.assertIn(x, lista)
        for c in ('es', 'en'):
            d = json.load(open(os.path.join(RAIZ, f'conf/idiomas/{c}.json'), encoding='utf-8'))['portada']
            self.assertIn('{c}', d['coche_x']); self.assertIn('otro-coche.md', d['coche_x'])

    def test_lista_de_protegidos_y_programa_fijado(self):
        l = open(os.path.join(RAIZ, 'forja/protegidos.txt')).read().split('\n')
        self.assertGreater(len(l), 400); self.assertIn('prexpilot/panda/board/main.c', l)
        s = open(os.path.join(RAIZ, 'instalar-desde-cero.sh')).read()
        self.assertRegex(s, r'OPENCODE_SHA256=[0-9a-f]{64}\n')

    def test_leer_respuesta(self):
        import knightos_forja as k
        j = lambda *e: '\n'.join(json.dumps(x) for x in e)
        texto = lambda s: {'type': 'text', 'part': {'text': s}}
        self.assertEqual(k.leer_respuesta(j(texto('miro'), {'type': 'tool_use', 'part': {}}, texto('ya')) + '\nbasura')['texto'], 'ya')
        self.assertFalse(k.leer_respuesta('')['ok']); self.assertFalse(k.leer_respuesta(j({'type': 'error', 'error': {'m': 1}}))['ok'])

    def test_encuentra_el_claude_de_la_app(self):
        import knightos_forja as k
        with tempfile.TemporaryDirectory() as d, mock.patch.object(k, 'HOME', d), mock.patch.object(k.shutil, 'which', return_value=None), \
                mock.patch.dict(os.environ):
            os.environ.pop('PREX_CLAUDE_CLI', None)
            self.assertIsNone(k.claude())
            for v in ('2.1.99', '2.1.345', '2.1.100'):
                r = os.path.join(d, '.config/Claude/claude-code', v, 'abc/claude'); os.makedirs(os.path.dirname(r)); open(r, 'w').close(); os.chmod(r, 0o755)
            self.assertIn('/2.1.345/', k.claude())


if __name__ == '__main__':
    unittest.main()
