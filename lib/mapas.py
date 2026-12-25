"""Qué mapas hacen falta, uno por línea: los de las zonas pedidas; si no, la de la casa; si no, los que ya había.

Uso: python3 -I lib/mapas.py <conf/zonas.json> <zona[,zona]|""> <server-data/casa.json> <mapas.txt>
No escribe nada si alguna zona pedida no existe o no tiene mapa.
"""
import json
import sys


def cuales(zonas, pedidas, casa, hechos):
    mapas = {z['id']: z.get('mapa') for p in zonas['paises'] for z in p['zonas']}
    pedidas = [x for x in pedidas.split(',') if x]
    if pedidas:
        lista = [mapas.get(x) for x in pedidas]
        return lista if all(lista) else []
    m = ((casa or {}).get('zona') or {}).get('mapa')
    return [m] if m else [x for x in hechos.split('\n') if x]


def leer(ruta, como, vacio):
    try:
        with open(ruta, encoding='utf-8') as f:
            return como(f)
    except (OSError, ValueError):
        return vacio


if __name__ == '__main__':
    z, pedidas, casa, hechos = sys.argv[1:5]
    for m in cuales(leer(z, json.load, {'paises': []}), pedidas, leer(casa, json.load, {}), leer(hechos, lambda f: f.read(), '')):
        print(m)
