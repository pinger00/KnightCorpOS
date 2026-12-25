"""Actualizar un equipo ya instalado: lo de la persona se queda, y si la versión nueva no va, vuelve la de antes."""
import os
import signal
import subprocess
import tempfile
import time
import unittest

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRV = 'Documents/KnightOS/prex/server'
DATOS = 'Documents/KnightOS/prex/server-data'
YO = dict(os.environ, GIT_CONFIG_GLOBAL='/dev/null', GIT_AUTHOR_NAME='K', GIT_AUTHOR_EMAIL='knightos@localhost', GIT_COMMITTER_NAME='K', GIT_COMMITTER_EMAIL='knightos@localhost')

GUION = r'''set -euo pipefail
AQUI=$1; HOME=$2; export HOME; IDIOMA=es; REPOS_DESDE=$2/usb; GH_USUARIO=; REPOS_FORJA=false; export KNIGHTOS_ESPERA=3 KNIGHTOS_REPOSO=0
C=$HOME/Documents/KnightOS; SERVER=$C/prex/server; APP=$C/prex/app; NAP=$C/nap; AVISOS=()
. "$AQUI/lib/idioma.sh"; . "$AQUI/lib/actualizar.sh"
quiere() { case $1 in repos|servidor|servicios) :;; *) false;; esac; }; paso() { echo "== $1"; }; aviso() { echo "! $(t "$1")"; }
sleep() { :; }
curl() { [ -f "$HOME/vivo" ] && ! grep -q ROTA "$SERVER/app.py"; }
systemctl() { shift; case $1 in is-active) [ "$3" = prex ] && [ -f "$HOME/vivo" ];; stop) [ "$2" != prex ] || rm -f "$HOME/vivo"; echo "stop $2" >> "$HOME/orden";;
  start) [ "$2" != prex ] || : > "$HOME/vivo"; echo "start $2" >> "$HOME/orden";; is-failed) false;; show) echo 0;; *) :;; esac; }
. "$AQUI/pasos/030-repos.sh"
'''
SERVIDOR = r'''
if [ -d "$SERVER/.venv.antes" ]; then mkdir -p "$SERVER/.venv/bin"; cp "$SERVER/requirements-lock.txt" "$SERVER/.venv/version"; : > "$SERVER/.venv/bin/python"; chmod 755 "$SERVER/.venv/bin/python"; fi
if $ACTUALIZANDO; then echo migrada > "$C/prex/server-data/prex.sqlite3"; echo x > "$C/prex/server-data/prex.sqlite3-wal"; echo 'B=2' >> "$SERVER/.env"; echo nueva > "$HOME/.config/systemd/user/prex.service"; fi
'''
FIN = '. "$AQUI/pasos/125-actualizar.sh"; echo FIN\n'


