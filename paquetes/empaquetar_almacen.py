#!/usr/bin/env python3
"""Convierte el almacén (lo que el instalador bajaría de internet) en paquetes .deb para el repositorio local.

Uso: python3 -I paquetes/empaquetar_almacen.py <almacén> <repo> [--version 1.0.0] [--solo paquete,...]

- Cada paquete de paquetes/modulos.conf con rutas instala esas rutas en /opt/knightos/almacen/.
- Un paquete de más de ~8 GB se reparte en <paquete>-1, -2… y <paquete> queda como paquete vacío que depende de
  todos (dpkg no admite más de ~9,3 GB por paquete). Los ficheros de más de 4 GB van en trozos .part-NN
  que el instalador vuelve a juntar (y comprueba con su huella).
- Los modelos y ficheros ya comprimidos van sin comprimir (-Znone); comprimirlos solo tarda.
- El .deb de LM Studio del almacén se copia tal cual al repositorio.
- Al final regenera el índice (Packages) del repositorio.
"""
import argparse
import glob
import os
import shutil
import subprocess
import sys
import tempfile

AQUI = os.path.dirname(os.path.abspath(__file__))
LIMITE_PAQUETE = 8 * 1024**3        # por debajo de los ~9,3 GB de dpkg, con margen
TROZO = 4 * 1024**3
DESTINO = 'opt/knightos/almacen'
COMPRIMIDOS = ('.gguf', '.whl', '.tar', '.gz', '.zip', '.bundle', '.xz', '.deb')


def leer_conf():
    paquetes = []
    for linea in open(os.path.join(AQUI, 'modulos.conf'), encoding='utf-8'):
        if not linea.strip() or linea.startswith('#'):
            continue
        nombre, depende, desc, rutas = [c.strip() for c in linea.rstrip('\n').split('|')]
        paquetes.append({'nombre': nombre, 'depende': depende.split(), 'desc': desc, 'rutas': rutas.split()})
    return paquetes


def ficheros(almacen, rutas):
    """[(ruta relativa, tamaño)] de las rutas (ficheros o carpetas, con *), en orden."""
    out = []
    for r in rutas:
        encontrados = sorted(glob.glob(os.path.join(almacen, r)))
        if not encontrados:
            sys.exit(f'falta en el almacén: {r}')
        for e in encontrados:
            if os.path.isdir(e):
                for raiz, _, fs in os.walk(e):
                    for f in sorted(fs):
                        p = os.path.join(raiz, f)
                        out.append((os.path.relpath(p, almacen), os.path.getsize(p)))
            else:
                out.append((os.path.relpath(e, almacen), os.path.getsize(e)))
    return out


def trozos(lista):
    """Parte los ficheros grandes en piezas (rel, tamaño, origen, desplazamiento) y reparte en grupos <= límite."""
    piezas = []
    for rel, tam in lista:
        if tam > TROZO:
            n = (tam + TROZO - 1) // TROZO
            for i in range(n):
                piezas.append((f'{rel}.part-{i:02d}', min(TROZO, tam - i * TROZO), rel, i * TROZO))
        else:
            piezas.append((rel, tam, rel, None))
    grupos, actual, suma = [], [], 0
    for p in piezas:
        if actual and suma + p[1] > LIMITE_PAQUETE:
            grupos.append(actual); actual, suma = [], 0
        actual.append(p); suma += p[1]
    if actual:
        grupos.append(actual)
    return grupos


def copiar_pieza(almacen, pieza, raiz):
    rel, tam, origen, desde = pieza
    dst = os.path.join(raiz, DESTINO, rel)
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    src = os.path.join(almacen, origen)
    if desde is None:
        try:
            os.link(src, dst)           # mismo disco: sin copiar
        except OSError:
            shutil.copy2(src, dst)
        return
    with open(src, 'rb') as a, open(dst, 'wb') as b:
        a.seek(desde)
        falta = tam
        while falta:
            bloque = a.read(min(64 * 1024**2, falta))
            b.write(bloque); falta -= len(bloque)


def guion_juntar(partidos):
    """postinst/postrm que juntan los ficheros partidos en el almacén (una vez, con su huella) y vacían los trozos."""
    lineas = ''.join(f"juntar '{rel}' {sha}\n" for rel, sha in partidos)
    borrar = ' '.join(f"'/{DESTINO}/{rel}' '/{DESTINO}/{rel}.huella'" for rel, _ in partidos)
    postinst = f'''#!/bin/sh
set -e
A=/{DESTINO}
juntar() {{   # juntar <fichero> <sha256>: el fichero entero a partir de sus trozos .part-NN
  # .huella dice de qué versión es el que ya está: al actualizar con otro contenido se vuelve a juntar
  if [ ! -s "$A/$1" ] || [ "$(cat "$A/$1.huella" 2>/dev/null)" != "$2" ]; then
    cat "$A/$1".part-* > "$A/$1.juntando"
    echo "$2  $A/$1.juntando" | sha256sum -c --quiet - || {{ rm -f "$A/$1.juntando"; echo "Knight OS: $1 no cuadra con su huella"; exit 1; }}
    mv "$A/$1.juntando" "$A/$1"; echo "$2" > "$A/$1.huella"
  fi
  for t in "$A/$1".part-*; do : > "$t"; done   # ya está entero: los trozos se vacían para no ocupar el doble
}}
{lineas}exit 0
'''
    postrm = f'''#!/bin/sh
set -e
case "$1" in remove|purge) rm -f {borrar};; esac
exit 0
'''
    return postinst, postrm


