#!/usr/bin/env python3
"""Los enlaces de Amazon, directos en la web de GitHub y fuera de lo que se instala.

Amazon solo admite sus enlaces de afiliado en una web: ni en programas ni en un USB. En la guía y el manual de la web van
directos, con el aviso de afiliado; en el instalador, el USB y el archivo para la IA apuntan a la página COMPRAR.md de GitHub.
Uso: enlaces-amazon.py poner|quitar <carpeta docs>"""
import os, re, sys

LISTAS = {'COMPRAR.md': ('EMPIEZA-AQUI.md', 'MANUAL.md'), 'WHERE-TO-BUY.md': ('START-HERE.md', 'MANUAL.en.md')}
DIRECTO = r'\[Amazon[^\]]*\]\(https://(?:link\.amazon|www\.amazon\.es)/[^)]+\)'
AVISO = {'COMPRAR.md': ('Lo de Amazon está en [nuestra lista de Amazon]({}), en GitHub.',
                        'En calidad de Afiliado de Amazon, obtengo ingresos por las compras adscritas que cumplen los requisitos aplicables.'),
         'WHERE-TO-BUY.md': ('The Amazon parts are in [our Amazon list]({}), on GitHub.', 'As an Amazon Associate I earn from qualifying purchases.')}


def pagina(lista, cuenta): return f'https://github.com/{cuenta}/KnightCorpOS/blob/main/docs/{lista}'


def quitar(texto, lista, cuenta):
    u = pagina(lista, cuenta)
    return re.sub(DIRECTO, f'[Amazon]({u})', texto).replace(f'**{AVISO[lista][1]}**', AVISO[lista][0].format(u))


def poner(texto, lista, cuenta, piezas):
    u = pagina(lista, cuenta); sale = []
    for x in texto.split('\n'):
        if x.startswith('|') and f'[Amazon]({u})' in x: x = x.replace(f'[Amazon]({u})', piezas[x.split(' | ')[0]])
        sale.append(x)
    return '\n'.join(sale).replace(AVISO[lista][0].format(u), f'**{AVISO[lista][1]}**')


def la_cuenta(docs):
    with open(os.path.join(docs, '..', 'conf', 'github.conf'), encoding='utf-8') as f: m = re.search(r'^cuenta=(\S+)', f.read(), re.M)
    return m[1] if m else 'GH_USUARIO'


def main(modo, docs):
    cuenta = la_cuenta(docs)
    for lista, guias in LISTAS.items():
        piezas = {}
        if modo == 'poner':
            for x in open(os.path.join(docs, lista), encoding='utf-8'):
                m = re.search(DIRECTO, x)
                if x.startswith('|') and m: piezas[x.split(' | ')[0]] = m[0]
        for g in guias:
            p = os.path.join(docs, g); t = open(p, encoding='utf-8').read()
            n = poner(t, lista, cuenta, piezas) if modo == 'poner' else quitar(t, lista, cuenta)
            if modo == 'poner' and (pagina(lista, cuenta) in n or AVISO[lista][1] not in n): sys.exit(f'{g}: queda algún enlace sin poner')
            if modo == 'quitar' and re.search(DIRECTO, n): sys.exit(f'{g}: queda algún enlace de afiliado')
            open(p, 'w', encoding='utf-8').write(n)


if __name__ == '__main__':
    if len(sys.argv) != 3 or sys.argv[1] not in ('poner', 'quitar'): sys.exit(__doc__)
    main(*sys.argv[1:])
