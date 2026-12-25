"""El móvil de PrexPilot: ¿ve de verdad y piensa como quien conduce? Se mira en su propio registro (salidas.jsonl).

Lo aprendido: durante días se midió una salida que era siempre la misma. Por eso lo primero es que cambie con la imagen, y
lo segundo que el camino que habría seguido coincida con el giro que midió el sensor del móvil mientras conducía la persona."""
import json, math, statistics

T_PLAN = [10.0 * (i / 32) ** 2 for i in range(33)]


def _rumbo(plan, t):
    """Grados que el plan pensaba girar en t segundos (columna 11 de 15; positivo = como el giroscopio)."""
    y = [-plan[i * 15 + 11] for i in range(33)]
    for i in range(1, 33):
        if T_PLAN[i] >= t:
            a = (t - T_PLAN[i - 1]) / (T_PLAN[i] - T_PLAN[i - 1]); return math.degrees(y[i - 1] + a * (y[i] - y[i - 1]))
    return math.degrees(y[-1])


def _num(x):
    try:
        x = float(x); return x if math.isfinite(x) else None
    except (TypeError, ValueError):
        return None


def analizar(lineas):
    filas = distintos = validos = congelada = parejas = 0; fps = []; antes = None; hechos = []; cal = 0; carga = []; prev = []
    for l in lineas:
        try: q = json.loads(l)
        except ValueError: continue
        if not isinstance(q, dict): continue
        filas += 1; plan = q.get('plan') or []; imu = q.get('imu') or {}; v = _num(q.get('kmh')) or 0
        if q.get('plan_valido') and len(plan) == 495:
            validos += 1; h = tuple(plan[15:60])
            if antes is not None and v > 5: parejas += 1; distintos += h != antes
            antes = h
        congelada += v > 5 and q.get('vision_congelada') is True
        f = _num(q.get('fps'))
        if f and v > 20 and q.get('plan_valido'): fps.append(f)      # parado o al colocarlo va más despacio a propósito
        cal = max(cal, _num(q.get('cal_pct')) or 0)
        prev.append((_num(q.get('t')), _num(imu.get('giro_vertical_dps')), _num(imu.get('ventana_ms')), plan if q.get('plan_valido') and len(plan) == 495 else None, v)); prev = prev[-3:]
        if len(prev) == 3 and prev[0][3] and prev[0][4] >= 20:      # lo pensado hace dos filas contra lo girado desde entonces
            a, b, c = prev; ok = all(x[0] and x[1] is not None and x[2] and x[2] < 1600 for x in (b, c)) and a[0]
            if ok and abs((b[0] - a[0]) - b[2]) < 150 and abs((c[0] - b[0]) - c[2]) < 150:
                hechos.append((_rumbo(a[3], (c[0] - a[0]) / 1000), b[1] * b[2] / 1000 + c[1] * c[2] / 1000))
    out = []
    pon = lambda i, e, v='', b=False: out.append({'id': i, 'estado': e, 'valor': v, 'basico': b})
    if filas < 30: return {'veredicto': 'nada', 'datos': [], 'filas': filas}
    vivo = distintos / parejas if parejas else 0
    pon('modelo_vivo', 'mal' if parejas >= 20 and (vivo < .95 or congelada > .02 * filas) else 'bien' if parejas >= 20 else 'falta', f'{100 * vivo:.0f} %' if parejas else '', True)
    if len(fps) >= 60:
        m = statistics.median(fps); lo = sorted(fps)[len(fps) // 10]; pon('fps', 'bien' if m >= 9 and lo >= 7 else 'revisar' if m >= 7 else 'mal', f'{m:.0f} ({lo:.0f})', True)
    else: pon('fps', 'falta', '', True)
    pon('calibracion', 'bien' if cal >= 100 else 'falta', f'{cal:.0f} %', True)
    g = [x for x in hechos if abs(x[1]) > 4]
    if len(hechos) >= 60 and len(g) >= 15:
        x, y = [a for a, _ in hechos], [b for _, b in hechos]; mx, my = statistics.fmean(x), statistics.fmean(y)
        sxy = sum((a - mx) * (b - my) for a, b in hechos); d = math.sqrt(sum((a - mx) ** 2 for a in x) * sum((b - my) ** 2 for b in y)); c = sxy / d if d else 0
        pon('sombra', 'bien' if c > .85 else 'revisar' if c > .6 else 'mal', f'{100 * c:.0f} %', True)
    else: pon('sombra', 'falta', '', True)
    ver = 'no' if any(z['estado'] == 'mal' for z in out) else 'faltan' if any(z['estado'] == 'falta' for z in out) else 'si'
    return {'veredicto': ver, 'datos': out, 'filas': filas}
