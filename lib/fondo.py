"""Pone el fondo elegido en el escritorio (KDE o GNOME) y en la pantalla de PREX.

Uso: <server>/.venv/bin/python -I lib/fondo.py <escritorio.jpg> <server-data/fondo.webp> negro|<imagen>
La imagen original no se toca. En otros escritorios solo se guarda el fichero. Sale con 1 si no es una imagen.
"""
import os
import shutil
import subprocess
import sys

from PIL import Image

Image.MAX_IMAGE_PIXELS = 120_000_000


# Dónde está el centro del cuadrado en las fotos apaisadas (0 = izquierda, 1 = derecha): que se vean el escáner y la rueda.
CENTRO = {'knightcorp-s-nuevo.jpg': 0.47, 'knightcorp-x.jpg': 0.47}


def guardar(origen, escritorio, prex):
    if origen == 'negro':
        im = Image.new('RGB', (1920, 1080), (0, 0, 0))
    else:
        with Image.open(origen) as f:
            im = f.convert('RGB')
    for ruta in (escritorio, prex):
        os.makedirs(os.path.dirname(ruta), exist_ok=True)
    grande = im.copy(); grande.thumbnail((3840, 3840)); grande.save(escritorio, 'JPEG', quality=92)
    # la de PREX es cuadrada y ligera: la ve la pantalla del coche, y va dentro de la app
    lado = min(im.size); y = (im.height - lado) // 2
    x = min(max(0, int(im.width * CENTRO.get(os.path.basename(origen), 0.5)) - lado // 2), im.width - lado)
    im.crop((x, y, x + lado, y + lado)).resize((min(lado, 2048),) * 2, Image.LANCZOS).save(prex, 'WEBP', quality=80, method=6)


def al_escritorio(ruta):
    kde, gnome = shutil.which('plasma-apply-wallpaperimage'), shutil.which('gsettings')
    actual = os.environ.get('XDG_CURRENT_DESKTOP', '').upper()
    if kde and 'KDE' in actual:
        return subprocess.run([kde, ruta], capture_output=True).returncode == 0
    if gnome and any(x in actual for x in ('GNOME', 'UNITY', 'BUDGIE', 'CINNAMON')):
        esquema = 'org.cinnamon.desktop.background' if 'CINNAMON' in actual else 'org.gnome.desktop.background'
        for clave in ('picture-uri', 'picture-uri-dark'):
            subprocess.run([gnome, 'set', esquema, clave, 'file://' + ruta], capture_output=True)
        return True
    return False


def main():
    escritorio, prex, origen = sys.argv[1:4]
    try:
        guardar(origen, escritorio, prex)
    except (OSError, ValueError, Image.DecompressionBombError) as e:
        print(f'no es una imagen que pueda usar ({type(e).__name__})')
        return 1
    print('escritorio' if al_escritorio(escritorio) else 'solo PREX')
    return 0


if __name__ == '__main__':
    sys.exit(main())
