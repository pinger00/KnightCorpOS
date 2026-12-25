"""Lo primero que corre dentro de la jaula de la Forja: abre los puentes y después el programa.

    dentro.py <programa> [argumentos]       abre los puentes que haya en /enchufes y lo ejecuta
    dentro.py --coche <argumentos>          consulta de solo lectura al coche (por /enchufes/coche.sock)
"""
import json, os, signal, socket, subprocess, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import puente
E = '/enchufes'

if sys.argv[1:2] == ['--coche']:
    try:
        s = puente.por_fichero(f'{E}/coche.sock')()
    except OSError:
        sys.exit('los datos del coche no están disponibles aquí')
    s.sendall(json.dumps(sys.argv[2:]).encode() + b'\n')
    r = json.loads(s.makefile().readline() or '{"rc": 1, "out": "", "err": "sin respuesta"}')
    sys.stdout.write(r['out']); sys.stderr.write(r['err']); sys.exit(r['rc'])

if os.path.exists(f'{E}/modelo.sock'): puente.abrir_puerto(1234, puente.por_fichero(f'{E}/modelo.sock'))
if os.path.exists(f'{E}/salida.sock'): puente.abrir_puerto(3128, puente.por_fichero(f'{E}/salida.sock'))
if os.environ.get('FORJA_WEB'):
    puente.abrir_fichero(f'{E}/web.sock', puente.por_puerto(4096))
if os.environ.get('FORJA_VUELTA'):
    puente.pasar_vuelta(f'{E}/vuelta.sock'); puente.apuntar_puertos(f'{E}/puertos', (1234, 3128, 4096))
if os.path.exists('/forja/clave'): os.environ['OPENCODE_PASSWORD'] = open('/forja/clave').read().strip()
p = subprocess.Popen(sys.argv[1:])
parando = []
signal.signal(signal.SIGTERM, lambda *a: (parando.append(1), p.terminate()))
signal.signal(signal.SIGINT, lambda *a: None)      # Ctrl+C le llega también al programa: que decida él
rc = p.wait()
sys.exit(0 if parando else rc if rc >= 0 else 128 - rc)
