"""Pruebas del instalador. Uso: python3 -m unittest discover -s tests   (no tocan el equipo: todo en carpetas temporales)"""
import hashlib, importlib.util, json, os, re, shutil, socket, subprocess, tempfile, threading, unittest, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
R = lambda *p: os.path.join(RAIZ, *p)
leer = lambda *p: open(R(*p), encoding='utf-8').read()


def cargar(ruta):
    spec = importlib.util.spec_from_file_location(os.path.basename(ruta)[:-3], R(ruta))
    m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
    return m


CAT = json.loads(leer('conf/modulos.json'))
SH = ['instalar-desde-cero.sh', 'lib/almacen.sh', 'lib/entornos.sh', 'lib/actualizar.sh', 'lib/llaves.sh'] + sorted('pasos/' + f for f in os.listdir(R('pasos')))


class Catalogo(unittest.TestCase):
    def test_idiomas_completos(self):
        import glob
        claves = lambda x, r='': {k2 for k, v in (x.items() if isinstance(x, dict) else enumerate(x)) for k2 in (claves(v, f'{r}/{k}') if isinstance(v, (dict, list)) else {f'{r}/{k}'})}
        es, *otros = [json.load(open(f'{RAIZ}/conf/idiomas/{i}.json', encoding='utf-8')) for i in ('es', 'en')]
        for o in otros: self.assertEqual(claves(es), claves(o))

    def test_paquetes_existen_y_estan_en_el_completo(self):
        conf = {l.split('|')[0].strip(): l.split('|') for l in leer('paquetes/modulos.conf').splitlines() if l.strip() and l[0] != '#'}
        for m in CAT['modulos']:
            self.assertIn(m['paquete'], conf)
        for c in CAT['componentes']:
            self.assertIn(c['paquete'], {None} | {m['paquete'] for m in CAT['modulos']})
        for campos in conf.values():
            for d in campos[1].split():
                self.assertIn(d, set(conf) | {'lm-studio', 'podman', 'osmium-tool', 'uidmap', 'passt', 'netavark', 'aardvark-dns', 'crun', 'xvfb', 'xauth'})

    def test_el_instalador_acepta_todos_los_papeles(self):
        for papel in [c['id'] for c in CAT['componentes'] if c['paquete']] + [m['papel'] for m in CAT['modulos']]:
            r = subprocess.run([R('instalar-desde-cero.sh'), '--idioma', 'es', '--plan', '--papeles', papel],
                               capture_output=True, text=True, stdin=subprocess.DEVNULL)
            self.assertEqual(r.returncode, 0, r.stdout)
        r = subprocess.run([R('instalar-desde-cero.sh'), '--idioma', 'es', '--plan', '--papeles', 'nada'],
                           capture_output=True, text=True, stdin=subprocess.DEVNULL)
        self.assertEqual(r.returncode, 2)

    def test_perfiles(self):
        ids = {c['id'] for c in CAT['componentes']}
        for p in CAT['perfiles']:
            self.assertLessEqual(set(p['componentes'] or []), ids); self.assertTrue(p['nombre']['es'] and p['nombre']['en'])

    def test_textos_en_los_dos_idiomas(self):
        for x in CAT['componentes']:
            for c in ('titulo', 'texto'):
                self.assertTrue(x[c]['es'] and x[c]['en'])


class Idiomas(unittest.TestCase):
    def test_todo_mensaje_tiene_traduccion(self):
        tr = {l.split('\t')[0] for l in leer('conf/idiomas/en.tsv').splitlines() if '\t' in l}
        faltan = [m for f in SH for m in re.findall(r"\b(?:di|aviso|paso|t) '([^']+)'", leer(f)) if m not in tr]
        self.assertEqual(faltan, [])

    def test_las_variables_se_conservan(self):
        v = lambda s: sorted(set(re.findall(r'\$\{?[A-Za-z_]+', s)))
        for l in leer('conf/idiomas/en.tsv').splitlines():
            if '\t' in l and l[0] != '#':
                es, en = l.split('\t')[:2]
                self.assertEqual(v(es), v(en), l)


class PaginasIdiomas(unittest.TestCase):
    def test_mismos_textos_en_todos(self):
        """Los ficheros de idioma tienen las mismas claves y huecos ({n}, {x}…); lo que falte saldría en inglés."""
        L = {f[:-5]: json.loads(leer('conf/idiomas', f)) for f in os.listdir(R('conf/idiomas')) if f.endswith('.json')}
        huecos = lambda t: sorted(re.findall(r'\{\w+\}', json.dumps(t)))
        for cod, d in L.items():
            for parte in ('asistente', 'panel'):
                self.assertEqual(d[parte].keys(), L['es'][parte].keys(), cod)
                for k, t in d[parte].items():
                    self.assertEqual(huecos(t), huecos(L['es'][parte][k]), (cod, k))
        self.assertEqual(set(L) - {'es'}, {f[:-4] for f in os.listdir(R('conf/idiomas')) if f.endswith('.tsv')})

    def test_las_paginas_usan_claves_que_existen(self):
        for pag, parte in (('grafico/index.html', 'asistente'), ('nodo/panel.html', 'panel')):
            claves = json.loads(leer('conf/idiomas/es.json'))[parte]
            usadas = set(re.findall(r'\bL\.([a-z_0-9]+)', leer(pag))) | ({'arrancar', 'parar', 'reiniciar', 'actualizar'} if parte == 'panel' else set())   # L[acción]
            self.assertEqual(usadas - set(claves), set(), pag)
            self.assertEqual({k for k in claves if k not in usadas}, set(), pag + ' (sobran)')

    def test_un_idioma_nuevo_es_un_fichero(self):
        t = cargar('lib/textos.py')
        with tempfile.TemporaryDirectory() as d:
            for f in ('es.json', 'en.json'):
                shutil.copy(R('conf/idiomas', f), d)
            it = json.loads(leer('conf/idiomas/en.json')); it['nombre'] = 'Italiano'; it['asistente'] = {'sig': '</script>Avanti'}
            open(d + '/it.json', 'w').write(json.dumps(it)); t.CARPETA = d
            self.assertEqual([x['nombre'] for x in t.idiomas('panel').values()], ['Castellano', 'English', 'Italiano'])
            pag = t.pagina(R('grafico/index.html'), 'asistente').decode()
            self.assertNotIn('__TEXTOS__', pag); self.assertEqual(pag.count('</script>'), leer('grafico/index.html').count('</script>'))


class Ayudante(unittest.TestCase):
    """knightos-modulo se ejecuta como administrador sin contraseña: solo puede instalar lo de la lista."""
    def correr(self, *args, usb=True, antigua=False):
        with tempfile.TemporaryDirectory() as d:
            lista, repo, apt = d + '/lista', d + '/casa/usb.list', d + '/apt.list'; os.mkdir(d + '/casa')
            os.mkdir(d + '/mi usb')
            if usb: open(d + '/mi usb/InRelease', 'w').write('x')
            open(lista, 'w').write('knightos-module-core\nknightos-full\n'); open(apt if antigua else repo, 'w').write('deb [signed-by=/x] file:' + d + '/mi%20usb ./\n')
            for n in ('apt-get', 'loginctl'):
                open(f'{d}/{n}', 'w').write(f'#!/bin/sh\n[ -f {apt} ] && v=visto || v=no; echo "$v {n} $*" >> {d}/hecho\n'); os.chmod(f'{d}/{n}', 0o755)
            s = leer('paquetes/knightos-modulo').replace('/usr/lib/knightos/modulos.lista', lista)
            s = s.replace('/etc/apt/sources.list.d/knightos.list', apt).replace('/etc/knightos/usb.list', repo).replace('PATH=/usr/sbin', f'PATH={d}:/usr/sbin')
            open(d + '/m', 'w').write(s)
            r = subprocess.run(['sh', d + '/m', *args], capture_output=True, text=True, env={'PATH': '/usr/bin:/bin'})
            self.assertFalse(os.path.exists(apt), 'apt se queda mirando el USB')
            return r.returncode, open(d + '/hecho').read().replace(d, '') if os.path.exists(d + '/hecho') else ''

    def test_bueno(self):
        rc, hecho = self.correr('instalar', 'knightos-module-core')
        self.assertEqual(rc, 0); self.assertIn('visto apt-get install -y -q knightos-module-core\n', hecho)   # apt lo ve mientras instala, y solo entonces
        self.assertEqual(self.correr('instalar', 'knightos-module-core', antigua=True), (0, hecho))              # instalado con una versión anterior

    def test_sin_el_usb_no_llama_a_apt(self):
        self.assertEqual(self.correr('instalar', 'knightos-module-core', usb=False), (1, ''))

    def test_malos(self):
        for m in ('', 'bash', '-oX=1', 'knightos-full\n-oX=1', '-oX=1\nknightos-full', 'knightos-full bash', '*', 'knightos-.*'):
            self.assertEqual(self.correr('instalar', m), (2, ''), repr(m))
        self.assertEqual(self.correr('quitar', 'knightos-full'), (2, ''))
        self.assertEqual(self.correr(), (2, ''))


