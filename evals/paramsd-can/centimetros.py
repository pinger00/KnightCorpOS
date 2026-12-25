"""Error del desvío de paramsd por recta → centímetros fuera del centro con cada modelo. Desplazamiento estable ≈
(error° / 2256 °·m · 1000) / ganancia (1/km por m), ganancia por velocidad medida con el simulador.
Uso: centimetros.py volcado.csv … (v m/s, error °). Imprime mediana y percentil 90 de |cm| por modelo."""
import sys, numpy as np
G = {'0.11.1 (actual)': (1.01, 0.55, 0.41), 'Scarab': (1.81, 0.91, 0.71)}
for f in sys.argv[1:]:
    d = np.loadtxt(f, delimiter=',', ndmin=2); kmh = d[:, 0] * 3.6; e = d[:, 1]
    out = []
    for n, g in G.items():
        gan = np.where(kmh < 80, g[0], np.where(kmh < 100, g[1], g[2]))
        cm = np.abs(e) / 2256 * 1000 / gan * 100
        out.append('%s %3.0f cm (p90 %3.0f)' % (n, np.median(cm), np.percentile(cm, 90)))
    print('%-34s n=%3d %3.0f km/h | %s' % (f.split('/')[-1][:-4], len(e), np.median(kmh), ' | '.join(out)))
