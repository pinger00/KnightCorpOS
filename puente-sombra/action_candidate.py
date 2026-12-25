"""Offline semantic conversion experiment. No sockets, publishing, USB or CAN.

Loads only pure code from the inspected NAP checkout, without importing modeld
(which would initialize an inference device). It receives the full 33x15 policy
means, not a Java wire message that has already omitted required fields.
It is NOT the live P30 adapter or proof of clock/axis/vehicle compatibility.
"""
import ast
import hashlib
import json
import math
from pathlib import Path
import numpy as np

NAP=Path(__file__).resolve().parent.parent/'deps/nap-openpilot'

def verify_native_sources(base=None):
    """Fail rather than silently evaluate a different native conversion."""
    base=NAP if base is None else Path(base)
    pins=json.loads(Path(__file__).with_name('native-sources.json').read_text())
    for name,digest in pins.items():
        path=base/name
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=digest:
            raise ValueError('native source changed; review and re-pin before use: '+name)
    return pins

def selected(path,names,ns):
    tree=ast.parse(path.read_text())
    nodes=[]
    for n in tree.body:
        targets={t.id for t in n.targets if isinstance(t,ast.Name)} if isinstance(n,ast.Assign) else set()
        if (isinstance(n,(ast.FunctionDef,ast.ClassDef)) and n.name in names) or targets & names:nodes.append(n)
    module=ast.Module(body=[ast.ImportFrom(module='__future__',names=[ast.alias(name='annotations')],level=0),*nodes],type_ignores=[])
    exec(compile(ast.fix_missing_locations(module),str(path),'exec'),ns)


def load(log):
    verify_native_sources()
    ns={'np':np,'log':log}
    selected(NAP/'common/realtime.py',{'DT_CTRL','DT_MDL'},ns)
    selected(NAP/'selfdrive/modeld/constants.py',{'index_function','ModelConstants','Plan'},ns)
    selected(NAP/'selfdrive/controls/lib/drive_helpers.py',
             {'MIN_SPEED','smooth_value','get_accel_from_plan','curv_from_psis','get_curvature_from_plan'},ns)
    selected(NAP/'selfdrive/modeld/modeld.py',
             {'LAT_SMOOTH_SECONDS','LONG_SMOOTH_SECONDS','MIN_LAT_CONTROL_SPEED','get_action_from_model'},ns)
    return ns


class OfflineAction:
    def __init__(self,log):
        self.api=load(log)
        self.previous=log.ModelDataV2.Action()
        self.last_identity=None

    def reset(self):
        self.previous=self.api['log'].ModelDataV2.Action()
        self.last_identity=None

    def convert(self,identity,means,*,v_ego,lat_action_t,long_action_t,time_grid):
        """Caller supplies actual CAN speed/delay context; no inferred defaults.
        Every distinct plan is processed once; source reset requires explicit
        reset and renewed higher-level pairing/qualification outside this tool.
        """
        if type(identity) is not tuple or not identity or identity==self.last_identity:
            raise ValueError('new immutable plan identity required')
        for value in (v_ego,lat_action_t,long_action_t):
            if type(value) not in (float,int) or not math.isfinite(value):raise ValueError('finite measured context')
        if v_ego<0 or lat_action_t<=0 or long_action_t<=0:raise ValueError('speed/delay context')
        expected=np.asarray(self.api['ModelConstants'].T_IDXS)
        times=np.asarray(time_grid,dtype=float)
        if times.shape!=(33,) or not np.all(np.isfinite(times)) or not np.allclose(times,expected,rtol=0,atol=1e-6):
            raise ValueError('model time grid mismatch')
        if max(lat_action_t,long_action_t)>times[-1]:raise ValueError('action outside prediction horizon')
        plan=np.asarray(means,dtype=float)
        if plan.shape!=(33,15) or not np.all(np.isfinite(plan)):raise ValueError('complete finite 33x15 means required')
        action=self.api['get_action_from_model']({'plan':plan[np.newaxis,...]},self.previous,
                                               lat_action_t,long_action_t,v_ego)
        if not all(math.isfinite(x) for x in (action.desiredCurvature,action.desiredAcceleration)):
            raise ValueError('non-finite converted action')
        self.previous=action;self.last_identity=identity
        return action