@unittest.skipUnless(shutil.which('dpkg-deb') and shutil.which('dpkg-scanpackages'), 'hace falta dpkg-dev')
class Indice(unittest.TestCase):
    def test_rutas_relativas_y_solo_lo_cambiado(self):
        ix = cargar('paquetes/indexar.py')
        with tempfile.TemporaryDirectory() as d:
            repo = d + '/repo'; os.makedirs(repo)
            def deb(n, v):
                p = d + '/p'; shutil.rmtree(p, ignore_errors=True); os.makedirs(p + '/DEBIAN')
                open(p + '/DEBIAN/control', 'w').write(f'Package: {n}\nVersion: {v}\nArchitecture: all\nMaintainer: x\nDescription: x\n')
                subprocess.run(['dpkg-deb', '--root-owner-group', '-b', p, f'{repo}/{n}.deb'], check=True, capture_output=True)
            deb('uno', '1.0~a'); deb('dos', '1')
            with mock.patch('builtins.print') as pr:
                ix.indexar(repo); ix.indexar(repo); deb('uno', '2'); ix.indexar(repo)
            self.assertEqual([c.args[0].split('(')[1] for c in pr.call_args_list], ['2 calculados)', '0 calculados)', '1 calculados)'])
            t = open(repo + '/Packages').read()
            self.assertEqual(re.findall(r'^Filename: (.*)$', t, re.M), ['./dos.deb', './uno.deb'])
            self.assertIn('Version: 2\n', t)
            for n, h in zip(('dos', 'uno'), re.findall(r'^SHA256: (.*)$', t, re.M)):
                self.assertEqual(h, hashlib.sha256(open(f'{repo}/{n}.deb', 'rb').read()).hexdigest())


class Trozos(unittest.TestCase):
    def test_instalar_repetir_actualizar_y_danado(self):
        e = cargar('paquetes/empaquetar_almacen.py')
        with tempfile.TemporaryDirectory() as d:
            x = d + '/m/x.gguf'; os.makedirs(d + '/m')
            def correr(huella_de, a, b):
                if a is not None:
                    open(x + '.part-00', 'w').write(a); open(x + '.part-01', 'w').write(b)
                post, _ = e.guion_juntar([('m/x.gguf', hashlib.sha256(huella_de.encode()).hexdigest())])
                return subprocess.run(['sh', '-c', post.replace('A=/' + e.DESTINO, 'A=' + d)], capture_output=True).returncode, open(x).read()
            self.assertEqual(correr('uno-dos', 'uno-', 'dos'), (0, 'uno-dos'))
            self.assertEqual(correr('uno-dos', None, None), (0, 'uno-dos'))
            self.assertEqual(correr('tres-4', 'tres-', '4'), (0, 'tres-4'))
            self.assertEqual(correr('uno-dos', 'ro', 'to'), (1, 'tres-4'))


class Traer(unittest.TestCase):
    """El almacén: de aquí se saca todo sin internet."""
    def sh(self, d, guion):
        return subprocess.run(['bash', '-c', f'set -euo pipefail; AQUI={RAIZ}; HOME={d}; REPOS_DESDE=; RELEASE_DIR=; MODELOS_DESDE=; KNIGHTOS_ALMACEN={d}/alm\n'
                               '. "$AQUI/lib/idioma.sh"; . "$AQUI/lib/almacen.sh"; curl() { return 7; }\n' + guion], capture_output=True, text=True)

    def test_entero_trozos_huella_y_sin_red(self):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(d + '/alm/a')
            open(d + '/alm/a/x', 'w').write('hola'); open(d + '/alm/a/y.part-00', 'w').write('ho'); open(d + '/alm/a/y.part-01', 'w').write('la')
            h = hashlib.sha256(b'hola').hexdigest()
            r = self.sh(d, f'traer u {d}/x a/x {h}; traer u {d}/y a/y {h}; cat {d}/x {d}/y; rc=0; traer u {d}/z a/x {"0"*64} >/dev/null || rc=$?; echo " $rc"; rc=0; traer u {d}/w a/no || rc=$?; echo $rc; ls {d}')
            self.assertEqual(r.stdout.split(), ['holahola', '2', '1', 'alm', 'x', 'y'], r.stderr)

    def test_un_modelo_que_falla_no_para_a_los_demas(self):
        with tempfile.TemporaryDirectory() as d:
            for f in ('b.gguf',):
                os.makedirs(d + '/alm/modelos/r/m'); open(d + '/alm/modelos/r/m/' + f, 'w').write('b')
            aq = d + '/inst'; os.makedirs(aq + '/conf')
            open(aq + '/conf/lmstudio-modelos.txt', 'w').write(''.join(f'base hf r/m {f} {hashlib.sha256(b"b").hexdigest()} v\n' for f in ('a.gguf', 'b.gguf')))
            r = self.sh(d, 'quiere() { [ $1 = ia ]; }; paso() { :; }; aviso() { echo "AVISO $(t "$1")"; }; FAMILIA=otra; MODELOS_NOCHE=true; LMSTUDIO_VERSION=1\n'
                        f'P=$AQUI/pasos/070-ia.sh; AQUI={aq}; . $P; echo FIN')
            self.assertEqual(r.returncode, 0, r.stderr)
            self.assertIn('no se pudo bajar a.gguf', r.stdout); self.assertIn('listo: r/m/b.gguf', r.stdout); self.assertIn('FIN', r.stdout)


class Release(unittest.TestCase):
    def pasos(self, *args):
        with tempfile.TemporaryDirectory() as d:
            guion = leer('pasos/050-release.sh'); i = guion.index('if quiere release'); cab = leer('instalar-desde-cero.sh')
            cab = cab[cab.index('VENV_PREX=true; VENV_TTS=true'):cab.index("  # en el orden de TODOS")]
            r = subprocess.run(['bash', '-c', 'set -euo pipefail; PAPELES=$1; HOME=$2; C=$2; PB=$2; APP=$2/app; quiere() { :; }; paso() { :; }; di() { :; }; binarios_que_faltan() { echo x; }; aviso() { :; }; modelos_enteros() { return 1; }\n'
                                'traer_paquete() { echo "$1"; [ $3 = bien ]; }\n'.replace('$3', args[1]) + cab + 'fi\n' + guion[i:] + 'echo sigue', '-', args[0], d], capture_output=True, text=True)
            return r.stdout.split()

    def test_cada_papel_trae_lo_suyo(self):
        todo = ['prexpilot-binarios', 'app-binarios', 'modelos-conduccion']
        self.assertEqual(self.pasos('prex', 'bien'), ['modelos-servidor', 'modelo-oido', 'sigue'])
        self.assertEqual(self.pasos('voz', 'bien'), ['modelo-voz', 'sigue'])
        self.assertEqual(self.pasos('voz', 'mal'), ['modelo-voz', 'sigue'])
        self.assertEqual(self.pasos('oido', 'bien'), ['modelos-servidor', 'modelo-oido', 'sigue'])
        self.assertEqual(self.pasos('compilar', 'bien'), todo + ['sigue'])
        self.assertEqual(self.pasos('p30', 'bien'), ['modelos-conduccion', 'sigue'])
        self.assertEqual(self.pasos('prex,compilar', 'bien'), todo + ['modelos-servidor', 'modelo-oido', 'sigue'])
        self.assertEqual(self.pasos('', 'bien'), todo + ['modelos-servidor', 'modelo-oido', 'modelo-voz', 'sigue'])
        self.assertEqual(self.pasos('prex', 'mal'), ['modelos-servidor', 'modelo-oido', 'sigue'])   # sin internet ni paquete: se avisa y sigue


