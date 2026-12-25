"""Completa un server/.env recién creado del ejemplo (instalación sin kit privado).

- PREX_SESSION_SECRET, PREX_WHISPER_TOKEN y PREX_VOICE_TOKEN vacíos -> valores aleatorios (no se muestran).
- ADMIN_PASSWORD_HASH: si llega una contraseña por la entrada estándar, guarda solo su hash (werkzeug).
Uso: python env_nuevo.py <ruta .env> [--contrasena]   (la contraseña, si se pide, por stdin)
Sale con 3 si sigue sin contraseña de administración.
"""
import re
import secrets
import sys
from pathlib import Path

ruta = Path(sys.argv[1])
texto = ruta.read_text()


def poner(clave, valor, solo_si_vacio=True):
    global texto
    patron = re.compile(rf'^{clave}=(.*)$', re.M)
    m = patron.search(texto)
    if m and solo_si_vacio and m.group(1).split('#')[0].strip():
        return False
    linea = f'{clave}={valor}'
    texto = patron.sub(lambda _: linea, texto, count=1) if m else texto.rstrip('\n') + '\n' + linea + '\n'
    return True


for clave in ('PREX_SESSION_SECRET', 'PREX_WHISPER_TOKEN', 'PREX_VOICE_TOKEN'):
    poner(clave, secrets.token_urlsafe(32))

if '--contrasena' in sys.argv:
    contrasena = sys.stdin.readline().rstrip('\n')
    if contrasena:
        from werkzeug.security import generate_password_hash
        poner('ADMIN_PASSWORD_HASH', generate_password_hash(contrasena), solo_si_vacio=False)

ruta.write_text(texto)
ruta.chmod(0o600)
tiene = re.search(r'^ADMIN_PASSWORD(_HASH)?=[ \t]*[^\s#]', texto, re.M)
sys.exit(0 if tiene else 3)
