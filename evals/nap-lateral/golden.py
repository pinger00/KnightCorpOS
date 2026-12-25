#!/usr/bin/env python3
"""Golden cases for NapLateral.java from a recorded trip, computed with NAP's own Python.

Same loop as sombra-coche/sombra_grabada.py (real plans + CAN speed, aligned), but it writes, per plan, the exact
inputs the Java gets and what NAP's get_action_from_model + clip_curvature + VehicleModel return. Doubles as repr().
Run with NAP's venv:  golden.py <plan-dir> <can.csv> <out.txt> [max rows]
Row: reset v steps yaw_rate yaws[33] | desired angle15 angle133 curvature15  (41 columns)
"""
from pathlib import Path
import datetime, math, os, sys
import numpy as np
B = os.environ.get('PB') or str(Path(__file__).resolve().parents[3])
sys.path.insert(0, os.path.join(B, 'sombra-coche'))
import sombra_grabada as sg   # puts NAP, puente-sombra and nap_angulo on the path
from cereal import log
from action_candidate import OfflineAction
from nap_angulo import NapAngle, clip_curvature as clip_mine
from openpilot.selfdrive.controls.lib.drive_helpers import clip_curvature as nap_clip
import nap_angulo
nap_angulo.clip_curvature = lambda v, p, n, roll=0.: nap_clip(v, p, n, roll)   # NAP's real clip, with MAX_CURVATURE

pdir, can, out = sys.argv[1:4]
limit = int(sys.argv[4]) if len(sys.argv) > 4 else 10**9
meta, raw, tp = sg.leer_planes(pdir)
sp, an, bl = sg.leer_can(can)
t0 = datetime.datetime.strptime(os.path.basename(can)[:19], '%Y-%m-%d_%H-%M-%S').astimezone().timestamp()
yr = raw[:, :495].reshape(-1, 33, 15)[:, 0, 14]
cuts = [0] + [i + 1 for i in np.flatnonzero(np.abs(np.diff(tp)) > 5)] + [len(tp)]
tc = np.full(len(tp), np.nan)
for a, b in zip(cuts, cuts[1:]):
    if b - a >= 600:
        r, off = sg.alinear(tp[a:b], yr[a:b], sp, an, t0)
        if r >= 0.8: tc[a:b] = tp[a:b] - t0 + off
action = OfflineAction(log); T = action.api['ModelConstants'].T_IDXS
nap = {15.0: NapAngle(15.0), 13.3: NapAngle(13.3)}
last = None; n = 0; reset = 1; prev = 0.0
with open(out, 'w') as f:
    for m, values, t in zip(meta, raw, tc):
        if n >= limit: break
        if not math.isfinite(t): last = None; continue
        v = float(sg.interp(sp, t))
        if not math.isfinite(v): last = None; continue
        if last is not None and t - last > sg.GAP_RESET:
            action = OfflineAction(log); nap = {r: NapAngle(r) for r in nap}; last = None; reset = 1; prev = 0.0
        steps = 1 if last is None else max(1, round((t - last) / 0.01))
        means = values[:495].reshape(33, 15)
        act = action.convert((m['generation'], m['capture_ns'], n), means.astype(float), v_ego=v,
                             lat_action_t=sg.LAT_T, long_action_t=sg.LONG_T, time_grid=T)
        for r, a in nap.items():          # controlsd ticks before this plan arrived ran on the previous one
            if steps > 1: a.step(v, prev, steps - 1)
        ang = {r: -a.step(v, float(act.desiredCurvature), 1) for r, a in nap.items()}
        prev = float(act.desiredCurvature)
        c = nap[15.0].curvature
        f.write(' '.join([str(reset), repr(v), str(steps), repr(float(means[0, 14]))] +
                         [repr(float(x)) for x in means[:, 11]] +
                         [repr(float(act.desiredCurvature)), repr(ang[15.0]), repr(ang[13.3]), repr(c)]) + '\n')
        last = t; n += 1; reset = 0
print(n, 'filas ->', out)