class Servicios(unittest.TestCase):
    def activados(self, papeles, *ficheros):
        with tempfile.TemporaryDirectory() as d:
            for f in ficheros:
                os.makedirs(os.path.dirname(f'{d}/{f}'), exist_ok=True); open(f'{d}/{f}', 'w').write('x'); os.chmod(f'{d}/{f}', 0o755)
            r = subprocess.run(['bash', '-c', 'set -euo pipefail; AQUI=$1; HOME=$2; PAPELES=$3; PB=$2/pb; MAQ=$2/maq; U=; USER=u; export PREX_LMS_BIN=/no-hay; ARRANCAR=true; RAIZ=false; SERVER=$2/server; SERVICIO_OIDO=$4; VENV_TTS=$5; quiere() { :; }; paso() { :; }; di() { :; }; aviso() { :; }; loginctl() { echo yes; }; tailscale() { echo 8543; }; node() { :; }\n'
                                'systemctl() { case "$*" in *daemon-reload) ;; *enable*) shift 2; [ "$1" = --now ] && shift; [ $# -gt 0 ] || { echo VACIO; return 1; }; echo "$@";; esac; }\n. $1/pasos/110-servicios.sh; echo sigue', '-', RAIZ, d, papeles, str('oido' in papeles).lower(), str('voz' in papeles).lower()],
                               capture_output=True, text=True)
            self.assertEqual(r.returncode, 0, r.stderr); return [x for x in r.stdout.split() if x.endswith(('.service', '.timer')) or x in ('sigue', 'VACIO')]   # sin LM Studio, su guion avisa

    def test_solo_lo_que_puede_funcionar(self):
        self.assertEqual(self.activados('oido'), ['prex-whisper.service', 'sigue'])
        self.assertEqual(self.activados('voz'), ['prex-voxcpm.service', 'sigue'])
        self.assertEqual(self.activados('llm', '.lmstudio/bin/lms'), ['knightos-cerebro.service', 'sigue'])
        self.assertEqual(self.activados('voz', '.config/systemd/user/prex.service'), ['sigue'])   # con Core en el equipo, la lleva él
        self.assertEqual(self.activados('prex,voz,llm', '.lmstudio/bin/lms'), ['prex.service', 'vigilar-accesos.timer', 'sigue'])
        self.assertEqual(self.activados('prex'), ['prex.service', 'vigilar-accesos.timer', 'sigue'])
        todo = ['.config/prex/tunnel-token', 'maq', 'pb/viajes/viaje-auto.sh']
        self.assertCountEqual(self.activados('prex', *todo), ['castla-relay.service', 'prex.service', 'prex-tunnel.service',
                                                         'prexpilot-viaje-auto.service', 'vigilar-accesos.timer', 'sigue'])


class Movil(unittest.TestCase):
    def instalar(self, d, elegido, huella_buena=True, conectado=True, modelos='bien', local=None, publicada=True):
        os.makedirs(d + '/alm/pilot', exist_ok=True); os.makedirs(d + '/pb/release-p30/models', exist_ok=True)
        llegan = {'bien': 'cat "%s"' % R('conf/modelos-conduccion.sha256'), 'mal': 'echo x'}[modelos]
        if publicada: open(d + '/alm/pilot/PrexPilot.apk', 'w').write('apk')
        if local:
            os.makedirs(d + '/nap/salida', exist_ok=True); open(d + '/nap/salida/PrexPilot-mia.apk', 'w').write('mia')
            if local == 'vieja': os.utime(d + '/nap/salida/PrexPilot-mia.apk', (1, 1)); open(d + '/nap/salida/no-compila', 'w').close()
        open(d + '/alm/pilot/PrexPilot.apk.sha256', 'w').write(hashlib.sha256(b'apk' if huella_buena else b'otra').hexdigest() + '  PrexPilot.apk\n')
        os.makedirs(d + '/bin', exist_ok=True)
        open(d + '/bin/adb', 'w').write(f'#!/bin/sh\necho "$*" >> {d}/adb.log\n[ "$3" = get-state ] && exit {0 if conectado else 1}\ncase "$*" in *sha256sum*) {llegan}; exit;; esac\necho Success\n'); os.chmod(d + '/bin/adb', 0o755)
        r = subprocess.run(['bash', '-c', f'set -euo pipefail; AQUI={RAIZ}; HOME={d}; PATH={d}/bin:$PATH; REPOS_DESDE=; RELEASE_DIR=; MODELOS_DESDE=; KNIGHTOS_ALMACEN={d}/alm; PB={d}/pb; NAP={d}/nap; SDK={d}; KIT=\n'
                            f'export KNIGHTOS_MOVIL={elegido}; . "$AQUI/lib/idioma.sh"; . "$AQUI/lib/almacen.sh"; modelos_enteros() {{ :; }}; bajar_app() {{ return 1; }}; quiere() {{ [ $1 = p30 ]; }}; paso() {{ :; }}; aviso() {{ echo "! $*"; }}; . "$AQUI/pasos/120-p30.sh"; echo sigue'], capture_output=True, text=True)
        log = d + '/adb.log'
        return r.returncode, open(log).read() if os.path.exists(log) else '', r.stdout + r.stderr

    def test_solo_en_el_elegido_y_con_huella(self):
        with tempfile.TemporaryDirectory() as d:
            rc, log, o = self.instalar(d, 'ABC123'); self.assertEqual(rc, 0, o)
            self.assertIn('install -r', log); self.assertTrue(all(l.startswith('-s ABC123 ') for l in log.splitlines()), log)
        for kw in ({'elegido': ''}, {'elegido': 'ABC123', 'huella_buena': False}, {'elegido': 'ABC123', 'conectado': False}):
            with tempfile.TemporaryDirectory() as d:
                rc, log, o = self.instalar(d, **kw); self.assertEqual(rc, 0); self.assertNotIn(' install ', log); self.assertIn('! móvil:', o)

    def test_nunca_en_silencio(self):
        with tempfile.TemporaryDirectory() as d:      # la compilada aquí manda...
            rc, log, o = self.instalar(d, 'A', local='nueva'); self.assertIn('PrexPilot-mia.apk', log); self.assertIn('compilada en este PC', o); self.assertNotIn('! móvil:', o)
        with tempfile.TemporaryDirectory() as d:      # ...salvo que la última compilación fallara
            rc, log, o = self.instalar(d, 'A', local='vieja'); self.assertNotIn('mia.apk', log); self.assertIn('alm/pilot/PrexPilot.apk', log); self.assertIn('anterior al código', o)
        with tempfile.TemporaryDirectory() as d:      # sin ninguna app, el resumen dice que hay que repetir
            rc, log, o = self.instalar(d, 'A', publicada=False); self.assertEqual(rc, 0); self.assertNotIn(' install ', log); self.assertIn('! móvil: no se ha podido terminar', o)
        with tempfile.TemporaryDirectory() as d:      # modelos a medias en el móvil: ni se instala
            rc, log, o = self.instalar(d, 'A', modelos='mal'); self.assertNotIn(' install ', log); self.assertIn('no han llegado enteros', o); self.assertIn('! móvil:', o)


class ModelosDeConduccion(unittest.TestCase):
    def test_solo_enteros(self):
        with tempfile.TemporaryDirectory() as d:
            m = d + '/pb/release-p30/models'; os.makedirs(d + '/conf')
            for f in ('scarab/vision.mnn', 'scarab/policy.mnn', 'v0111/vision.mnn', 'v0111/policy.mnn'):
                os.makedirs(os.path.dirname(f'{m}/{f}'), exist_ok=True); open(f'{m}/{f}', 'w').write(f)
            open(d + '/conf/modelos-conduccion.sha256', 'w').write(''.join(f'{hashlib.sha256(f.encode()).hexdigest()}  {f}\n' for f in ('scarab/vision.mnn', 'scarab/policy.mnn', 'v0111/vision.mnn', 'v0111/policy.mnn')))
            def bien():
                return subprocess.run(['bash', '-c', f'set -euo pipefail; REPOS_DESDE=; RELEASE_DIR=; . {RAIZ}/lib/almacen.sh; AQUI={d}; PB={d}/pb; modelos_enteros'], capture_output=True).returncode == 0
            self.assertTrue(bien())
            for f in ('scarab/policy.mnn', 'v0111/vision.mnn'):
                antes = open(f'{m}/{f}').read(); open(f'{m}/{f}', 'w').write(''); self.assertFalse(bien())
                os.remove(f'{m}/{f}'); self.assertFalse(bien()); open(f'{m}/{f}', 'w').write(antes); self.assertTrue(bien())


class CarpetaDeDatos(unittest.TestCase):
    def test_como_la_entiende_el_servidor(self):
        d = cargar('lib/datos.py')
        for env, valor in (('CARPETA=familia\nPREX_DATA_DIR=${CARPETA}/memoria\n', 'familia/memoria'), ('PREX_DATA_DIR="mis datos"  # local\n', 'mis datos'),
                           ("export PREX_DATA_DIR='a b' # x\n", 'a b'), ('PREX_DATA_DIR=${NO_ESTA:-otra}\n', 'otra'), ('PREX_DATA_DIR=\n', 'data'),
                           ('PREX_DATA_DIR=uno\nPREX_DATA_DIR=dos # y ya\n', 'dos'), ('#PREX_DATA_DIR=no\n', 'data')):
            with tempfile.TemporaryDirectory() as t:
                open(t + '/.env', 'w').write(env); self.assertEqual(d.carpeta(t), os.path.realpath(os.path.join(t, valor)), env)


