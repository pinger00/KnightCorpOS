"""Textos de las páginas (asistente y panel): conf/idiomas/<código>.json. Un idioma más es un fichero más."""
import glob
import json
import os
import re

CARPETA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'conf/idiomas')


def idiomas(parte):
    """{'es': {'nombre': 'Castellano', parte: {...}}, 'en': ...}; el castellano, el primero."""
    out = {}
    for f in sorted(glob.glob(os.path.join(CARPETA, '*.json')), key=lambda x: (not x.endswith('/es.json'), x)):
        cod = os.path.basename(f)[:-5]
        if re.fullmatch('[a-z]{2}', cod):
            with open(f, encoding='utf-8') as g:
                d = json.load(g)
            out[cod] = {'nombre': d['nombre'], parte: d.get(parte, {})}
    return out


def pagina(ruta, parte):
    """El HTML con sus textos dentro (sin que un «</script>» pueda cerrar la página)."""
    with open(ruta, encoding='utf-8') as f:
        html = f.read()
    return html.replace('__TEXTOS__', json.dumps(idiomas(parte), ensure_ascii=False).replace('</', '<\\/')).encode()
