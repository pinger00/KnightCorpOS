"""¿Qué desvío de paramsd acierta más, el rápido (el que aplica NAP) o el medio? Frente al que pide el GPS en cada ventana de
5 fijos casi recta (|κ|<0,002, >50 km/h): (giro del volante − giro GPS)/v·2256. Uso: salidas.jsonl paramsd.csv cada_s.csv"""
import sys, json, numpy as np
sal, par, rep = sys.argv[1:4]
R = []
for l in open(sal):
    try: d = json.loads(l)
    except Exception: continue
    g = d.get('gps') or {}
    R.append((d['t'] / 1000, g.get('rumbo'), g.get('precision_m'), g.get('hora_gnss_ms'), d.get('gps_edad_ms')))
F = {}
for t, r, p, h, e in R:
    if r is not None and h is not None and p is not None and p < 10 and e is not None: F[h] = (t - e / 1000, float(r))
k = sorted(F); ft = np.array([F[h][0] for h in k]); fr = np.array([F[h][1] for h in k])
P = [l.rstrip().split(',') for l in open(par) if l[0].isdigit()]
P = np.array([[float(x) for x in r[:4]] for r in P if len(r) >= 4]); pt = P[:, 0] / 1000
C = np.loadtxt(rep, delimiter=',')
o = []; vv = []
for i in range(0, len(ft) - 5, 5):
    a, b = ft[i], ft[i + 5]
    if b - a > 5.6: continue
    mp = (pt > a) & (pt < b); mc = (C[:, 0] > a) & (C[:, 0] < b)
    if mp.sum() < 3 or mc.sum() < 3: continue
    v = P[mp, 1].mean()
    if v < 50 / 3.6: continue
    gps = -np.radians((((fr[i + 5] - fr[i] + 540) % 360) - 180) / (b - a))
    if abs(gps) / v > 0.002: continue
    kin = np.mean(P[mp, 1] * np.tan(np.radians(P[mp, 2]) / P[mp, 3]) / 2.96)
    o.append(((kin - gps) / v * 2256, C[mc, 2].mean(), C[mc, 3].mean())); vv.append(v)
import os
o = np.array(o)
if os.environ.get('MIN'):   # solo los primeros MIN minutos a >50 km/h desde la primera ventana
    o = o[:int(float(os.environ['MIN']) * 60 / 5)]; vv = vv[:len(o)]
# lo que pide el GPS es ruidoso por ventana: se compara con su media móvil de 9 ventanas (~45 s de recta)
nec = np.convolve(o[:, 0], np.ones(9) / 9, mode='same')
if os.environ.get('VOLCAR'):   # v (m/s) y error del rápido (°) por ventana, para pasar a centímetros con cada modelo
    np.savetxt(os.environ['VOLCAR'], np.c_[vv, o[:, 1] - nec], fmt='%.4f', delimiter=',')
print('ventanas %d | pide el GPS (media de 9) %+.2f° ±%.2f | error del rápido: mediana |e| %.2f°, del medio %.2f°' % (
    len(o), np.mean(nec), np.std(nec), np.median(abs(o[:, 1] - nec)), np.median(abs(o[:, 2] - nec))))
