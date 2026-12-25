"""Strict raw vision decoder candidate. No publisher, sockets or actuation.

The caller owns session pairing, clock mapping, current epoch and freshness.
Decoding alone does not qualify a packet for any live consumer.
"""
from dataclasses import dataclass
import ast
import hashlib
import json
import math
from pathlib import Path
import re

import numpy as np

SCHEMA = 'prex-vision1576-0.11.1-v1'
CHECKPOINT = '6a7d09ad-bcc9-43bc-916d-29287e60cee2/200'
NAP = Path(__file__).resolve().parent.parent / 'deps/nap-openpilot'
SLICES = {
    'meta': (0, 55), 'desire_pred': (55, 87), 'pose': (87, 99),
    'wide_from_device_euler': (99, 105), 'road_transform': (105, 117),
    'lane_lines': (117, 645), 'lane_lines_prob': (645, 653),
    'road_edges': (653, 917), 'lead': (917, 1061), 'lead_prob': (1061, 1064),
    'hidden_state': (1064, 1576),
}
INTEGER_FIELDS = ('sequence', 'export_epoch', 'generation', 'camera_context', 'frame_id',
                  'capture_ns', 'observed_ns', 'started_ns', 'finished_ns', 'published_ns')
FIELDS = frozenset(INTEGER_FIELDS) | frozenset((
    'schema', 'checkpoint', 'session', 'wide_input', 'local_clock',
    'capture_clock_verified', 'control_ready', 'values'))


@dataclass(frozen=True)
class VisionPacket:
    session: str
    sequence: int
    export_epoch: int
    generation: int
    camera_context: int
    frame_id: int
    capture_ns: int
    observed_ns: int
    started_ns: int
    finished_ns: int
    published_ns: int
    wide_input: str
    values: tuple

    @property
    def identity(self):
        return (self.session, self.export_epoch, self.generation, self.camera_context,
                self.sequence, self.frame_id, self.capture_ns)

    def raw_float32(self):
        # Return a new owned copy. Parser.softmax mutates its input arrays.
        return np.asarray(self.values, dtype='<f4')


def decode(raw):
    if type(raw) not in (str, bytes) or len(raw) > 100_000:
        raise ValueError('bounded JSON required')

    def pairs(items):
        out = {}
        for k, v in items:
            if k in out:
                raise ValueError('duplicate JSON field')
            out[k] = v
        return out

    def constant(_):
        raise ValueError('nonfinite JSON constant')

    try:
        d = json.loads(raw, object_pairs_hook=pairs, parse_constant=constant)
    except (UnicodeError, RecursionError, json.JSONDecodeError) as exc:
        raise ValueError('malformed bounded JSON') from exc
    if type(d) is not dict or set(d) != FIELDS:
        raise ValueError('explicit exact vision fields required')
    if d['schema'] != SCHEMA or d['checkpoint'] != CHECKPOINT:
        raise ValueError('vision model/schema mismatch')
    if (type(d['session']) is not str or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}', d['session'])
            or d['local_clock'] != 'java_nanoTime' or d['wide_input'] not in ('real', 'synthetic')):
        raise ValueError('source/clock/mode declaration')
    if d['capture_clock_verified'] is not False or d['control_ready'] is not False:
        raise ValueError('cannot assert physical eligibility')
    for k in INTEGER_FIELDS:
        if type(d[k]) is not int or not 0 <= d[k] <= 2**63 - 1:
            raise ValueError('exact nonnegative integer ' + k)
    if not d['sequence'] or not d['export_epoch'] or d['frame_id'] > 2**31 - 1:
        raise ValueError('identity range')
    if not d['observed_ns'] <= d['started_ns'] <= d['finished_ns'] <= d['published_ns']:
        raise ValueError('local stage timeline')
    values = d['values']
    if type(values) is not list or len(values) != 1576:
        raise ValueError('complete vision1576 required')
    for v in values:
        if type(v) not in (int, float) or abs(v) > 3.4028234663852886e38 or not math.isfinite(v):
            raise ValueError('finite float32 values required')
    return VisionPacket(**{k: d[k] for k in INTEGER_FIELDS}, session=d['session'],
                        wide_input=d['wide_input'], values=tuple(values))


def verify_native_sources(base=NAP):
    pins = json.loads(Path(__file__).with_name('native-sources.json').read_text())
    for name, digest in pins.items():
        if hashlib.sha256((Path(base) / name).read_bytes()).hexdigest() != digest:
            raise ValueError('native vision source changed: ' + name)
    return pins


def _selected(path, names, namespace):
    nodes = [n for n in ast.parse(path.read_text()).body
             if isinstance(n, (ast.ClassDef, ast.FunctionDef)) and n.name in names]
    if {n.name for n in nodes} != names:
        raise ValueError('missing native definitions')
    module = ast.fix_missing_locations(ast.Module(body=nodes, type_ignores=[]))
    exec(compile(module, str(path), 'exec'), namespace)


class NativeVisionDecoder:
    def __init__(self):
        self.pins = verify_native_sources()
        api = {'np': np}
        _selected(NAP / 'selfdrive/modeld/constants.py', {'index_function', 'ModelConstants'}, api)
        _selected(NAP / 'selfdrive/modeld/parse_model_outputs.py',
                  {'safe_exp', 'sigmoid', 'softmax', 'Parser'}, api)
        self._parser = api['Parser'](ignore_missing=False)

    def parse(self, packet):
        if not isinstance(packet, VisionPacket):
            raise ValueError('decoded vision packet required')
        raw = packet.raw_float32()
        if raw.shape != (1576,) or not np.isfinite(raw).all():
            raise ValueError('complete finite raw vision required')
        heads = {k: raw[a:b].copy()[None, :] for k, (a, b) in SLICES.items()}
        # Native code unchanged. These outputs are values, not complete Events.
        out = self._parser.parse_vision_outputs(heads)
        if not all(np.isfinite(v).all() for v in out.values()):
            raise ValueError('nonfinite native vision output')
        return out
