"""Dice dónde guarda PREX los recuerdos y los móviles enlazados: la carpeta de PREX_DATA_DIR, como la entiende run.py.

Uso: python3 -I lib/datos.py <carpeta server>    (una ruta relativa se cuenta desde esa carpeta; sin configurar, server/data)
"""
import os
import re
import sys


def carpeta(server):
    valor = ''
    try:
        with open(os.path.join(server, '.env'), encoding='utf-8') as f:
            for linea in f:
                m = re.match(r'\s*(?:export\s+)?PREX_DATA_DIR\s*=[ \t]*(.*)', linea)
                if m:
                    x = m[1].strip()
                    q = re.match(r'"([^"]*)"|\'([^\']*)\'', x)
                    valor = (q[1] if q[1] is not None else q[2]) if q else re.sub(r'(^|\s+)#.*', '', x).strip()
    except OSError:
        pass
    valor = re.sub(r'\$\{(\w+)\}', lambda m: os.environ.get(m[1], ''), valor)
    return os.path.realpath(os.path.join(server, valor or 'data'))


if __name__ == '__main__':
    print(carpeta(sys.argv[1]))
