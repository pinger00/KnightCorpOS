"""Abrir una página en el navegador de quien usa el equipo; dentro de Windows (WSL), en el de Windows."""
import glob, os, shutil, socket, subprocess, sys, tempfile, webbrowser


def en_wsl():
    try:
        return 'microsoft' in open('/proc/version').read().lower()
    except OSError:
        return False


def _entorno_windows():
    """El hilo con Windows. Lo abierto desde el menú Inicio no lo trae puesto: se busca uno que conteste."""
    e = dict(os.environ)
    for r in [e.get('WSL_INTEROP', ''), *sorted(glob.glob('/run/WSL/*_interop'), reverse=True)]:
        try:
            with socket.socket(socket.AF_UNIX) as s:
                s.settimeout(2); s.connect(r); e['WSL_INTEROP'] = r; return e
        except OSError:
            continue
    return e


def correr_windows(exe, args, **k):
    """Un programa de Windows desde Linux: su código de salida."""
    e = _entorno_windows()
    try:
        return subprocess.run([exe, *args], cwd=os.path.dirname(exe), env=e, **k).returncode
    except OSError:      # Linux ha olvidado cómo abrir programas de Windows: por la puerta de atrás
        return subprocess.run(['/init', exe, exe, *args], cwd=os.path.dirname(exe), env=e, **k).returncode


def leer_windows(exe, args, espera=25):
    """Lo que escribe un programa de Windows; '' si no se puede."""
    try:
        with tempfile.TemporaryFile() as f:
            rc = correr_windows(exe, args, stdin=subprocess.DEVNULL, stdout=f, stderr=subprocess.DEVNULL, timeout=espera)
            f.seek(0); return f.read().decode('utf-8', 'replace').replace('\r', '') if rc == 0 else ''
    except (OSError, subprocess.SubprocessError):
        return ''


def abrir_en_windows(url):
    """Con la ruta entera: desde el menú Inicio, Linux no sabe dónde está Windows. True si se ha abierto."""
    url = url.replace('//127.0.0.1:', '//localhost:'); nada = subprocess.DEVNULL
    for exe in glob.glob('/mnt/*/[Ww][Ii][Nn][Dd][Oo][Ww][Ss]/[Ss]ystem32/rundll32.exe'):
        try:
            if correr_windows(exe, ['url.dll,FileProtocolHandler', url], stdin=nada, stdout=nada, stderr=nada, timeout=20) == 0: return True
        except (OSError, subprocess.SubprocessError):
            continue
    return False


def abrir_navegador(url):
    if en_wsl():
        if not abrir_en_windows(url):
            print('\n>>> ' + url.replace('//127.0.0.1:', '//localhost:') + '\n', flush=True)
        return
    if shutil.which('xdg-open'):
        subprocess.Popen(['xdg-open', url], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL); return
    webbrowser.open(url)


if __name__ == '__main__':
    abrir_navegador(sys.argv[1])
