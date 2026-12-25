"""Instalar desde GitHub: la cuenta se deduce sola y la Release se baja sin iniciar sesión."""
import hashlib, os, re, runpy, subprocess, tempfile, unittest

AQUI = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def leer(f):
    with open(os.path.join(AQUI, f), encoding='utf-8') as h: return h.read()


class GitHub(unittest.TestCase):
    def cuenta(self, origen, conf='', antes=''):
        with tempfile.TemporaryDirectory() as d:
            os.mkdir(d + '/conf'); open(d + '/conf/github.conf', 'w').write('# nota\ncuenta=' + conf + '\n')
            if origen: subprocess.run(f'git init -q {d}; git -C {d} remote add origin {origen}', shell=True, check=True)
            lineas = [x for x in leer('instalar-desde-cero.sh').split('\n') if re.match(r'\[ -n "\$\{?GH_USUARIO', x)]
            self.assertEqual(len(lineas), 2)
            r = subprocess.run(['bash', '-c', 'set -euo pipefail; AQUI=$1; ' + antes + '\n' + '\n'.join(lineas) + '\necho "[$GH_USUARIO]"', '-', d],
                               capture_output=True, text=True, env={'PATH': os.environ['PATH'], 'HOME': d, 'GIT_CEILING_DIRECTORIES': os.path.dirname(d)})
            self.assertEqual(r.returncode, 0, r.stderr); return r.stdout.strip()

    def test_la_cuenta(self):
        self.assertEqual(self.cuenta('https://github.com/alguien/KnightCorpOS.git'), '[alguien]')
        self.assertEqual(self.cuenta('git@github.com:alguien/KnightCorpOS.git'), '[alguien]')
        self.assertEqual(self.cuenta('', 'otra'), '[otra]')
        self.assertEqual(self.cuenta('https://ejemplo.org/x/y.git', 'otra'), '[otra]')
        self.assertEqual(self.cuenta(''), '[]')
        self.assertEqual(self.cuenta('https://github.com/alguien/x.git', '', 'GH_USUARIO=mia'), '[mia]')

    def test_un_proyecto_con_una_rama_por_parte(self):
        """Cada parte sale de su rama de KnightCorpOS, baja solo esa y se queda como «main», también sobre una carpeta con cosas."""
        with tempfile.TemporaryDirectory() as d:
            nombres = [l.split()[0] for l in leer('conf/repos.conf').splitlines() if l.strip() and l[0] != '#']; self.assertEqual(len(nombres), 7)
            subprocess.run(['git', 'init', '-q', '--bare', '-b', 'main', d + '/hub'], check=True)
            for n in nombres:
                w = f'{d}/w/{n}'; os.makedirs(w); open(w + '/quien', 'w').write(n)
                subprocess.run(f'cd {w} && git init -q -b main . && git add . && git -c user.name=K -c user.email=knightos@localhost commit -qm {n} && git push -q {d}/hub main:' + ('main' if n == 'knightos-instalador' else n), shell=True, check=True)
            g = leer('pasos/030-repos.sh'); os.makedirs(d + '/casa/app/sdk')
            for n, r in [(n, n) for n in nombres] + [('knightos-app', 'app')]:
                s = subprocess.run(['bash', '-c', 'set -euo pipefail; HOME=$1; GH_USUARIO=x; REPOS_DESDE=; REPOS_URL=file://$2; gh() { return 1; }; di() { :; }; aviso() { echo "AVISO $1"; }\n'
                                    + g[:g.index('deshacer_a_medias')] + 'clonar "$3" "$4" main; git -C "$HOME/$4" branch -a --format="%(refname)"; cat "$HOME/$4/quien"', '-', d + '/casa', d + '/hub', n, r], capture_output=True, text=True)
                self.assertEqual(s.returncode, 0, s.stderr); ramas = [x for x in s.stdout.split('\n') if x.startswith('refs/')]
                self.assertEqual([x for x in ramas if x.startswith('refs/heads/')], ['refs/heads/main']); self.assertLessEqual(len(ramas), 3, ramas); self.assertTrue(s.stdout.endswith(n), s.stdout)
            self.assertTrue(os.path.isdir(d + '/casa/app/sdk'))

    def traer(self, estropear=False, cuenta='x', antes=None):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(d + '/r'); os.makedirs(d + '/casa'); os.makedirs(d + '/src/Documents'); open(d + '/src/Documents/a', 'w').write('hola' * 9000)
            subprocess.run(f'cd {d}/src && tar -cf - Documents | split -b 20000 -d -a 2 - {d}/r/mod.tar.part-; cd {d}/r && sha256sum *.part-* > SHA256SUMS', shell=True, check=True)
            if antes: os.makedirs(d + '/casa/.cache/knightos/bajando-mod'); subprocess.run(antes, shell=True, check=True, cwd=d + '/casa/.cache/knightos/bajando-mod', env={**os.environ, 'R': d + '/r'})
            if estropear: open(d + '/r/mod.tar.part-01', 'ab').write(b'x')
            g = leer('pasos/050-release.sh')
            r = subprocess.run(['bash', '-c', 'set -euo pipefail; HOME=$1; GH_USUARIO=$2; RELEASE_DIR=; RELEASE_TAG=v1; CADA=0.1; RELEASE_URL=file://$3; gh() { return 1; }; di() { eval "echo \\"$1\\""; }; aviso() { di "AVISO $1"; }\n'
                                + g[:g.index('if quiere release')] + 'traer_paquete mod && echo BIEN || echo MAL; find $HOME/.cache -type f', '-', d + '/casa', cuenta, d + '/r'], capture_output=True, text=True)
            f = d + '/casa/Documents/a'
            return r.stdout, os.path.isfile(f) and hashlib.md5(open(f, 'rb').read()).hexdigest() == hashlib.md5(b'hola' * 9000).hexdigest()

    def test_release_sin_sesion(self):
        salida, bien = self.traer(); self.assertIn('BIEN', salida); self.assertTrue(bien); self.assertTrue(salida.endswith('BIEN\n'), salida)

    def test_release_sigue_donde_se_quedo(self):
        for antes in ('head -c 7000 $R/mod.tar.part-00 > mod.tar.part-00', 'cp $R/mod.tar.part-00 .', 'head -c 30000 /dev/zero > mod.tar.part-00'):
            salida, bien = self.traer(antes=antes); self.assertTrue(bien, antes + salida); self.assertTrue(salida.endswith('BIEN\n'), salida)

    def test_release_estropeada_o_sin_cuenta(self):
        salida, bien = self.traer(estropear=True); self.assertIn('MAL', salida); self.assertFalse(bien)
        salida, bien = self.traer(cuenta=''); self.assertIn('no se pudo bajar mod', salida); self.assertFalse(bien)

    def test_archivo_para_la_ia_al_dia(self):
        """PARA-TU-IA.md y FOR-YOUR-AI.md salen de la portada, la guía y el manual: si cambian, se generan otra vez."""
        r = subprocess.run(['python3', '-I', 'docs/para-tu-ia.py', '--comprobar'], cwd=AQUI, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        for n in ('PARA-TU-IA.md', 'FOR-YOUR-AI.md'):
            t = leer('docs/' + n); self.assertNotRegex(t, r'\]\((?!https?:)', n); self.assertNotIn("![", t); self.assertNotIn("../", t.replace("...", ""))

    def test_enlaces_de_afiliado_solo_en_la_web(self):
        """Amazon solo los admite en una web: directos en GitHub; nada en el instalador, el USB ni el archivo para la IA."""
        prohibido = r'link\.amazon/|tag=[a-z]+-21|www\.amazon\.es'
        for f in ('README.md', 'README.en.md', 'docs/PARA-TU-IA.md', 'docs/FOR-YOUR-AI.md'): self.assertNotRegex(leer(f), prohibido, f)
        m = runpy.run_path(os.path.join(AQUI, 'docs/enlaces-amazon.py')); falso = 'https://link.' + 'amazon/B0'; fila = '| Pieza | [Amazon]({}) | Nota |'
        for lista, guias in m['LISTAS'].items():
            u = m['pagina'](lista, 'alguien'); limpio = m['AVISO'][lista][0].format(u) + '\n' + fila.format(u)
            web = m['poner'](limpio, lista, 'alguien', {'| Pieza': f'[Amazon: la nuestra]({falso})'})
            self.assertIn(falso, web); self.assertIn(m['AVISO'][lista][1], web); self.assertNotIn(u, web)
            self.assertEqual(m['quitar'](web, lista, 'alguien'), limpio)
            for g in guias:
                t = leer('docs/' + g); self.assertNotRegex(m['quitar'](t, lista, 'x'), prohibido, g)
                for x in t.split('\n'):
                    if x.startswith('|') and 'Amazon' in x: self.assertNotRegex(x, r'€|\$', g)   # precios, nunca junto a un enlace de Amazon


if __name__ == '__main__': unittest.main()