class Actualizar(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory(); self.addCleanup(t.cleanup); self.d = d = t.name
        self.v1 = {'app.py': 'uno\n' + 'x\n' * 20 + 'fin\n', 'viejo.txt': 'v', 'requirements-lock.txt': 'a==1\n', '.gitignore': '.env\n.venv*\n'}
        os.makedirs(d + '/usb'); self.version(self.v1, 1000)
        r = self.correr(GUION + 'echo FIN\n'); self.assertIn('FIN', r.stdout, r.stderr)
        self.pon(SRV + '/.env', 'PREX_PORT=1\n'); self.pon(DATOS + '/prex.sqlite3', 'recuerdos'); self.pon('.config/systemd/user/prex.service', 'vieja')
        self.pon(SRV + '/.venv/bin/python', ''); os.chmod(f'{d}/{SRV}/.venv/bin/python', 0o755); self.pon(SRV + '/.venv/version', 'a==1\n'); self.pon('vivo', '')

    def pon(self, r, t):
        os.makedirs(os.path.dirname(f'{self.d}/{r}'), exist_ok=True); open(f'{self.d}/{r}', 'w').write(t)

    def lee(self, r):
        return open(f'{self.d}/{r}').read() if os.path.exists(f'{self.d}/{r}') else None

    def git(self, *a, donde=None):
        return subprocess.run(['git', '-C', donde or f'{self.d}/{SRV}', *a], env=YO, capture_output=True, text=True, check=True).stdout.strip()

    def version(self, ficheros, fecha):
        """Como las del USB: un solo commit, sin historial."""
        with tempfile.TemporaryDirectory() as w:
            subprocess.run(['git', 'init', '-q', '-b', 'main', w], check=True, env=YO)
            for f, t in ficheros.items(): open(f'{w}/{f}', 'w').write(t)
            self.git('add', '-A', '-f', donde=w)
            subprocess.run(['git', '-C', w, 'commit', '-qm', 'Servidor'], check=True, env=dict(YO, GIT_COMMITTER_DATE=f'@{fecha} +0000', GIT_AUTHOR_DATE=f'@{fecha} +0000'))
            self.git('bundle', 'create', '-q', self.d + '/usb/knightos-server.bundle', 'main', donde=w)

    def nueva(self, **cambios):
        v = dict(self.v1, **{'app.py': self.v1['app.py'].replace('uno', 'dos'), 'nuevo.txt': 'n', 'requirements-lock.txt': 'a==2\n'}); del v['viejo.txt']
        v.update(cambios.get('mas', {})); self.version(v, cambios.get('fecha', 2000))

    def correr(self, guion):
        return subprocess.run(['bash', '-c', guion, '-', RAIZ, self.d], capture_output=True, text=True, env=YO, stdin=subprocess.DEVNULL)

    def todo(self):
        return self.correr(GUION + SERVIDOR + FIN)

    def como_estaba(self, app=None):
        self.assertEqual(self.lee(SRV + '/app.py'), app or self.v1['app.py']); self.assertEqual(self.lee(SRV + '/viejo.txt'), 'v'); self.assertIsNone(self.lee(SRV + '/nuevo.txt'))
        self.assertEqual(self.lee(DATOS + '/prex.sqlite3'), 'recuerdos'); self.assertIsNone(self.lee(DATOS + '/prex.sqlite3-wal'))
        self.assertEqual(self.lee(SRV + '/.env'), 'PREX_PORT=1\n'); self.assertEqual(self.lee('.config/systemd/user/prex.service'), 'vieja')
        self.assertEqual(self.lee(SRV + '/.venv/version'), 'a==1\n'); self.assertFalse(os.path.exists(f'{self.d}/{SRV}/.venv.antes'))
        self.assertIsNotNone(self.lee('vivo')); self.assertFalse(os.path.exists(self.d + '/.local/state/knightos/actualizando'))

    def test_pone_la_nueva_y_guarda_copia(self):
        self.nueva(); r = self.todo(); self.assertEqual(r.returncode, 0, r.stdout + r.stderr); self.assertIn('responde con la versión nueva', r.stdout)
        self.assertTrue(self.lee(SRV + '/app.py').startswith('dos')); self.assertEqual(self.lee(SRV + '/nuevo.txt'), 'n'); self.assertIsNone(self.lee(SRV + '/viejo.txt'))
        self.assertEqual(self.lee(SRV + '/.venv/version'), 'a==2\n'); self.assertFalse(os.path.exists(f'{self.d}/{SRV}/.venv.antes'))
        antes = self.d + '/.local/share/knightos/antes-de-actualizar'; self.assertEqual(os.stat(antes).st_mode & 0o777, 0o700)
        n = next(l.split('\t')[0] for l in open(antes + '/rutas') if l.rstrip().endswith('server-data')); self.assertEqual(open(f'{antes}/datos/{n}/prex.sqlite3').read(), 'recuerdos')
        r = self.todo(); self.assertIn('al día: knightos-server', r.stdout); self.assertEqual(self.lee('orden').count('stop prex'), 1)   # otra vez: ni se para
        self.nueva(mas={'nuevo.txt': 'n3'}, fecha=3000); r = self.todo(); self.assertEqual((r.returncode, self.lee(SRV + '/nuevo.txt')), (0, 'n3'), r.stdout)

    def test_librerias_iguales_no_se_rehacen(self):
        self.nueva(mas={'requirements-lock.txt': 'a==1\n'}); self.pon(SRV + '/.venv/mia', 'x'); r = self.todo()
        self.assertEqual((r.returncode, self.lee(SRV + '/.venv/mia')), (0, 'x'), r.stdout)

    def test_los_cambios_propios_se_juntan(self):
        self.pon(SRV + '/app.py', self.v1['app.py'].replace('fin', 'mi final')); self.git('commit', '-qam', 'mío'); self.pon(SRV + '/viejo2.txt', 'suelto sin apuntar'); self.pon(SRV + '/.gitignore', '.env\n.venv*\nmio\n')
        self.nueva(); r = self.todo(); self.assertEqual(r.returncode, 0, r.stdout + r.stderr); a = self.lee(SRV + '/app.py')
        self.assertTrue(a.startswith('dos') and 'mi final' in a); self.assertIn('mio', self.lee(SRV + '/.gitignore')); self.assertEqual(self.lee(SRV + '/viejo2.txt'), 'suelto sin apuntar')
        self.assertEqual(self.git('worktree', 'list').count('\n'), 0)
        self.nueva(mas={'nuevo.txt': 'n3'}, fecha=3000); r = self.todo(); self.assertIn('mi final', self.lee(SRV + '/app.py')); self.assertEqual(self.lee(SRV + '/nuevo.txt'), 'n3')

    def test_si_chocan_no_se_toca_nada(self):
        mio = self.v1['app.py'].replace('uno', 'mi uno'); self.pon(SRV + '/app.py', mio); self.nueva(); r = self.todo()
        self.assertEqual(r.returncode, 0, r.stderr); self.assertIn('chocan con la versión nueva en app.py', r.stdout); self.como_estaba(mio); self.assertIsNone(self.lee('orden'))

    def test_codigo_propio_y_version_mas_vieja(self):
        self.nueva(fecha=500); r = self.todo(); self.assertIn('la instalada es más nueva', r.stdout); self.como_estaba()
        subprocess.run(['rm', '-rf', f'{self.d}/{SRV}/.git'], check=True); self.git('init', '-q')
        self.git('-c', 'user.email=yo@casa', 'add', '-A'); subprocess.run(['git', '-C', f'{self.d}/{SRV}', 'commit', '-qm', 'mío'], check=True, env=dict(YO, GIT_COMMITTER_EMAIL='yo@casa'))
        refs = self.git('for-each-ref'); self.nueva(fecha=9000); r = self.todo(); self.assertIn('código propio: no se toca', r.stdout); self.como_estaba(); self.assertEqual(self.git('for-each-ref'), refs)

    def test_un_fichero_suyo_donde_va_uno_nuevo(self):
        self.pon(SRV + '/nuevo.txt', 'mío'); self.nueva(); r = self.todo(); self.assertNotEqual(r.returncode, 0)
        self.assertEqual(self.lee(SRV + '/nuevo.txt'), 'mío'); os.unlink(f'{self.d}/{SRV}/nuevo.txt'); self.como_estaba()

    def test_si_no_arranca_vuelve_la_de_antes(self):
        self.nueva(mas={'app.py': 'ROTA'}); r = self.todo(); self.assertNotEqual(r.returncode, 0); self.assertNotIn('FIN', r.stdout)
        self.assertIn('no arranca aquí', r.stdout); self.assertIn('PREX sigue con la versión de antes', r.stdout); self.como_estaba()
        self.nueva(fecha=3000); r = self.todo(); self.assertEqual(r.returncode, 0, r.stdout); self.assertTrue(self.lee(SRV + '/app.py').startswith('dos'))   # y luego admite la buena

    def test_si_ya_estaba_mal_se_queda_la_nueva(self):
        self.pon(SRV + '/app.py', 'ROTA'); self.git('commit', '-qam', 'x'); self.git('update-ref', 'refs/knightos/base', 'HEAD'); self.nueva(mas={'app.py': 'ROTA otra vez'}, fecha=int(time.time()) + 99)
        r = self.todo(); self.assertEqual(r.returncode, 0, r.stdout); self.assertIn('sigue sin responder', r.stdout); self.assertEqual(self.lee(SRV + '/app.py'), 'ROTA otra vez')

    def test_un_fallo_o_cancelar_a_medias_lo_deshace(self):
        self.nueva()
        for corte in ('false\n', 'exit 0\n', 'kill -TERM $$\n'):
            r = self.correr(GUION + SERVIDOR + corte + FIN); self.assertNotEqual(r.returncode, 0, corte); self.como_estaba()

    def test_apagon(self):
        self.nueva()
        r = self.correr(GUION + SERVIDOR + 'kill -KILL $$\n'); self.assertEqual(r.returncode, -signal.SIGKILL); self.assertTrue(self.lee(SRV + '/app.py').startswith('dos'))
        r = self.correr(GUION.replace('REPOS_DESDE=$2/usb', 'REPOS_DESDE=') + FIN); self.assertIn('se quedó a medias', r.stdout); self.assertIn('FIN', r.stdout, r.stderr); self.como_estaba()

    def test_apagon_en_mitad_de_la_copia(self):
        self.nueva(); r = self.correr(GUION.replace('. "$AQUI/pasos/030-repos.sh"', 'sync() { kill -KILL $$; }; . "$AQUI/pasos/030-repos.sh"')); self.assertEqual(r.returncode, -signal.SIGKILL)
        self.correr(GUION.replace('REPOS_DESDE=$2/usb', 'REPOS_DESDE=')); self.como_estaba()

    def test_ficheros_nuestros_fuera_de_git(self):
        self.pon('n', 'uno'); g = GUION.split('. "$AQUI/pasos')[0] + 'poner_nuestro $2/n $2/x; cat $2/x\n'
        self.assertEqual(self.correr(g).stdout, 'uno'); self.pon('n', 'dos'); self.assertEqual(self.correr(g).stdout, 'dos')
        self.pon('x', 'mío'); self.pon('n', 'tres'); r = self.correr(g).stdout; self.assertIn('! no se cambia', r); self.assertTrue(r.endswith('mío'))

    def test_que_hay_instalado(self):
        g = GUION.split('. "$AQUI/pasos')[0] + 'lo_instalado\n'; self.assertEqual(self.correr(g).stdout.strip(), 'prex')
        r = subprocess.run([RAIZ + '/instalar-desde-cero.sh', '--idioma', 'es', '--plan', '--actualizar'], capture_output=True, text=True, stdin=subprocess.DEVNULL, env=dict(YO, HOME=self.d))
        self.assertIn('repos release servidor servicios comprobar |', r.stdout, r.stderr)
        with tempfile.TemporaryDirectory() as v:
            r = subprocess.run([RAIZ + '/instalar-desde-cero.sh', '--idioma', 'es', '--actualizar'], capture_output=True, text=True, stdin=subprocess.DEVNULL, env=dict(YO, HOME=v))
            self.assertEqual(r.returncode, 1); self.assertIn('nada instalado', r.stdout)


if __name__ == '__main__':
    unittest.main()
