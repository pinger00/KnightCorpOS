"""Datos para VolanteRectoTest: de un viaje grabado, fijos GPS (F,t,rumbo,precisión,v) y volante por CAN (V,t,volante,v)
ordenados por tiempo. Uso: generar.py paramsd.csv salidas.jsonl salida.csv"""
import json, sys
P, S, O = sys.argv[1:]
ev = []; t0 = t1 = None; vistos = set()
for l in open(S):
    try: d = json.loads(l)
    except Exception: continue
    t = d.get('t'); g = d.get('gps') or {}
    if not t: continue
    try: v = float(d.get('can_kmh') or 0) / 3.6
    except Exception: v = 0
    t0 = t if t0 is None else min(t0, t); t1 = t if t1 is None else max(t1, t)
    h = g.get('hora_gnss_ms'); e = d.get('gps_edad_ms')
    if g.get('rumbo') is None or h is None or e is None or h in vistos or e > 1500: continue
    vistos.add(h)
    ev.append((t - e, 'F', float(g['rumbo']), float(g.get('precision_m') or 99), v))
for l in open(P):
    if l.startswith('ms'): continue
    c = l.split(',')
    try: ms, v, vol = int(c[0]), float(c[1]), float(c[2])
    except Exception: continue
    if t0 <= ms <= t1: ev.append((ms, 'V', vol, v, 0))
ev.sort()
with open(O, 'w') as f:
    for e in ev:
        f.write('F,%d,%.2f,%.1f,%.3f\n' % (e[0], e[2], e[3], e[4]) if e[1] == 'F' else 'V,%d,%.3f,%.3f\n' % (e[0], e[2], e[3]))
print(O, len(ev))
