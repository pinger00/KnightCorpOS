"""¿Cuánto frena el coche con el crucero puesto cuando la fijada queda por debajo de la velocidad (sin freno ni pie)?
CAN bus 0: 0x368 (DI_cruiseState byte… vía cantools), 0x155 velocidad, 0x108 par motor, 0x20A freno. Deceleración en
ventanas de 1 s con v − fijada ≥ 2 km/h, crucero ENABLED, sin freno, par ≤ 0 (sin pie). Por velocidad y por exceso."""
import sys, cantools, numpy as np, collections
db = cantools.database.load_file(sys.argv[1], strict=False)
M = {i: db.get_message_by_frame_id(i) for i in (0x368, 0x155, 0x108)}
B = collections.defaultdict(list)
for f in sys.argv[2:]:
    st = {}; rows = []; last = -1
    for l in open(f):
        if l[0] in '#t': continue
        c = l.rstrip().split(',')
        if len(c) < 4 or c[1] != '0': continue
        i = int(c[2], 16)
        if i == 0x20a: st['fr'] = (bytes.fromhex(c[3])[0] >> 2) & 3; continue
        if i not in M: continue
        try: d = M[i].decode(bytes.fromhex(c[3]), decode_choices=False)
        except Exception: continue
        t = float(c[0])
        if i == 0x368: st['cs'] = d['DI_cruiseState']; st['set'] = d['DI_digitalSpeed']
        elif i == 0x108: st['tq'] = d['DI_torqueMotor']
        else:
            st['v'] = d['ESP_vehicleSpeed']
            if t - last >= 0.1 and len(st) >= 5: rows.append((t, st['cs'], st['set'], st['v'], st['tq'], st['fr'])); last = t
    R = np.array(rows)
    for k in range(10, len(R) - 10, 5):
        a, b = R[k - 5], R[k + 5]
        w = R[k - 5:k + 6]
        if not (np.all(w[:, 1] == 2) and np.all(w[:, 5] != 2) and np.all(w[:, 4] <= 0)): continue
        ex = w[:, 3] - w[:, 2]
        if ex.min() < 2: continue
        acc = (b[3] - a[3]) / 3.6 / (b[0] - a[0])
        vb = 'a <70' if a[3] < 70 else 'b 70-90' if a[3] < 90 else 'c 90-110' if a[3] < 110 else 'd >110'
        eb = '2-4' if ex.mean() < 4 else '4-8' if ex.mean() < 8 else '>8'
        B[(vb, eb)].append(acc)
for k in sorted(B):
    v = np.array(B[k]); print('%-9s exceso %-4s km/h n=%4d  deceleración mediana %.2f m/s² (p25 %.2f, p75 %.2f)' % (k[0][2:], k[1], len(v), -np.median(v), -np.percentile(v, 75), -np.percentile(v, 25)))
