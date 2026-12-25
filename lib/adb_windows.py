#!/usr/bin/python3 -I
"""adb dentro de Windows (WSL). El Linux de dentro no ve los USB: se usa el adb de Windows, que sí.

instalar-windows.ps1 lo pone como /usr/local/bin/adb, delante del de Linux, así que el asistente, «Conocer mi coche» y el
panel ven el móvil sin cambiar nada. Solo hay que traducir las rutas de los ficheros de este lado."""
import os, subprocess, sys

sys.path.insert(0, os.path.dirname(os.path.realpath(__file__)))
from navegador import correr_windows

DONDE = '/etc/knightos-adb'      # dónde está adb.exe, escrito al instalar


def ruta(p):
    """/home/yo/x -> \\\\wsl.localhost\\KnightOS\\home\\yo\\x. El «/.» del final (solo el contenido) se conserva."""
    punto = p.endswith('/.'); p = os.path.abspath(p)
    w = subprocess.run(['wslpath', '-w', p], capture_output=True, text=True).stdout.strip()
    return (w + ('\\.' if punto else '')) if w else p


def traducir(a):
    """Solo los ficheros de este equipo; las rutas del móvil se quedan como están."""
    i = 0
    while i < len(a) and a[i].startswith('-'): i += 2 if a[i] in ('-s', '-t', '-H', '-P', '-L') else 1
    if i >= len(a): return a
    orden, r = a[i], a[i + 1:]; suyos = [n for n, x in enumerate(r) if not x.startswith('-')]
    if orden == 'push': suyos = suyos[:-1]
    elif orden == 'pull': suyos = suyos[1:][-1:]
    elif orden not in ('install', 'install-multiple'): suyos = []
    return a[:i + 1] + [ruta(x) if n in suyos else x for n, x in enumerate(r)]


if __name__ == '__main__':
    try:
        exe = open(DONDE).read().strip()
        sys.exit(correr_windows(exe, traducir(sys.argv[1:])))
    except OSError as e:
        print(f'adb de Windows: {e}', file=sys.stderr); sys.exit(1)
    except KeyboardInterrupt:
        sys.exit(130)
