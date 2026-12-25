"""Dice dónde guarda PREX los recuerdos y los móviles enlazados: la carpeta de PREX_DATA_DIR, como la entiende run.py.

Uso: python3 -I lib/datos.py <carpeta server>    (una ruta relativa se cuenta desde esa carpeta; sin configurar, server/data)
Se lo pregunta al python-dotenv del propio PREX, que es quien lo lee al arrancar. Si aún no está instalado, lo lee aquí con
las mismas reglas: comillas, comentarios y ${OTRA} (también las del propio fichero, y ${OTRA:-valor}).
"""
import os
import re
import subprocess
import sys

_LINEA = re.compile(r"""^[ \t]*(?:export[ \t]+)?(?:'([^']+)'|([^=\#\s]+))[ \t]*=[ \t]*
                        (?:'((?:\\'|[^'])*)'|"((?:\\"|[^"])*)"|([^\r\n]*))""", re.M | re.X)


def _valor(m):
    if m[3] is not None:
        return re.sub(r"\\([\\'])", r'\1', m[3])
    if m[4] is not None:
        return re.sub(r'\\([\\\'"abfnrtv])', lambda e: {'a': '\a', 'b': '\b', 'f': '\f', 'n': '\n', 'r': '\r', 't': '\t', 'v': '\v'}.get(e[1], e[1]), m[4])
    return re.sub(r'\s+#.*', '', m[5]).rstrip()


def ajustes(fichero, entorno=None):
    entorno = os.environ if entorno is None else entorno
    try:
        with open(fichero, encoding='utf-8') as f:
            texto = f.read()
    except OSError:
        return {}
    d = {}
    for m in _LINEA.finditer(texto):
        def otra(v):   # gana lo que ya haya en el sistema, como al arrancar
            r = entorno.get(v[1], d.get(v[1]))
            return r if r is not None else (v[2] or '')
        d[m[1] or m[2]] = re.sub(r'\$\{([^}:]*)(?::-([^}]*))?\}', otra, _valor(m))
    return d


def carpeta(server):
    env = os.path.join(server, '.env')
    try:
        r = subprocess.run([os.path.join(server, '.venv/bin/python'), '-I', '-c', 'import sys; from dotenv import dotenv_values; '
                            'sys.stdout.write(dotenv_values(sys.argv[1]).get("PREX_DATA_DIR") or "")', env],
                           capture_output=True, text=True, timeout=20, check=True)
        valor = r.stdout
    except (OSError, subprocess.SubprocessError):
        valor = ajustes(env).get('PREX_DATA_DIR')
    return os.path.realpath(os.path.join(server, valor or 'data'))


if __name__ == '__main__':
    print(carpeta(sys.argv[1]))
