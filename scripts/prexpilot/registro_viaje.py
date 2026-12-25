"""PrexPilot trip log (runs on the phone, passive): once per second, model rate, trajectory bend, lane
confidence and GPS speed, to /sdcard/Download/prexpilot/viajes/<date>.jsonl. No coordinates are stored."""
import json, os, time
from datetime import datetime
from cereal import messaging

out_dir = '/sdcard/Download/prexpilot/viajes'
os.makedirs(out_dir, exist_ok=True)
path = f"{out_dir}/{datetime.now():%Y-%m-%d_%H-%M}.jsonl"
sm = messaging.SubMaster(['modelV2', 'gpsLocationExternal', 'carState', 'liveCalibration'])

def y_at(xs, ys, d):
    for i in range(1, len(xs)):
        if xs[i] >= d:
            f = (d - xs[i - 1]) / max(1e-6, xs[i] - xs[i - 1])
            return ys[i - 1] + f * (ys[i] - ys[i - 1])
    return None

n, last, y40s, lanes = 0, time.monotonic(), [], []
with open(path, 'a', buffering=1) as out:
    while True:
        sm.update(100)
        if sm.updated['modelV2']:
            m = sm['modelV2']
            n += 1
            y = y_at(list(m.position.x), list(m.position.y), 40)
            if y is not None:
                y40s.append(y)
            p = list(m.laneLineProbs)
            if len(p) == 4:
                lanes.append(min(p[1], p[2]))
        now = time.monotonic()
        if now - last >= 1:
            g = sm['gpsLocationExternal'] if sm.rcv_frame['gpsLocationExternal'] else None
            cal = sm['liveCalibration'] if sm.rcv_frame['liveCalibration'] else None
            rec = {'t': datetime.now().isoformat(timespec='seconds'), 'modelo_fps': round(n / (now - last), 1),
                   'y40_m': round(sum(y40s) / len(y40s), 2) if y40s else None,
                   'carril': round(sum(lanes) / len(lanes), 2) if lanes else None,
                   'gps_kmh': round(g.speed * 3.6, 1) if g else None, 'gps_precision_m': round(g.accuracy) if g else None,
                   'coche_kmh': round(sm['carState'].vEgo * 3.6, 1) if sm.rcv_frame['carState'] else None,
                   'calibracion_pct': int(cal.calPerc) if cal else None,
                   'calibracion_rpy': [round(v, 4) for v in cal.rpyCalib] if cal else None}
            out.write(json.dumps(rec) + '\n')
            n, last, y40s, lanes = 0, now, [], []