class Reparto(unittest.TestCase):
    def setUp(self):
        self.r = cargar('lib/reparto.py')
        ej = R('../server/.env.example')
        self.nuevo = open(ej).read() if os.path.exists(ej) else 'LMSTUDIO_URL=http://127.0.0.1:1234\nVOXCPM_URL=http://127.0.0.1:17495\n'

    def v(self, t, *claves):
        return [self.r.leer(t, c) for c in claves]

    def test_solo_core_usa_los_otros_equipos(self):
        t = self.r.aplicar(self.nuevo, 'fuera', 'fuera')
        self.assertEqual(self.v(t, 'LMSTUDIO_URL', 'PREX_LMSTUDIO_MANAGED', 'VOXCPM_URL', 'PREX_TTS_MANAGED', 'PREX_WHISPER_REMOTE_URL'),
                         ['http://127.0.0.1:27234', 'false', 'http://127.0.0.1:27495', 'false', 'http://127.0.0.1:27494'])
        # después se añade aquí el cerebro: vuelve a llevarlo Core
        t = self.r.aplicar(t, 'aqui', 'fuera', 'gemma')
        self.assertEqual(self.v(t, 'LMSTUDIO_URL', 'PREX_LMSTUDIO_MANAGED', 'LMSTUDIO_MODEL', 'PREX_TTS_MANAGED'), ['http://127.0.0.1:1234', 'true', 'gemma', 'false'])
        self.assertEqual(self.r.aplicar(t, 'aqui', 'fuera', 'gemma'), t)

    def test_lo_puesto_a_mano_no_se_toca(self):
        mio = 'LMSTUDIO_URL=http://otro:1234\nLMSTUDIO_MODEL=mio\nVOXCPM_URL=http://otro:9\nPREX_WHISPER_REMOTE_URL=http://w:1\nPREX_SLEEP_MODEL=x\nPREX_GUARDIAN_NIGHT_MODEL=y\n'
        self.assertEqual(self.r.aplicar(mio, 'aqui', 'aqui', 'gemma', ('a', 'b')), mio)

    def test_recuerdos_de_la_serie(self):
        self.assertIn('ATLAS_ROOT=/x/atlas\n', self.r.aplicar('ATLAS_ROOT=\nA=1\n', recuerdos='/x/atlas'))
        self.assertEqual(self.r.aplicar('ATLAS_ROOT=/mio\n', recuerdos='/x/atlas'), 'ATLAS_ROOT=/mio\n')

    def test_noche(self):
        t = self.r.aplicar(self.nuevo, 'aqui', 'aqui', 'g', ('qwen3.5-9b', 'ud@q2_k_xl'))
        self.assertEqual(self.v(t, 'PREX_SLEEP_MODEL', 'PREX_GUARDIAN_NIGHT_MODEL', 'PREX_GUARDIAN_NIGHT'), ['qwen3.5-9b', 'ud@q2_k_xl', 'true'])


class Pasos(unittest.TestCase):
    def test_todos_terminan_en_true(self):
        """«. paso.sh» devuelve lo de su última orden: con set -e, un «[ … ] && …» falso al final pararía la instalación."""
        for f in sorted(os.listdir(R('pasos'))):
            self.assertRegex(leer('pasos', f).rstrip().split('\n')[-1], '^true\\b', f)

    def test_llega_al_final_sin_elegir_nada(self):
        with tempfile.TemporaryDirectory() as d:
            r = subprocess.run([R('instalar-desde-cero.sh'), '--idioma', 'es', '--modulos', 'ninguno'], capture_output=True, text=True,
                               stdin=subprocess.DEVNULL, env={'HOME': d, 'PATH': os.environ['PATH'], 'USER': 'u'})
            self.assertEqual(r.returncode, 0, r.stderr); self.assertIn('Terminado.', r.stdout)


