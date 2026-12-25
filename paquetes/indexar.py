#!/usr/bin/env python3
"""Índice (Packages y Packages.gz) del repositorio, recalculando solo los .deb que han cambiado.

Uso: python3 -I paquetes/indexar.py <repo>
Con 50 GB de paquetes, calcular todas las huellas tarda varios minutos: lo ya calculado se guarda en .indice.json
(por nombre, tamaño y fecha). Si algo no cuadrase, apt rechazaría el paquete: borra .indice.json y repite.
"""
import gzip
import json
import os
import re
import subprocess
import sys


def indexar(repo):
    ruta = os.path.join(repo, '.indice.json')
    try:
        with open(ruta, encoding='utf-8') as f:
            viejo = json.load(f)
    except (OSError, ValueError):
        viejo = {}
    nuevo, calculados = {}, 0
    for n in sorted(x for x in os.listdir(repo) if x.endswith('.deb')):
        st = os.stat(os.path.join(repo, n))
        marca = [st.st_size, st.st_mtime_ns]
        if n in viejo and viejo[n][0] == marca:
            nuevo[n] = viejo[n]
            continue
        r = subprocess.run(['dpkg-scanpackages', '--multiversion', './' + n, '/dev/null'], cwd=repo, check=True,
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True).stdout.strip()
        if not r.startswith('Package: '):
            sys.exit(f'no puedo leer {n}')
        # apt busca los ficheros a partir de la carpeta del repositorio: siempre la ruta relativa, nunca la completa
        r = re.sub(r'^Filename: .*$', f'Filename: ./{n}', r, count=1, flags=re.M)
        nuevo[n] = [marca, r]
        calculados += 1
    texto = '\n\n'.join(v[1] for v in nuevo.values()) + '\n'
    with open(os.path.join(repo, 'Packages'), 'w', encoding='utf-8') as f:
        f.write(texto)
    with open(os.path.join(repo, 'Packages.gz'), 'wb') as f:
        f.write(gzip.compress(texto.encode(), 9, mtime=0))
    with open(ruta, 'w', encoding='utf-8') as f:
        json.dump(nuevo, f)
    # el índice ha cambiado: la firma anterior ya no vale
    if os.path.exists(os.path.join(repo, 'InRelease')):
        os.remove(os.path.join(repo, 'InRelease'))
    print(f'  índice: {len(nuevo)} paquetes ({calculados} calculados)')


if __name__ == '__main__':
    indexar(os.path.abspath(sys.argv[1]))
