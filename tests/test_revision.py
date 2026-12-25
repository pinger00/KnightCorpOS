"""Fallos encontrados al revisar todo el instalador, para que no vuelvan."""
import json, os, re, subprocess, sys, tempfile, threading, time, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer
from unittest import mock

RAIZ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path[:0] = [os.path.join(RAIZ, x) for x in ('grafico', 'conocer', 'lib', 'forja')]
import equipo, knightos_conocer as kc, navegador, servidor


class Avance(unittest.TestCase):
    def test_la_pagina_pide_el_avance_como_el_servidor_lo_espera(self):
        """«undefined %»: la dirección salía con dos «?» y el servidor contestaba «no autorizado»."""
        html = open(os.path.join(RAIZ, 'grafico/index.html'), encoding='utf-8').read()
        self.assertIn("r.includes('?') ? '&' : '?'", html); self.assertIn('if (!x.ok) throw', html)
        srv = ThreadingHTTPServer(('127.0.0.1', 0), servidor.Pagina); threading.Thread(target=srv.serve_forever, daemon=True).start()
        try:
            u = f'http://127.0.0.1:{srv.server_address[1]}/api/progreso?desde=0'
            self.assertIsInstance(json.load(urllib.request.urlopen(f'{u}&t={servidor.CLAVE}'))['porcentaje'], int)
            with self.assertRaises(urllib.error.HTTPError): urllib.request.urlopen(f'{u}?t={servidor.CLAVE}')
        finally: srv.shutdown(); srv.server_close()

    def test_no_retrocede_ni_pierde_lineas(self):
        i = servidor.Instalacion(); i.estado, i.total = 'instalando', 4
        for x in 'abc': i._linea('== ' + x)
        a = i.progreso(0)['porcentaje']; i.total = 40; self.assertEqual(i.progreso(0)['porcentaje'], a)
        i._linea('== In sospeso'); self.assertEqual(len(i.pasos), 3)
        i = servidor.Instalacion(); visto = []; n = 0
        for k in range(9000):
            i._linea(f'l{k}')
            if not k % 500: p = i.progreso(n); visto += p['lineas']; n = p['n']
        self.assertEqual(visto + i.progreso(n)['lineas'], [f'l{k}' for k in range(9000)])

    def test_cancelar_no_empieza_otro_modulo_ni_falla_con_lo_del_administrador(self):
        i = servidor.Instalacion(); hechos = []
        def corre(args, env): hechos.append(args[-1]); i.cancelar(); return 0
        i.estado = 'instalando'; i._ejecutar = corre; i.proc = mock.Mock(pid=1); i.proc.poll.return_value = None
        with mock.patch.object(servidor.os, 'killpg', side_effect=PermissionError), mock.patch.object(servidor, '_hay_repo_knightos', return_value=True), \
             mock.patch.object(servidor.os.path, 'exists', return_value=True), mock.patch.object(servidor, '_cuantos_modulos', return_value=3):
            i._todo({'papeles': ['llm', 'voz']})
        self.assertEqual((len(hechos), i.estado), (1, 'cancelada'))


class Grafica(unittest.TestCase):
    def mira(self, texto):
        with mock.patch.object(servidor, '_cmd', side_effect=lambda a, t=5: texto if a[0] == 'nvidia-smi' else ''): return servidor.info_equipo()['gpu']

    def test_controlador_roto_varias_y_sin_dato(self):
        self.assertIsNone(self.mira("NVIDIA-SMI has failed because it couldn't communicate with the NVIDIA driver. Make sure that the latest driver is installed, and running."))
        self.assertIsNone(self.mira('No devices were found')); self.assertIsNone(self.mira(''))
        self.assertEqual(self.mira('NVIDIA T400, 2048\nNVIDIA GeForce RTX 3060, 12288'), {'nombre': 'NVIDIA GeForce RTX 3060', 'memoria_gb': 12})
        self.assertEqual(self.mira('Rara, [N/A]'), {'nombre': 'Rara', 'memoria_gb': 0})


