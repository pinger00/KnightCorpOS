"""Licencias del SDK de Android sin internet: el texto viene dentro de cada paquete (package.xml).

    python3 -I lib/licencias_android.py <sdk> --leer      escribe los textos, para que los lea quien instala
    python3 -I lib/licencias_android.py <sdk> --aceptar   apunta que los ha aceptado, como hace sdkmanager
                                                          (licenses/<id> con el SHA-1 del texto)

Solo se llama con --aceptar si esa persona ha dicho que sí (en el asistente o en la terminal).
"""
import glob
import hashlib
import os
import sys
import xml.etree.ElementTree as ET


def licencias(sdk):
    vistas = {}
    for f in glob.glob(os.path.join(glob.escape(sdk), '**', 'package.xml'), recursive=True):
        try:
            for l in ET.parse(f).getroot().iter('license'):
                texto = (l.text or '').strip()
                if texto and (l.get('id') or '').replace('-', '').isalnum():
                    vistas.setdefault(l.get('id'), {})[hashlib.sha1(texto.encode()).hexdigest()] = texto
        except (ET.ParseError, OSError):
            pass
    return vistas


def main():
    sdk, que = sys.argv[1], sys.argv[2]
    vistas = licencias(sdk)
    if not vistas:
        return 1
    for id_, textos in sorted(vistas.items()):
        if que == '--leer':
            print(f'\n===== {id_} =====\n' + '\n\n'.join(textos.values()))
        elif que == '--aceptar':
            os.makedirs(os.path.join(sdk, 'licenses'), exist_ok=True)
            ruta = os.path.join(sdk, 'licenses', id_)
            antes = open(ruta).read().split() if os.path.exists(ruta) else []
            with open(ruta, 'w') as f:
                f.write('\n' + '\n'.join(dict.fromkeys(antes + list(textos))))
    return 0


if __name__ == '__main__':
    sys.exit(main())
