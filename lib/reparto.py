"""Ajusta server/.env según qué piezas lleva este equipo y cuáles están en otro.

Uso: python3 -I lib/reparto.py <.env> [--cerebro aqui|fuera] [--voz aqui|fuera] [--modelo ID] [--noche ID_LIMPIEZA ID_REVISOR]
     [--recuerdos CARPETA]

Lo que está en otro equipo se pide en los enlaces del nodo (127.0.0.1:27234 el cerebro, :27495 la voz, :27494 el oído):
el nodo lo lleva a la máquina que lo tenga. Solo cambia lo que está vacío, de fábrica o puesto antes por este mismo guion:
lo que alguien haya escrito a mano no se toca.
"""
import os
import re
import sys

ENLACE = {'cerebro': 'http://127.0.0.1:27234', 'voz': 'http://127.0.0.1:27495', 'oido': 'http://127.0.0.1:27494'}
LOCAL = {'cerebro': 'http://127.0.0.1:1234', 'voz': 'http://127.0.0.1:17495'}


def leer(texto, clave):
    m = re.findall(rf'^{clave}=(.*)$', texto, re.M)
    return re.sub(r'\s+#.*', '', m[-1]).strip() if m else ''


def poner(texto, clave, valor):
    linea = f'{clave}={valor}'
    if re.search(rf'^{clave}=.*$', texto, re.M):
        return re.sub(rf'^{clave}=.*$', lambda _: linea, texto, flags=re.M)
    return texto.rstrip('\n') + '\n' + linea + '\n'


def aplicar(texto, cerebro=None, voz=None, modelo='', noche=(), recuerdos=''):
    def si_es(clave, valores, nuevo):
        nonlocal texto
        if leer(texto, clave) in valores and leer(texto, clave) != nuevo:
            texto = poner(texto, clave, nuevo)
    if cerebro:
        si_es('LMSTUDIO_URL', ('', *(x['cerebro'] for x in (LOCAL, ENLACE))), (LOCAL if cerebro == 'aqui' else ENLACE)['cerebro'])
        if leer(texto, 'LMSTUDIO_URL') in (LOCAL['cerebro'], ENLACE['cerebro']):
            texto = poner(texto, 'PREX_LMSTUDIO_MANAGED', 'true' if cerebro == 'aqui' else 'false')
    if voz:
        si_es('VOXCPM_URL', ('', LOCAL['voz'], ENLACE['voz'], 'http://127.0.0.1:42099'), (LOCAL if voz == 'aqui' else ENLACE)['voz'])
        if leer(texto, 'VOXCPM_URL') in (LOCAL['voz'], ENLACE['voz']):
            texto = poner(texto, 'PREX_TTS_MANAGED', 'true' if voz == 'aqui' else 'false')
            texto = poner(texto, 'VOXCPM_DISCOVERY', 'false')
    if cerebro or voz:
        si_es('PREX_WHISPER_REMOTE_URL', ('',), ENLACE['oido'])   # si alguien lleva el oído, se usa; si no, el de aquí
    if recuerdos:
        si_es('ATLAS_ROOT', ('',), recuerdos)      # la memoria de la serie: KITT y KARR recuerdan sus episodios
    if modelo:
        si_es('LMSTUDIO_MODEL', ('',), modelo)
    if noche:
        si_es('PREX_SLEEP_MODEL', ('',), noche[0])
        si_es('PREX_GUARDIAN_NIGHT_MODEL', ('',), noche[1])
        if leer(texto, 'PREX_GUARDIAN_NIGHT_MODEL') == noche[1]:
            texto = poner(texto, 'PREX_GUARDIAN_NIGHT', 'true')
    return texto


def main():
    ruta, a = sys.argv[1], sys.argv[2:]
    op = lambda n: a[a.index(n) + 1] if n in a else None
    with open(ruta, encoding='utf-8') as f:
        antes = f.read()
    noche = tuple(a[a.index('--noche') + 1:a.index('--noche') + 3]) if '--noche' in a else ()
    despues = aplicar(antes, op('--cerebro'), op('--voz'), op('--modelo') or '', noche if len(noche) == 2 and all(noche) else (), op('--recuerdos') or '')
    if despues != antes:
        fd = os.open(ruta, os.O_WRONLY | os.O_TRUNC)
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            f.write(despues)
        print('cambiado')


if __name__ == '__main__':
    main()