def sha256(ruta):
    return subprocess.run(['sha256sum', ruta], capture_output=True, text=True, check=True).stdout.split()[0]


def construir(nombre, version, depende, desc, raiz, repo, comprimir, guiones=None):
    os.makedirs(os.path.join(raiz, 'DEBIAN'), exist_ok=True)
    for n, texto in (guiones or {}).items():
        with open(os.path.join(raiz, 'DEBIAN', n), 'w') as f:
            f.write(texto)
        os.chmod(os.path.join(raiz, 'DEBIAN', n), 0o755)
    with open(os.path.join(raiz, 'DEBIAN', 'control'), 'w', encoding='utf-8') as f:
        f.write(f'Package: {nombre}\nVersion: {version}\nSection: misc\nPriority: optional\nArchitecture: amd64\n'
                f'Maintainer: KnightCorp <knightos@localhost>\n')
        if depende:
            f.write(f'Depends: {", ".join(depende)}\n')
        f.write(f'Description: Knight OS: {desc}\n Parte del sistema Knight OS de KnightCorp.\n')
    salida = os.path.join(repo, f'{nombre}_{version}_amd64.deb')
    z = '-Zxz' if comprimir else '-Znone'
    # dpkg-deb monta el paquete en TMPDIR: en el mismo disco (en Debian 13 /tmp está en la RAM)
    env = dict(os.environ, TMPDIR=os.path.dirname(raiz))
    subprocess.run(['dpkg-deb', '--root-owner-group', z, '--build', raiz, salida], check=True, stdout=subprocess.DEVNULL, env=env)
    print(f'  {os.path.basename(salida)}  {os.path.getsize(salida) / 1024**3:.2f} GB', flush=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('almacen'); ap.add_argument('repo')
    ap.add_argument('--version', default=open(os.path.join(AQUI, 'VERSION')).read().strip())
    ap.add_argument('--solo', default='')
    a = ap.parse_args()
    almacen, repo = os.path.abspath(a.almacen), os.path.abspath(a.repo)
    os.makedirs(repo, exist_ok=True)
    solo = set(filter(None, a.solo.split(',')))
    # trabajo en el mismo disco que el almacén: así los ficheros enteros se enlazan sin copiar
    tmp_base = almacen if os.access(almacen, os.W_OK) else None
    for p in leer_conf():
        if solo and p['nombre'] not in solo:
            continue
        dep = ['knightos-base'] + ([] if p['nombre'] == 'knightos-almacen-base' else ['knightos-almacen-base']) + p['depende']
        if not p['rutas']:
            with tempfile.TemporaryDirectory(dir=tmp_base, prefix='.empaquetar-') as t:
                construir(p['nombre'], a.version, dep, p['desc'], t, repo, True)
            continue
        lista = ficheros(almacen, p['rutas'])
        grupos = trozos(lista)
        partidos = [(rel, sha256(os.path.join(almacen, rel))) for rel, tam in lista if tam > TROZO]
        guiones = dict(zip(('postinst', 'postrm'), guion_juntar(partidos))) if partidos else None
        comprimir = not all(r.endswith(COMPRIMIDOS) or '.part-' in r for r, _ in lista)
        nombres = [p['nombre']] if len(grupos) == 1 else [f"{p['nombre']}-{i + 1}" for i in range(len(grupos))]
        for nom, g in zip(nombres, grupos):
            with tempfile.TemporaryDirectory(dir=tmp_base, prefix='.empaquetar-') as t:
                for pieza in g:
                    copiar_pieza(almacen, pieza, t)
                construir(nom, a.version, dep if len(grupos) == 1 else ['knightos-base'],
                          p['desc'] + ('' if len(grupos) == 1 else f' (parte {nom.rsplit("-", 1)[1]} de {len(grupos)})'),
                          t, repo, comprimir, guiones if len(grupos) == 1 else None)
        if len(grupos) > 1:           # el paquete con el nombre de verdad junta las partes
            with tempfile.TemporaryDirectory(dir=tmp_base, prefix='.empaquetar-') as t:
                construir(p['nombre'], a.version, dep + nombres, p['desc'], t, repo, True, guiones)
    debs = glob.glob(os.path.join(almacen, 'debian', '*.deb'))   # paquetes de Debian (llenar-debian.sh)
    for deb in debs:
        dst = os.path.join(repo, os.path.basename(deb))
        if not os.path.exists(dst):
            shutil.copy2(deb, dst)
    if debs:
        print(f'  {len(debs)} paquetes de Debian')
    for deb in glob.glob(os.path.join(almacen, 'lmstudio', '*.deb')):
        shutil.copy2(deb, repo); print(f'  {os.path.basename(deb)}')
    subprocess.run([sys.executable, '-I', os.path.join(AQUI, 'indexar.py'), repo], check=True)
    print(f'Repositorio: {repo}')


if __name__ == '__main__':
    main()