class Nodo(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.casa = tempfile.mkdtemp()
        with mock.patch.dict(os.environ, HOME=cls.casa):
            cls.n = cargar('nodo/knightos_nodo.py')
        cls.n.Nodo.clave = 'clave-de-prueba'
        cls.srv = ThreadingHTTPServer(('127.0.0.1', 0), cls.n.Nodo)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown(); cls.srv.server_close(); shutil.rmtree(cls.casa)

    def pedir(self, ruta, datos=None, clave='clave-de-prueba'):
        q = urllib.request.Request(f'http://127.0.0.1:{self.srv.server_address[1]}{ruta}', headers={'X-KnightOS-Clave': clave},
                                   data=None if datos is None else json.dumps(datos).encode())
        try:
            with urllib.request.urlopen(q, timeout=20) as r:
                return r.status, r.read().decode()
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode()

    def test_codigo_del_movil(self):
        """El código sale con guion (ABCDE-FGHJK): así lo escribe server/tools/codigo_emparejar.py."""
        viejo = self.n.cmd
        try:
            for salida, vale in (('Código de un solo uso (válido 10 min): ABCDE-FGH23', 'ABCDEFGH23'), ('ABCDEFGH23', ''), ('', '')):
                self.n.cmd = lambda *a, s=salida: (0, s)
                self.assertEqual(self.n.codigo_movil(), vale)
        finally:
            self.n.cmd = viejo

    def test_clave(self):
        for ruta, datos in (('/', None), ('/api/estado', None), ('/api/accion', {}), ('/api/modulo', {})):
            self.assertEqual(self.pedir(ruta, datos, 'mala')[0], 403)
        self.assertEqual(self.pedir('/')[0], 200)
        self.assertEqual(self.pedir('/api/nada')[0], 404)

    def test_entre_equipos_la_clave_no_viaja(self):
        n = self.n; visto = []; puerto = self.srv.server_address[1]
        class Ajeno(BaseHTTPRequestHandler):            # un equipo de Tailscale que no es de casa
            def log_message(self, *a): pass
            def do_GET(self):
                visto.append((self.path, dict(self.headers))); b = json.dumps({'reto': 'a' * 32, 'prueba': 'b' * 64}).encode()
                self.send_response(200); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
        ajeno = ThreadingHTTPServer(('127.0.0.1', 0), Ajeno); threading.Thread(target=ajeno.serve_forever, daemon=True).start()
        try:
            with mock.patch.object(n, 'PUERTO', ajeno.server_address[1]), self.assertRaises(OSError):
                n.pedir('127.0.0.1', '/api/accion', 'clave-de-prueba', {'a': 1})
        finally:
            ajeno.shutdown(); ajeno.server_close()
        self.assertEqual(len(visto), 1); self.assertNotIn('clave-de-prueba', str(visto)); self.assertNotIn('Firma', str(visto))
        with mock.patch.object(n, 'PUERTO', puerto), mock.patch.object(n, 'REC', mock.Mock(ahora=dict)):
            self.assertEqual(n.pedir('127.0.0.1', '/api/accion', 'clave-de-prueba', {'componente': 'ssh', 'accion': 'parar'})['detalle'], 'acción no permitida')
            self.assertIn('yo', n.pedir('127.0.0.1', '/api/estado', 'clave-de-prueba', t=20))
            with self.assertRaises(OSError):
                n.pedir('127.0.0.1', '/api/estado', 'otra-clave')
            def manda(firma, ruta='/api/accion', cuerpo=b'{}'):
                q = urllib.request.Request(f'http://127.0.0.1:{puerto}{ruta}', cuerpo, {'X-KnightOS-Firma': firma})
                try:
                    with urllib.request.urlopen(q, timeout=20) as r: return r.status
                except urllib.error.HTTPError as e: return e.code
            f = lambda: n.firmar('127.0.0.1', 'clave-de-prueba', 'POST', '/api/accion', b'{}')['X-KnightOS-Firma']
            una = f(); self.assertEqual((manda(una), manda(una)), (200, 403))                       # repetida
            self.assertEqual((manda(f(), '/api/modulo'), manda(f(), cuerpo=b'{"a":1}')), (403, 403))   # para otra cosa
            una = f()
            with mock.patch.dict(n.RETOS, {una.split('.')[0]: 0}): self.assertEqual(manda(una), 403)   # caducada
            self.assertEqual((manda('x'), manda('ñ.ñ'.encode().decode('latin-1'))), (403, 403))
        with mock.patch.object(n, 'RETOS', {}), mock.patch.object(n, 'RETOS_MAX', 5):
            for _ in range(20): n.nuevo_reto()
            self.assertLessEqual(len(n.RETOS), 5)

    def test_enlace_entero_y_solo_para_programas(self):
        n = self.n; recibido = []
        class Voz(BaseHTTPRequestHandler):
            def log_message(self, *a): pass
            def do_POST(self):
                recibido.append((self.path, self.rfile.read(int(self.headers['Content-Length'])), dict(self.headers)))
                self.send_response(200); self.end_headers(); self.wfile.write(b'audio')
        voz = ThreadingHTTPServer(('127.0.0.1', 0), Voz); threading.Thread(target=voz.serve_forever, daemon=True).start()
        with socket.socket() as s: s.bind(('127.0.0.1', 0)); libre = s.getsockname()[1]
        def pide(**cab):
            q = urllib.request.Request(f'http://127.0.0.1:{libre}/habla?x=1', b'z' * 300000, cab)
            try:
                with urllib.request.urlopen(q, timeout=20) as r: return r.status, r.read()
            except urllib.error.HTTPError as e: return e.code, b''
        try:
            with mock.patch.object(n, 'PUERTO', self.srv.server_address[1]), mock.patch.dict(n.SERVICIOS, voz=voz.server_address[1]), \
                 mock.patch.dict(n.RUTAS, voz=('remoto', '127.0.0.1', 'otro')):
                n.servidor_enlace('voz', libre, 'clave-de-prueba')
                self.assertEqual(pide(), (200, b'audio'))
                self.assertEqual((pide(Origin='https://malo.com')[0], pide(Host='malo.com')[0]), (403, 403))
        finally:
            voz.shutdown(); voz.server_close()
        self.assertEqual(len(recibido), 1); self.assertEqual(recibido[0][:2], ('/habla?x=1', b'z' * 300000)); self.assertNotIn('knightos', str(recibido[0][2]).lower())

    def test_enlazar_un_movil(self):
        n = self.n
        with mock.patch.object(n.Nodo, 'clave', 'clave-de-prueba'), mock.patch.object(n, 'cmd', return_value=(0, 'Código de un solo uso (válido 10 min): ABCDE23456')):
            self.assertEqual(self.pedir('/api/movil', {}, 'mala')[0], 403)
            self.assertEqual(json.loads(self.pedir('/api/movil', {})[1]), {'ok': True, 'codigo': 'ABCDE23456', 'minutos': 10})
        with mock.patch.object(n.Nodo, 'clave', 'clave-de-prueba'), mock.patch.object(n, 'cmd', return_value=(-1, '')):
            self.assertFalse(json.loads(self.pedir('/api/movil', {})[1])['ok'])

    def test_unir_equipos(self):
        n = self.n; clave = n.clave_de_casa()
        with mock.patch.object(n.Nodo, 'clave', 'clave-de-prueba'), mock.patch('builtins.print'):
            self.assertEqual(self.pedir('/api/unirse', {'codigo': 'AAAAAAAA'}, '')[0], 403)          # nadie lo ha pedido
            self.assertEqual(self.pedir('/api/emparejar', {}, 'mala')[0], 403)                        # solo desde el panel
            cod = json.loads(self.pedir('/api/emparejar', {})[1])['codigo']; self.assertRegex(cod, '^[A-Z2-9]{8}$')
            bien = f'{cod[:4].lower()}-{cod[4:]}'
            self.assertEqual(self.pedir('/api/unirse', {'codigo': 'AAAAAAAA'}, '')[0], 403)
            self.assertEqual(json.loads(self.pedir('/api/unirse', {'codigo': bien, 'nombre': 'x'}, '')[1]), {'clave': 'clave-de-prueba'})
            self.assertEqual(self.pedir('/api/unirse', {'codigo': bien}, '')[0], 403)                 # una sola vez
            cod = json.loads(self.pedir('/api/emparejar', {})[1])['codigo']
            for _ in range(5):
                self.assertEqual(self.pedir('/api/unirse', {'codigo': 'BBBBBBBB'}, '')[0], 403)
            self.assertEqual(self.pedir('/api/unirse', {'codigo': cod}, '')[0], 403)                  # a los 5 fallos se anula
            cod = json.loads(self.pedir('/api/emparejar', {})[1])['codigo']
            with mock.patch.dict(n.EMPAREJAR, hasta=0):
                self.assertEqual(self.pedir('/api/unirse', {'codigo': cod}, '')[0], 403)              # caducado
        self.assertEqual(n.clave_de_casa(), clave)

    def test_entrar_en_una_casa(self):
        n = self.n
        with tempfile.TemporaryDirectory() as d, mock.patch.object(n, 'CONF', d), mock.patch.object(n, 'HOME', d), mock.patch.object(n, 'REDES', list(n.REDES)), mock.patch.object(n, 'CONF_NODO', {}):
            os.makedirs(d + '/.config'); os.symlink(d, d + '/.config/knightos')
            vieja = n.clave_de_casa(); resp = mock.MagicMock(); resp.__enter__.return_value.read.return_value = json.dumps({'clave': 'n' * 43}).encode()
            for malo in ('8.8.8.8', '127.0.0.1'):
                self.assertFalse(n.unirse(malo, 'X')[0])
            with mock.patch.object(n.urllib.request, 'urlopen', return_value=resp):
                self.assertEqual(n.unirse('192.168.1.20', 'ABCD-EFGH'), (True, ''))
            self.assertEqual((n.clave_de_casa(), open(d + '/clave.anterior').read().strip()), ('n' * 43, vieja))
            self.assertEqual(os.stat(d + '/clave').st_mode & 0o777, 0o600)
            self.assertEqual(sorted(open(d + '/nodo.conf').read().split()), ['PARES=192.168.1.20', 'REDES=192.168.1.0/24'])
            self.assertTrue(n.en_mis_redes('192.168.1.30')); self.assertFalse(n.en_mis_redes('192.168.2.30'))
            resp.__enter__.return_value.read.return_value = b'{"clave":"a\\nb"}'
            with mock.patch.object(n.urllib.request, 'urlopen', return_value=resp):
                self.assertFalse(n.unirse('192.168.1.20', 'X')[0])
            self.assertEqual(n.clave_de_casa(), 'n' * 43)
            # si no se puede guardar, sigue en su casa de siempre, sin restos
            resp.__enter__.return_value.read.return_value = json.dumps({'clave': 'z' * 43}).encode()
            with mock.patch.object(n.urllib.request, 'urlopen', return_value=resp), mock.patch.object(n, 'apuntar_equipo', side_effect=OSError(28, 'disco lleno')):
                self.assertFalse(n.unirse('192.168.1.20', 'X')[0])
            self.assertEqual(n.clave_de_casa(), 'n' * 43); self.assertFalse(os.path.exists(d + '/clave.nueva'))
            # tampoco si falla lo último, cambiar la clave: la red vuelve a ser la de antes
            antes, redes, cambia = open(d + '/nodo.conf').read(), list(n.REDES), os.replace
            def falla(a, b):
                if b.endswith('/clave'): raise OSError(5, 'error')
                return cambia(a, b)
            with mock.patch.object(n.urllib.request, 'urlopen', return_value=resp), mock.patch.object(n.os, 'replace', falla):
                self.assertFalse(n.unirse('10.1.1.20', 'X')[0])
            self.assertEqual((open(d + '/nodo.conf').read(), n.REDES, n.clave_de_casa()), (antes, redes, 'n' * 43))

    def test_servicio_caido_contesta_entero(self):
        """Sin Content-Length, quien pregunta se queda esperando (HTTP/1.1 no cierra)."""
        h = mock.MagicMock(); h.headers = {}; h.command = 'GET'
        with mock.patch.object(self.n.http.client.HTTPConnection, 'request', side_effect=OSError):
            self.n.reenviar(h, '127.0.0.1', 1, '/')
        cab = dict(c.args for c in h.send_header.call_args_list)
        self.assertEqual(cab['Content-Length'], str(len(h.wfile.write.call_args.args[0])))

    def test_acciones_y_modulos_fuera_de_la_lista(self):
        self.assertEqual(json.loads(self.pedir('/api/accion', {'componente': 'ssh', 'accion': 'parar'})[1]), {'ok': False, 'detalle': 'acción no permitida'})
        self.assertEqual(json.loads(self.pedir('/api/modulo', {'modulo': 'bash'})[1]), {'ok': False, 'detalle': 'módulo desconocido'})

    def test_otro_equipo(self):
        n = self.n
        with mock.patch.object(n, 'ip_tailscale', lambda: '100.64.0.1'), mock.patch.object(n, 'pedir', return_value={'ok': True}) as p:
            self.pedir('/api/accion', {'ip': '100.64.0.2', 'componente': 'voz', 'accion': 'parar', 'otra': 1})
            self.pedir('/api/modulo', {'ip': '100.64.0.2', 'modulo': 'm'})
            self.pedir('/api/registro?ip=100.64.0.2&componente=voz')
            self.assertEqual([c.args[1:2] + c.args[3:] for c in p.call_args_list],
                             [('/api/accion', {'componente': 'voz', 'accion': 'parar'}, 90), ('/api/modulo', {'modulo': 'm'}, 15),
                              ('/api/registro?componente=voz', None, 10)])
            p.reset_mock()
            for ip in ('8.8.8.8', 'evil.example', '192.168.1.5'):   # fuera de mis redes: nunca se manda la clave
                self.assertFalse(json.loads(self.pedir('/api/accion', {'ip': ip})[1])['ok'])
                self.assertIn('texto', json.loads(self.pedir('/api/registro?ip=' + ip)[1]))
            p.assert_not_called()

    def test_los_equipos_fijos_no_se_pierden(self):
        with mock.patch.dict(self.n.CONF_NODO, PARES=['192.168.1.20']):
            for salida in ((0, 'basura'), (-1, ''), (0, '{}')):
                with mock.patch.object(self.n, 'cmd', return_value=salida):
                    self.assertEqual([p['ip'] for p in self.n.pares_tailscale()], ['192.168.1.20'])

    def test_modulos_que_ofrece_el_panel(self):
        with tempfile.TemporaryDirectory() as d:
            open(d + '/m', 'w').write('knightos-module-core\nknightos-full\notro\n')
            usb = cargar('lib/usb.py').modulos_del_usb
            for ruta, espera in ((d + '/m', ['knightos-module-core']), (d + '/no', [])):
                with mock.patch.object(self.n, 'modulos_del_usb', lambda: usb(ruta)), mock.patch.object(self.n, '_MOD_CACHE', [0, None]):
                    self.assertEqual([m for m in self.n.modulos()['disponibles'] if m != 'knightos-full'], espera)

    def test_rastro_solo_cuando_cambia(self):
        with mock.patch('builtins.print') as p:
            for e in (None, ValueError('a'), ValueError('a'), ValueError('b'), None, None):
                self.n.rastro('x', e)
        self.assertEqual(p.call_count, 3)


class Asistente(unittest.TestCase):
    def test_catalogo_y_papeles(self):
        s = cargar('grafico/servidor.py')
        self.assertEqual(s.MODULO_DEB, {'prex': 'knightos-module-core', 'llm': 'knightos-module-brain', 'noche': 'knightos-module-brain-noche',
                                        'voz': 'knightos-module-voice', 'compilar': 'knightos-module-forja', 'oido': 'knightos-module-hearing',
                                        'p30': 'knightos-module-pilot', 'mapas': 'knightos-module-mapas'})
        e = s.info_equipo()
        self.assertEqual(len(e['componentes']), 10); self.assertIn(e['zona'], e['zonas'])

    def test_servicios(self):
        s = cargar('grafico/servidor.py')
        with tempfile.TemporaryDirectory() as d:
            s.HOME, s.SERVER = d, d + '/server'; os.makedirs(s.SERVER)
            open(s.SERVER + '/.env', 'w').write('A=1\nTESSIE_API_KEY=\nVIN=   # nada\nPREX_LOCAL_TIMEZONE=Europe/Andorra\n')
            self.assertEqual(s.servicios_puestos(), [])
            bueno = {'tessie': ' abcDEF123456 ', 'vin': '5YJSA1E26HF000337', 'openai': 'sk-' + 'x' * 20, 'mapas': 'mi-equipo', 'zona': 'Europe/Madrid', 'tunel': 'e' * 60, 'claude': '', 'otra': 'x'}
            v, f = s.valores_servicios(bueno)
            self.assertEqual(v, {'TESSIE_API_KEY': 'abcDEF123456', 'VIN': '5YJSA1E26HF000337', 'OPENAI_API_KEY': 'sk-' + 'x' * 20, 'PREX_LOCAL_TIMEZONE': 'Europe/Madrid',
                                 'PREX_NOMINATIM_URL': 'http://mi-equipo:18080', 'PREX_OVERPASS_URL': 'http://mi-equipo:18081', 'PREX_OSRM_URL': 'http://mi-equipo:18082'})
            s._poner_env(v)
            for r, x in f.items():
                s._guardar_secreto(r, x); self.assertEqual(os.stat(r).st_mode & 0o777, 0o600)
            t = open(s.SERVER + '/.env').read()
            self.assertIn('A=1\n', t); self.assertEqual(t.count('TESSIE_API_KEY='), 1); self.assertEqual(os.stat(s.SERVER + '/.env').st_mode & 0o777, 0o600)
            self.assertEqual(sorted(s.servicios_puestos()), ['mapas', 'openai', 'tessie', 'tunel', 'vin'])
            # nada de colar otra variable con un salto de línea, ni órdenes
            for malo in ('abcdefgh\nCONTROL_ENABLED=true', 'x', 'a b c d e f g h', '$(id)aaaaaaa'):
                self.assertEqual(s.valores_servicios({'tessie': malo, 'vin': malo, 'mapas': malo + '/x', 'tunel': malo}), ({}, {}), malo)
            self.assertEqual(s.valores_servicios(None), ({}, {}))
            _, f = s.valores_servicios({'nombre': 'Núria', 'personas': "Pau, Joan-Pere, Núria"})
            self.assertEqual({r: json.loads(x) for r, x in f.items()}, {s.CASA: {'conductor': 'Núria', 'personas': ['Núria', 'Pau', 'Joan-Pere']}})
            self.assertEqual(s.valores_servicios({'nombre': 'x\ny', 'personas': 'Ana'}), ({}, {}))
            resp = mock.MagicMock(); resp.__enter__.return_value.read.return_value = json.dumps({'display_name': 'Halcón', 'vehicle_config': {'car_type': 'models', 'trim_badging': 'p85'}}).encode()
            pide = {'nombre': 'Ana', 'zona_casa': 'madrid', 'tessie': 'clave-larga-1', 'vin': '5YJSA1E26HF000337'}
            with mock.patch.object(s.urllib.request, 'urlopen', return_value=resp) as u:
                casa = json.loads(s.valores_servicios(pide)[1][s.CASA])
            self.assertEqual(u.call_args.args[0].full_url, 'https://api.tessie.com/5YJSA1E26HF000337/state?use_cache=true')
            self.assertEqual(casa['coche'], {'nombre': 'Halcón', 'modelo': 'Model S', 'version': 'P85'})
            self.assertEqual((casa['zona']['iso'], casa['zona']['nombre']), (['ES-MD'], 'Madrid')); self.assertNotIn('clave', json.dumps(casa))
            with mock.patch.object(s.urllib.request, 'urlopen', side_effect=OSError('sin red')):
                self.assertNotIn('coche', json.loads(s.valores_servicios(pide)[1][s.CASA]))

    def test_volver_de_claude_al_cerebro_de_casa(self):
        s = cargar('grafico/servidor.py')
        with tempfile.TemporaryDirectory() as d:
            s.SERVER = d
            self.assertFalse(s.cerebro_claude())
            for texto, si in (('PREX_LLM_PROVIDER=claude   # nube\n', True), ('PREX_LLM_PROVIDER=lmstudio\n', False), ('#PREX_LLM_PROVIDER=claude\n', False)):
                open(d + '/.env', 'w').write(texto); self.assertEqual(s.cerebro_claude(), si, texto)
            for datos, queda in (({'claude': {'activo': False}}, 'lmstudio'), ({'claude': {'activo': True}}, 'claude'),
                                 ({}, 'claude'), ({'claude': {'activo': False}, 'kit': d}, 'claude')):
                open(d + '/.env', 'w').write('PREX_LLM_PROVIDER=claude\n')
                i = s.Instalacion()
                with mock.patch.object(i, '_ejecutar', return_value=0), mock.patch.object(s.subprocess, 'run'), mock.patch.object(s, '_cuantos_modulos', return_value=1):
                    i._todo({'papeles': ['prex'], 'idioma': 'es', **datos})
                self.assertIn(f'PREX_LLM_PROVIDER={queda}', open(d + '/.env').read(), datos)

    def test_copia_antes_de_desinstalar(self):
        """Los recuerdos van en la copia estén donde estén: server/data (lo normal) o PREX_DATA_DIR."""
        with tempfile.TemporaryDirectory() as d:
            p = d + '/Documents/KnightOS/prex/server'; os.makedirs(p + '/data'); os.makedirs(p + '/instance'); os.makedirs(d + '/mis datos')
            for f in (p + '/data/prex.sqlite3', p + '/instance/voces.json', d + '/mis datos/prex.sqlite3'):
                open(f, 'w').write('x')
            open(p + '/.env', 'w').write(f'PREX_DATA_DIR="{d}/mis datos"  # aquí\n')
            subprocess.run(['bash', os.path.join(RAIZ, 'scripts/linux/copia-de-datos.sh')], check=True, env={**os.environ, 'HOME': d, 'KNIGHTOS_COPIA': d + '/c.tgz', 'DBUS_SESSION_BUS_ADDRESS': 'x', 'XDG_RUNTIME_DIR': d})
            dentro = subprocess.run(['tar', '-tzf', d + '/c.tgz'], capture_output=True, text=True).stdout
            for f in ('prex/server/data/prex.sqlite3', 'prex/server/instance/voces.json', 'mis datos/prex.sqlite3', 'prex/server/.env'):
                self.assertIn(f, dentro)
            # relativa (desde server, como hace run.py) y hermana de «data»
            for valor in ('recuerdos', 'data-extra', '../../mios'):
                c = os.path.normpath(os.path.join(p, valor)); os.makedirs(c, exist_ok=True); open(c + '/unico.txt', 'w').write('x')
                open(p + '/.env', 'w').write(f'PREX_DATA_DIR={valor}\n')
                subprocess.run(['bash', R('scripts/linux/copia-de-datos.sh')], check=True, env={**os.environ, 'HOME': d, 'KNIGHTOS_COPIA': d + '/c.tgz', 'DBUS_SESSION_BUS_ADDRESS': 'x', 'XDG_RUNTIME_DIR': d})
                self.assertIn(os.path.relpath(c, d) + '/unico.txt', subprocess.run(['tar', '-tzf', d + '/c.tgz'], capture_output=True, text=True).stdout, valor)

    def test_permiso_del_volante_no_se_copia(self):
        for f in ('scripts/hacer-kit-privado.sh', 'pasos/120-p30.sh'):
            self.assertRegex(leer(f), r'rm -f "\$\w+(/p30/flowpilot)?/nap-conducir"')

    def test_kit_privado(self):
        """Lo personal gana a lo de fábrica y queda en git; las llaves provisionales dejan su sitio; lo demás no se pisa."""
        with tempfile.TemporaryDirectory() as d:
            def pon(r, t): os.makedirs(os.path.dirname(f'{d}/{r}'), exist_ok=True); open(f'{d}/{r}', 'w').write(t)
            lee = lambda r: open(f'{d}/h/{r}').read()
            srv, pb = 'Documents/KnightOS/prex/server', 'Documents/KnightOS/prexpilot-build'
            pon(f'h/{srv}/a.txt', 'de fábrica'); pon(f'h/{srv}/.env', 'mío'); pon(f'h/{pb}/prexpilot.keystore', 'nueva'); pon(f'h/{pb}/prexpilot.keystore.provisional', ''); pon('h/.config/prexpilot/firma.pass', 'nueva')
            git = ['git', '-C', f'{d}/h/{srv}', '-c', 'user.name=x', '-c', 'user.email=x@x']
            for o in (['init', '-q'], ['add', 'a.txt'], ['commit', '-qm', 'x']): subprocess.run(git + o, check=True)
            pon(f'k/home/{srv}/.env', 'kit'); pon(f'k/home/{pb}/prexpilot.keystore', 'siempre'); pon('k/home/.config/prexpilot/firma.pass', 'siempre'); pon(f'k/superponer/{srv}/a.txt', 'de casa')
            subprocess.run('find . -type f ! -name SHA256SUMS -exec sha256sum {} + > SHA256SUMS', shell=True, cwd=d + '/k', check=True)
            r = subprocess.run(['bash', '-c', 'set -euo pipefail; AQUI=$1; HOME=$2/h; KIT=$2/k; C=$HOME/Documents/KnightOS; SERVER=$C/prex/server; APP=/no; NAP=/no; MAQ=$HOME/.config/m; FORZAR=false; quiere() { :; }; paso() { :; }; di() { echo "$1"; }; guardar_idioma() { :; }; . $1/pasos/040-privado.sh', '-', RAIZ, d], capture_output=True, text=True)
            self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertEqual([lee(f'{srv}/a.txt'), lee(f'{srv}/.env'), lee(f'{pb}/prexpilot.keystore'), lee('.config/prexpilot/firma.pass')], ['de casa', 'mío', 'siempre', 'siempre'])
            self.assertFalse(os.path.exists(f'{d}/h/{pb}/prexpilot.keystore.provisional'))
            self.assertEqual(subprocess.run(git + ['status', '--porcelain', '-uno'], capture_output=True, text=True).stdout, '')

    def test_licencias_de_android_sin_internet(self):
        m = cargar('lib/licencias_android.py')
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(d + '/a'); open(d + '/a/package.xml', 'w').write('<r><license id="android-sdk-license" type="text"> Texto \n</license></r>')
            h = hashlib.sha1(b'Texto').hexdigest(); os.makedirs(d + '/licenses'); open(d + '/licenses/android-sdk-license', 'w').write('\nvieja')
            with mock.patch.object(m.sys, 'argv', ['x', d, '--aceptar']):
                self.assertEqual(m.main(), 0)
            self.assertEqual(open(d + '/licenses/android-sdk-license').read().split(), ['vieja', h])

    def test_mapas(self):
        m = cargar('lib/mapas.py'); z = json.loads(leer('conf/zonas.json'))
        self.assertEqual(len(m.cuales(z, 'cataluna,andorra', {}, '')), 2)
        self.assertEqual(m.cuales(z, 'cataluna,inventada', {}, 'x'), []); self.assertEqual(m.cuales(z, 'otro', {}, ''), [])
        self.assertEqual(m.cuales(z, '', {'zona': {'mapa': 'a.osm.pbf'}}, 'b.osm.pbf\n'), ['a.osm.pbf'])
        self.assertEqual(m.cuales(z, '', {'zona': None}, 'b.osm.pbf\nc.osm.pbf\n'), ['b.osm.pbf', 'c.osm.pbf'])
        nombres = [os.path.basename(x['mapa']) for p in z['paises'] for x in p['zonas'] if x.get('mapa')]
        self.assertEqual(len(nombres), len(set(nombres)))   # se bajan a la misma carpeta
        for x in (x['mapa'] for p in z['paises'] for x in p['zonas'] if x.get('mapa')):
            self.assertRegex(x, r'^[a-z0-9/-]+-latest\.osm\.pbf$')   # lo que admite «knightos-mapas zona»

    @unittest.skipUnless(importlib.util.find_spec('PIL'), 'hace falta Pillow')
    def test_fondo(self):
        f = cargar('lib/fondo.py')
        from PIL import Image
        with tempfile.TemporaryDirectory() as d:
            Image.new('RGB', (4000, 1000), (200, 0, 0)).save(d + '/mia.png'); antes = open(d + '/mia.png', 'rb').read()
            for origen in (d + '/mia.png', 'negro'):
                f.guardar(origen, d + '/x/e.jpg', d + '/y/p.webp')
                with Image.open(d + '/y/p.webp') as p, Image.open(d + '/x/e.jpg') as e:
                    self.assertEqual(p.width, p.height); self.assertLessEqual(max(e.size), 3840)
            self.assertEqual(open(d + '/mia.png', 'rb').read(), antes)
            open(d + '/no.jpg', 'w').write('texto')
            with mock.patch.object(f.sys, 'argv', ['x', d + '/x/e.jpg', d + '/y/p.webp', d + '/no.jpg']), mock.patch('builtins.print'):
                self.assertEqual(f.main(), 1)

    def test_los_fondos_que_se_ofrecen_existen(self):
        s = next(x for x in json.loads(leer('conf/servicios.json'))['servicios'] if x['id'] == 'fondo')
        servidor, enteros = leer('grafico/servidor.py'), leer('lib/fondo.py')
        for o in s['opciones']:
            v = o['valor']
            if v in ('', 'negro', 'propio'):
                continue
            self.assertRegex(v, '^(?:' + s['patron'] + ')$'); self.assertIn(f"'{v}'", servidor)
            self.assertTrue(os.path.isfile(R(f'paquetes/fondos/knightcorp-{v}.jpg')), v)
        for n in re.findall(r"'(knightcorp-[a-z-]+\.jpg)'", enteros):
            self.assertTrue(os.path.isfile(R('paquetes/fondos/' + n)), n)

    def test_controles_del_coche(self):
        """Los grupos que ofrece el asistente son los que PREX conoce, y ninguno abre las puertas."""
        op = next(x for x in json.loads(leer('conf/servicios.json'))['servicios'] if x['id'] == 'controles')['opciones']
        self.assertEqual(op[0]['valor'], '')   # de entrada, no toca nada
        ruta = R('../server/app/prex_commands.py')
        if os.path.exists(ruta):
            conocidos = set(re.findall(r'"([a-z_]+)": \{"', open(ruta).read()))
            for o in op[1:]:
                self.assertLessEqual(set(o['valor'].split(',')), conocidos)

    def test_las_variables_existen_en_el_servidor(self):
        env = R('../server/.env.example')
        if os.path.exists(env):
            t = open(env).read()
            for x in json.loads(leer('conf/servicios.json'))['servicios']:
                if 'casa' in x or 'accion' in x:
                    continue
                for v in [x['var']] if 'var' in x else [m.split(':')[0] for m in x.get('mapas', [])]:
                    self.assertIn(v + '=', t)

    def test_zonas(self):
        ids = []
        for p in json.loads(leer('conf/zonas.json'))['paises']:
            for z in p['zonas']:
                ids.append(z['id']); self.assertTrue(z['nombre']['es'] and z['nombre']['en'])
                self.assertTrue(z['id'] == 'otro' or (z['mapa'].endswith('-latest.osm.pbf') and z['iso'] and len(z['pais']) == 2), z)
        self.assertEqual(len(ids), len(set(ids)))

    def test_moviles(self):
        s = cargar('grafico/servidor.py')
        with mock.patch.object(s, '_cmd', return_value='List of devices attached\nAAA111 device usb:1 product:x model:VOG_L29 device:y\nBBB offline\nCCC unauthorized usb:2\n'):
            self.assertEqual(s.moviles(), [{'serie': 'AAA111', 'modelo': 'VOG L29'}])

    def test_nada_personal_en_lo_que_se_ve(self):
        for f in ('conf/modulos.json', 'conf/servicios.json', 'grafico/index.html', 'conf/idiomas/en.tsv'):
            self.assertNotRegex(leer(f), r'(?i)d[ií]a a d[ií]a|everyday phone|knightcorp\.fyi|100\.\d+\.\d+\.\d+|test P30|P30 de pruebas', f)

    def test_en_windows_abre_el_navegador_desde_el_menu(self):
        """Desde el menú Inicio no hay PATH de Windows ni WSL_INTEROP: antes no se abría nada y no se decía nada."""
        import socket, sys
        sys.path.insert(0, os.path.join(RAIZ, 'lib')); import navegador as n
        d = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, d, True); vivo = socket.socket(socket.AF_UNIX); vivo.bind(d + '/1_interop'); vivo.listen(); self.addCleanup(vivo.close)
        muerto = socket.socket(socket.AF_UNIX); muerto.bind(d + '/9_interop'); muerto.close(); hecho = []
        def corre(orden, **k):
            hecho.append((orden, k['env'].get('WSL_INTEROP')))
            if orden[0] != '/init': raise OSError(8, 'Exec format error')
            return mock.Mock(returncode=0)
        busca = lambda q: ['/mnt/c/Windows/System32/rundll32.exe'] if 'rundll32' in q else [d + '/1_interop', d + '/9_interop']
        with mock.patch.dict(os.environ, {'WSL_INTEROP': ''}), mock.patch.object(n.glob, 'glob', side_effect=busca), mock.patch.object(n.subprocess, 'run', side_effect=corre):
            self.assertTrue(n.abrir_en_windows('http://127.0.0.1:5/?t=x'))
        self.assertEqual(hecho[-1][0][-1], 'http://localhost:5/?t=x'); self.assertEqual({x[1] for x in hecho}, {d + '/1_interop'})      # el hilo que contesta, no el muerto
        with mock.patch.object(n, 'en_wsl', return_value=True), mock.patch.object(n, 'abrir_en_windows', return_value=False), mock.patch('builtins.print') as p:
            n.abrir_navegador('http://127.0.0.1:5/'); self.assertIn('http://localhost:5/', p.call_args[0][0])      # si no puede, al menos enseña la dirección

    def test_en_windows_el_movil_va_por_el_adb_de_windows(self):
        import sys; sys.path.insert(0, os.path.join(RAIZ, 'lib')); import adb_windows as a
        with mock.patch.object(a, 'ruta', side_effect=lambda p: 'W:' + p):
            for dentro, fuera in ((['devices', '-l'], ['devices', '-l']), (['-s', 'X', 'shell', 'cat /sdcard/a'], ['-s', 'X', 'shell', 'cat /sdcard/a']), (['-s', 'X', 'install', '-r', '/a.apk'], ['-s', 'X', 'install', '-r', 'W:/a.apk']),
                                  (['-s', 'X', 'push', '--sync', '/m/.', '/sdcard/m/'], ['-s', 'X', 'push', '--sync', 'W:/m/.', '/sdcard/m/']), (['pull', '/sdcard/x', '/y'], ['pull', '/sdcard/x', 'W:/y']), (['pull', '/sdcard/x'], ['pull', '/sdcard/x']), ([], []), (['-s', 'X'], ['-s', 'X'])):
                self.assertEqual(a.traducir(dentro), fuera)
        with mock.patch.object(a.subprocess, 'run', return_value=mock.Mock(stdout='\\\\wsl.localhost\\K\\m\n')): self.assertEqual(a.ruta('/m/.'), '\\\\wsl.localhost\\K\\m\\.')

    def test_la_copia_antes_de_desinstalar(self):
        h = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, h, True); g = os.path.join(RAIZ, 'scripts/linux/copia-de-datos.sh'); c = h + '/mi copia.tgz'; e = {'HOME': h, 'PATH': '/usr/bin:/bin', 'KNIGHTOS_COPIA': c}
        self.assertEqual(subprocess.run(['bash', g], env=e).returncode, 3); self.assertFalse(os.path.exists(c))
        d = h + '/Documents/KnightOS/prex/server-data'; os.makedirs(d); open(d + '/prex.sqlite3', 'w').write('recuerdos'); os.makedirs(h + '/.lmstudio'); open(h + '/.lmstudio/enorme', 'w').write('x')
        self.assertEqual(subprocess.run(['bash', g], env=e, capture_output=True).returncode, 0); l = subprocess.run(['tar', '-tzf', c], capture_output=True, text=True).stdout
        self.assertIn('server-data/prex.sqlite3', l); self.assertNotIn('lmstudio', l)
        self.assertNotEqual(subprocess.run(['bash', g], env={**e, 'KNIGHTOS_COPIA': h + '/no/existe.tgz'}, capture_output=True).returncode, 0)      # si falla, Windows no borra nada

    def test_desinstalar_no_toca_un_equipo_sin_paquetes(self):
        with tempfile.TemporaryDirectory() as d:
            for n in ('sudo', 'systemctl', 'unlink'): open(f'{d}/{n}', 'w').write(f'#!/bin/sh\necho {n} >> {d}/hecho\n'); os.chmod(f'{d}/{n}', 0o755)
            open(d + '/dpkg', 'w').write('#!/bin/sh\nexit 1\n'); os.chmod(d + '/dpkg', 0o755)
            r = subprocess.run(['bash', os.path.join(RAIZ, 'paquetes/knightos-desinstalar')], env={'PATH': d + ':/usr/bin:/bin', 'HOME': d}, input='s\n', capture_output=True, text=True); self.assertEqual(r.returncode, 1); self.assertFalse(os.path.exists(d + '/hecho'))
        self.assertNotRegex(open(os.path.join(RAIZ, 'paquetes/knightos-desinstalar')).read(), r'\brm\b')

    def test_windows_no_se_corta_por_un_aviso(self):
        for otro in ('desinstalar-windows.ps1',): self.assertEqual(open(os.path.join(RAIZ, 'windows', otro), 'rb').read(3), b'\xef\xbb\xbf')
        s = open(os.path.join(RAIZ, 'windows/instalar-windows.ps1'), encoding='utf-8-sig').read(); codigo = [l for l in s.split('#>', 1)[1].splitlines() if not l.strip().startswith('#')]
        for l in codigo:
            fuera = re.sub(r'"[^"]*"', '', l)
            if re.search(r'(2>|\*>)', fuera): self.assertIn('& $b 2>&1', l)      # solo dentro de Nativo
            if 'enable-linger' in l and 'wsl.exe' in l: self.assertIn('-u root', l)
        self.assertEqual(s.count("@'"), s.count("\n'@")); self.assertEqual(open(os.path.join(RAIZ, 'windows/instalar-windows.ps1'), 'rb').read(3), b'\xef\xbb\xbf')      # sin la marca, PowerShell 5 lee mal los acentos
        self.assertIn('ConditionUser=!root', open(os.path.join(RAIZ, 'paquetes/knightos-nodo.service')).read())

    def test_el_panel_dice_por_que_no_se_abre(self):
        import http.server
        class N(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a): pass
            def do_GET(self): self.send_response(200 if self.path.endswith('t=buena') else 403); self.end_headers()
        srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), N); threading.Thread(target=srv.serve_forever, daemon=True).start(); self.addCleanup(srv.shutdown)
        g = open(os.path.join(RAIZ, 'paquetes/knightos-panel')).read(); py = g.split("<<'P'\n", 1)[1].rsplit('P\n', 1)[0].replace('127.0.0.1:17600', f'127.0.0.1:{srv.server_address[1]}').replace('/opt/knightos/instalador', RAIZ).replace('time.sleep(20)', 'None').replace('from navegador import abrir_navegador', 'abrir_navegador = lambda u: print("ABRE")')
        d = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, d, True)
        for c, rc, dice in (('buena', 0, 'ABRE'), ('otra', 1, 'otro usuario')):
            open(d + '/c', 'w').write(c + '\n'); r = subprocess.run(['python3', '-I', '-', d + '/c'], input=py, capture_output=True, text=True); self.assertEqual(r.returncode, rc, r.stderr); self.assertIn(dice, r.stdout)

    def test_en_windows_cuenta_el_disco_de_verdad(self):
        s = cargar('grafico/servidor.py')
        U = lambda n: mock.Mock(free=n)
        with tempfile.TemporaryDirectory() as d, mock.patch.object(s.shutil, 'disk_usage', side_effect=lambda r: U(30 if r == '/mnt/d' else 900)), \
                mock.patch.object(s.os.path, 'ismount', side_effect=lambda r: r == '/mnt/d'):
            m = os.path.join(d, 'marca'); self.assertEqual(s.disco_libre(m), 900)
            for x, n in (('/mnt/d', 30), ('/mnt/z', 900)):
                open(m, 'w').write(x + '\n'); self.assertEqual(s.disco_libre(m), n)


if __name__ == '__main__':
    unittest.main()
