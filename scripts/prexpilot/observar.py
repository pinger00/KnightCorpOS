"""Passive observer (never publishes): camera and model rates plus model execution time, 20 min."""
import json, time
from cereal import messaging
services = ['roadCameraState', 'modelV2', 'controlsState']
sm = messaging.SubMaster(services)
# Wait (up to 2 h) until the model is really running (calibration done, driving screen), then measure 20 min.
t0 = w0 = time.monotonic(); n = 0
while time.monotonic() - t0 < 7200:          # during calibration the model runs at ~5 Hz: wait for >= 10 Hz
    sm.update(100)
    n += sm.updated['controlsState']          # onroad: controlsd publishes ~100 Hz
    if time.monotonic() - w0 >= 5:
        if n >= 100:
            break
        n, w0 = 0, time.monotonic()
start = last = time.monotonic(); counts = {s: 0 for s in services}; exec_ms = []
out = open('/sdcard/Download/prexpilot/telemetria.jsonl', 'w', buffering=1)
while time.monotonic() - start < 1200:
    sm.update(100)
    for s in services:
        if sm.updated[s]:
            counts[s] += 1
            if s == 'modelV2':
                exec_ms.append(1000 * float(getattr(sm['modelV2'], 'modelExecutionTime', 0) or 0))
    now = time.monotonic()
    if now - last >= 10:
        exec_ms.sort()
        p = lambda q: round(exec_ms[min(len(exec_ms) - 1, int(q * len(exec_ms)))], 1) if exec_ms else None
        out.write(json.dumps({'t': round(now - start), 'hz': {s: round(counts[s] / (now - last), 1) for s in services},
                              'model_ms_p50': p(.5), 'model_ms_p95': p(.95), 'model_ms_max': p(1.0),
                              'frame': int(sm['modelV2'].frameId) if sm.rcv_frame['modelV2'] else None}) + '\n')
        counts = {s: 0 for s in services}; exec_ms = []; last = now
