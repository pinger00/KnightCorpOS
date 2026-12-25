"""¿A qué distancia ve la cámara al coche de delante? crucero.csv (adaptativo activo): por cada coche nuevo (aparece tras
≥3 s sin líder, o salta >25 m más cerca), distancia de la primera vez y si nos acercábamos (v_delante < v − 5).
También el máximo de distancia vista y la distribución con nosotros a >70 km/h."""
import sys, csv, numpy as np
for f in sys.argv[1:]:
    R = list(csv.DictReader(open(f)))
    prim = []; dist = []; sin = None; prevx = None
    for r in R:
        t = int(r['ms']) / 1000; v = float(r['v_kmh']); d = r['delante'] == '1'; x = float(r['dist_m']); vl = float(r['v_delante'])
        if r['estado'] in ('sin cámara', 'apagado'): sin = None; prevx = None; continue
        if not d:
            if sin is None: sin = t
            prevx = None; continue
        nuevo = (sin is not None and t - sin >= 3) or (prevx is not None and prevx - x > 25)
        if nuevo and v > 60: prim.append((x, v, vl, v - vl > 5))
        if v > 70: dist.append(x)
        sin = None; prevx = x
    p = np.array([q[0] for q in prim]); ac = np.array([q[0] for q in prim if q[3]])
    print('%s: coches nuevos a >60 km/h n=%d, primera distancia mediana %.0f m (p25 %.0f, p75 %.0f, máx %.0f); acercándonos n=%d mediana %.0f m' % (
        f.split('/')[-4], len(p), np.median(p), np.percentile(p, 25), np.percentile(p, 75), p.max(), len(ac), np.median(ac) if len(ac) else 0))
    dd = np.array(dist); print('   con nosotros >70 km/h y coche delante: %d muestras; distancia p50 %.0f, p90 %.0f, máx %.0f; %% > 100 m %.0f%%' % (len(dd), np.median(dd), np.percentile(dd, 90), dd.max(), 100 * np.mean(dd > 100)))
