"""Los guiones de Windows, ejecutados enteros sobre un Windows de mentira (tests/windows/simulado.ps1).

Hace falta PowerShell para Linux: PWSH=/ruta/pwsh python3 -m unittest tests.test_windows. Sin él, se saltan."""
import json, os, shutil, subprocess, tempfile, unittest

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); PWSH = os.environ.get('PWSH') or shutil.which('pwsh')


class SinPowerShell(unittest.TestCase):
    def test_variables_que_solo_cambian_en_mayusculas(self):
        """Para PowerShell $u y $U son la misma: una dirección guardada en $u borró el usuario de Linux."""
        import glob, re
        for f in glob.glob(os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'windows', '*.ps1')):
            formas = {}
            for v in re.findall(r'(?<![`\\])\$\{?(?:global:|script:|env:)?([A-Za-z_]\w*)', open(f, encoding='utf-8-sig').read()):
                formas.setdefault(v.lower(), set()).add(v)
            self.assertEqual([x for x in formas.values() if len(x) > 1], [], f)


@unittest.skipUnless(PWSH, 'hace falta PowerShell (PWSH)')
class Windows(unittest.TestCase):
    def corre(self, guion='instalar-windows.ps1', **caso):
        t = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, t, True); caso = {'gpu': True, 'virtual': True, 'respuestas': ['1'], 'parametros': {}, 'fallan': [], **caso}
        r = subprocess.run([PWSH, '-NoProfile', '-File', os.path.join(RAIZ, 'tests/windows/simulado.ps1'), os.path.join(RAIZ, 'windows', guion), json.dumps(caso)], capture_output=True, text=True, timeout=90,
                           env={**os.environ, 'SIM': t, 'HOME': t, 'POWERSHELL_TELEMETRY_OPTOUT': '1', 'DOTNET_SYSTEM_GLOBALIZATION_INVARIANT': '1', 'NO_COLOR': '1'})
        h = open(t + '/hecho.txt').read() if os.path.exists(t + '/hecho.txt') else ''; return r.returncode, r.stdout + r.stderr, h

    def test_gramatica(self):
        for f in os.listdir(os.path.join(RAIZ, 'windows')):
            if f.endswith('.ps1'):
                r = subprocess.run([PWSH, '-NoProfile', '-Command', f"$e=$null; [void][Management.Automation.Language.Parser]::ParseFile('{RAIZ}/windows/{f}', [ref]$null, [ref]$e); $e | % {{ \"$_\" }}"], capture_output=True, text=True, env={**os.environ, 'DOTNET_SYSTEM_GLOBALIZATION_INVARIANT': '1'}); self.assertEqual(r.stdout.strip(), '', f)

    def test_seguir_donde_se_quedo(self):
        """El caso real: KnightOS ya existe y el arranque automático daba «Access denied»."""
        rc, o, h = self.corre(existe=True); self.assertEqual(rc, 0, o); self.assertNotIn('CORTADO', o); self.assertNotIn('--import', h); self.assertNotIn('  ! ', o)
        for x in ('-u root loginctl enable-linger usuariouno', '/etc/knightos-adb', 'nvidia-smi', 'abre http://localhost:4321/?t=abc', 'Conocer mi coche.lnk', 'registro HKCU:', '/mnt/g/KnightOS-1.0/instalar.sh'): self.assertIn(x, h)
        self.assertLess(h.index('enable-linger'), h.index('knightos-instalar --sin-navegador'))

    def test_de_cero_en_el_disco_elegido(self):
        rc, o, h = self.corre(respuestas=['1', 'd']); self.assertEqual(rc, 0, o); self.assertIn(r'--import KnightOS D:\KnightOS\KnightOS', h); self.assertIn('211 GB', o)

    def test_wsl_antiguo(self):
        rc, o, h = self.corre(wsl='viejo', salida=3010, respuestas=['1', 'n']); self.assertEqual(rc, 0, o); self.assertIn('-Verb RunAs', h); self.assertIn('RunOnce', h); self.assertNotIn('--import', h); self.assertNotIn('REINICIA', h); self.assertIn('reiniciar', o)
        rc, o, h = self.corre(wsl='viejo', salida=3010, respuestas=['1', 's']); self.assertIn('REINICIA', h)
        rc, o, h = self.corre(wsl='viejo', permiso='no'); self.assertEqual(rc, 9); self.assertIn('Sin ese permiso', o); self.assertNotIn('--import', h)
        self.assertIn('BIOS', self.corre(wsl='viejo', salida=3010, virtual=False)[1])

    def test_nada_secundario_corta_la_instalacion(self):
        rc, o, h = self.corre(existe=True, gpu=True, tarea='no', zip=False, fallan=['enable-linger', 'nvidia-smi']); self.assertEqual(rc, 0, o); self.assertIn('knightos-instalar --sin-navegador', h); self.assertRegex(h, r'Startup.Knight OS\.lnk')
        for x in ('arrancando solo', 'Linux no: actualiza', 'móvil por USB no se verá'): self.assertIn(x, o)

    def test_modelos_para_el_lm_studio_de_windows(self):
        rc, o, h = self.corre(existe=True, lmstudio=True, respuestas=['1', 's']); self.assertEqual(rc, 0, o); self.assertIn('otros 7 GB', o); self.assertRegex(h, r'modelos-a-windows\.sh\n')
        self.assertNotRegex(self.corre(existe=True, lmstudio=True, respuestas=['1', ''])[2], r'modelos-a-windows\.sh\n'); self.assertNotIn('modelos-a-windows', self.corre(existe=True)[2])

    def test_copiar_los_modelos(self):
        h = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, h, True); o = h + '/.lmstudio/models/a/b'; os.makedirs(o); os.makedirs(h + '/win/.lmstudio'); d = h + '/win/.lmstudio/models'
        open(h + '/real', 'w').write('modelo'); os.symlink(h + '/real', o + '/m.gguf'); g = lambda *a: subprocess.run(['bash', os.path.join(RAIZ, 'scripts/linux/modelos-a-windows.sh'), *a], env={'HOME': h, 'PATH': '/usr/bin:/bin', 'MODELOS_WINDOWS': d}, capture_output=True, text=True)
        self.assertEqual(g('--cuanto').stdout, '1\n'); self.assertFalse(os.path.exists(d)); r = g(); self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(open(d + '/a/b/m.gguf').read(), 'modelo'); self.assertFalse(os.path.islink(d + '/a/b/m.gguf')); self.assertEqual(os.listdir(d + '/a/b'), ['m.gguf']); self.assertEqual(g('--cuanto').stdout, '0\n')

    def test_sin_usb_lo_mismo_desde_github(self):
        rc, o, h = self.corre(internet=True, respuestas=['1', 'd']); self.assertEqual(rc, 0, o); self.assertNotIn('CORTADO', o); self.assertNotIn('  ! ', o)
        for x in ('--install -d Debian --name KnightOS --location D:\\KnightOS\\KnightOS --no-launch', 'releases/download/v1.0', './KnightOS.deb', 'sha256sum -c', 'platform-tools-latest-windows.zip', '/etc/knightos-adb', 'knightos-instalar --sin-navegador', 'abre http://localhost:4321'):
            self.assertIn(x, h)
        for x in ('git clone', '--papeles', '--import'): self.assertNotIn(x, h)
        for x in ('enable-linger usuariouno', '-u usuariouno bash -lc knightos-instalar --sin-navegador'): self.assertIn(x, h.replace(' -- ', ' '))   # algún PowerShell se come el «--» al llamar al wsl de mentira
        rc, o, h = self.corre(internet=True, existe=True, fallan=['--sin-navegador']); self.assertEqual(rc, 0, o); self.assertIn('falta elegir los módulos', o); self.assertNotIn('Terminado', o)
        rc, o, h = self.corre(internet=True, existe=True, red='no'); self.assertEqual(rc, 0, o); self.assertIn('móvil por USB no se verá', o); self.assertIn('knightos-instalar --sin-navegador', h)
        rc, o, h = self.corre(internet=True, existe=True, fallan=['KnightOS.deb']); self.assertEqual(rc, 9); self.assertNotIn('knightos-instalar --sin', h)
        rc, o, h = self.corre(internet=True, existe=True, parametros={'Papeles': 'prex'}); self.assertEqual(rc, 0, o); self.assertIn('git clone', h); self.assertIn('--papeles prex', h); self.assertNotIn('KnightOS.deb', h)

    def test_si_falla_la_base_se_dice(self):
        rc, o, h = self.corre(existe=True, fallan=['parte-administrador']); self.assertEqual(rc, 9); self.assertNotIn('knightos-instalar --sin', h)

    def test_otros_idiomas_y_sin_grafica(self):
        rc, o, h = self.corre(existe=True, gpu=False, respuestas=['2']); self.assertEqual(rc, 0, o); self.assertIn('No NVIDIA GPU', o)

    def test_desinstalar(self):
        q = lambda **k: self.corre('desinstalar-windows.ps1', **{'existe': True, **k})
        rc, o, h = q(respuestas=['', 'KnightOS']); self.assertEqual(rc, 0, o); self.assertLess(h.index('copia-de-datos'), h.index('--unregister KnightOS'))
        rc, o, h = q(respuestas=['n', 'KnightOS']); self.assertNotIn('copia-de-datos', h); self.assertIn('--unregister KnightOS', h)
        for k in ({'respuestas': ['', 'KnightOS'], 'fallan': ['copia-de-datos']}, {'respuestas': ['', 'no']}, {'respuestas': ['', 'knightos']}, {'respuestas': ['', '']}): self.assertNotIn('--unregister', q(**k)[2], k)


if __name__ == '__main__': unittest.main()