class Movil(unittest.TestCase):
    def test_sin_prexpilot_ni_opencl_se_lee_igual(self):
        """Una parte vacía desaparecía al separar, y se decía «no ha dado permiso»."""
        t = 'HUAWEI\nVOG-L29\n10\n29\narm64-v8a\nkirin980\n==\nMemTotal: 7900000 kB\n==\nfeature:android.hardware.usb.host\n==\n==\n/dev/x 100 1 90000000 1% /data\n==\n==\n==\nfin'
        with mock.patch.object(equipo, '_adb', return_value=t): m = equipo.movil('X')
        e = {d['id']: d['estado'] for d in m['datos']}
        self.assertEqual((m['prexpilot'], e['prexpilot'], e['grafica_movil'], e['espacio']), (False, 'falta', 'no', 'bien'))

    def test_sin_movil_la_instalacion_no_se_estropea(self):
        with tempfile.TemporaryDirectory() as d:
            os.mkdir(d + '/bin')
            with open(d + '/bin/adb', 'w') as f: f.write('#!/bin/sh\nexit 1\n')
            os.chmod(d + '/bin/adb', 0o755)
            for serie in ('', 'ABC1'):
                r = subprocess.run(['bash', os.path.join(RAIZ, 'instalar-desde-cero.sh'), '--idioma', 'es', '--modulos', 'p30'], capture_output=True, text=True,
                                   env={'HOME': d, 'PATH': d + '/bin:/usr/bin:/bin', 'KNIGHTOS_MOVIL': serie, 'USER': 'x'})
                self.assertEqual(r.returncode, 0, r.stdout + r.stderr); self.assertIn('! móvil:', re.sub(r'\x1b\[\d*m', '', r.stdout)); self.assertIn('Terminado', r.stdout)


class Conocer(unittest.TestCase):
    def test_lo_marcado_es_lo_que_cuenta(self):
        with mock.patch.object(kc, 'propuesta', return_value={'modelo': 's', 'ano': 2013}), \
             mock.patch.object(kc, 'leer', return_value={'respuestas': {'autopilot': 'no', 'crucero': 'si', 'pines': 'si', 'uso': 'piloto'}}):
            e = kc.estado({})
        self.assertEqual((e['coche']['veredicto'], e['pasos']['coche'], e['respuestas']['uso']), ('bien', 'bien', 'piloto'))

    def test_panda_en_windows(self):
        s = '1A2B3C4D5E6F7A8B9C0D1E2F'
        with mock.patch.object(equipo.glob, 'glob', return_value=['/mnt/c/x/powershell.exe']), mock.patch.object(navegador, 'en_wsl', return_value=True), \
             mock.patch.object(navegador, 'leer_windows', return_value=f'USB\\VID_BBAA&PID_DDCC\\{s}\nUSB\\VID_BBAA&PID_DDCC&MI_00\\7&1\nUSB\\VID_046D&PID_C52B\\5&2\n'):
            p = equipo.pandas()
        self.assertEqual([x['serie'] for x in p], [s.lower()]); self.assertEqual(p[0]['datos'][0]['porque'], 'desde_windows')

    def test_los_textos_que_usa_la_pagina_existen(self):
        html = open(os.path.join(RAIZ, 'conocer/conocer.html'), encoding='utf-8').read()
        usa = set(re.findall(r'data-t="(\w+)"', html)) | set(re.findall(r'\bt\("(\w+[a-z0-9])"\)', html)) | set(re.findall(r'"((?:toca|movil|pc|total)_\w+)"', html))
        for i in ('es', 'en'):
            d = json.load(open(os.path.join(RAIZ, f'conf/idiomas/{i}.json'), encoding='utf-8'))['conocer']; self.assertEqual(usa - set(d), set(), i)


if __name__ == '__main__': unittest.main()
