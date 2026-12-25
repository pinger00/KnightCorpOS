import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from vision_contract import CHECKPOINT, NAP, SCHEMA, NativeVisionDecoder, decode, verify_native_sources


def fixture():
    return dict(schema=SCHEMA, checkpoint=CHECKPOINT, session='fixture', sequence=1,
                export_epoch=1, generation=2, camera_context=3, frame_id=4,
                capture_ns=999_000_000_000, observed_ns=100, started_ns=101,
                finished_ns=102, published_ns=103, local_clock='java_nanoTime',
                wide_input='synthetic', capture_clock_verified=False, control_ready=False,
                values=[0.] * 1576)


class VisionContractTests(unittest.TestCase):
    def test_clock_domains_are_not_compared_and_original_times_survive(self):
        p = decode(json.dumps(fixture()))
        self.assertEqual((p.capture_ns, p.observed_ns, p.published_ns), (999_000_000_000, 100, 103))
        self.assertEqual(p.identity, ('fixture', 1, 2, 3, 1, 4, 999_000_000_000))

    def test_bad_local_timeline_and_integer_types(self):
        for key, value in [('started_ns', 99), ('finished_ns', 104), ('sequence', 0),
                           ('export_epoch', 0), ('generation', True), ('frame_id', 2**31),
                           ('capture_ns', 2**63), ('observed_ns', 100.0)]:
            with self.subTest(key=key, value=value):
                d = fixture(); d[key] = value
                with self.assertRaises(ValueError): decode(json.dumps(d))

    def test_no_eligibility_model_or_mode_substitution(self):
        for key, value in [('control_ready', True), ('control_ready', 0),
                           ('capture_clock_verified', True), ('checkpoint', 'other'),
                           ('schema', 'f2-compat'), ('wide_input', 'unknown'),
                           ('local_clock', 'wall_clock'), ('session', 'bad"source')]:
            with self.subTest(key=key):
                d = fixture(); d[key] = value
                with self.assertRaises(ValueError): decode(json.dumps(d))

    def test_missing_or_unknown_fields_and_no_duplicates(self):
        d = fixture(); del d['wide_input']
        with self.assertRaises(ValueError): decode(json.dumps(d))
        d = fixture(); d['timestampEof'] = 100
        with self.assertRaises(ValueError): decode(json.dumps(d))
        raw = json.dumps(fixture())[:-1] + ', "sequence": 2}'
        with self.assertRaisesRegex(ValueError, 'duplicate'): decode(raw)

    def test_partial_nonfinite_boolean_or_overflow_payload(self):
        for values in [[0.] * 1575, [0.] * 1577, [True] + [0.] * 1575,
                       [float('nan')] + [0.] * 1575, [float('inf')] + [0.] * 1575,
                       [3.5e38] + [0.] * 1575, [10**1000] + [0.] * 1575]:
            d = fixture(); d['values'] = values
            with self.assertRaises(ValueError): decode(json.dumps(d))

    def test_malformed_or_nested_json_is_bounded(self):
        for value in [b'\xff', '[]', '{', '['*1200 + '0' + ']'*1200, ' '*100001, None]:
            with self.subTest(value_type=type(value)):
                with self.assertRaises(ValueError): decode(value)

    def test_packet_raw_arrays_are_private_and_float32_bits_survive(self):
        d = fixture(); d['values'][0] = -0.; d['values'][1] = float(np.float32(1e-40))
        p = decode(json.dumps(d))
        first = p.raw_float32(); before = first.tobytes(); first[10] = 100
        self.assertEqual(p.raw_float32().tobytes(), before)
        self.assertEqual(p.raw_float32().view('<u4')[0], 0x80000000)
        with self.assertRaises(AttributeError): p.sequence = 2

    def test_native_decoding_preserves_units_and_original_meta(self):
        d = fixture()
        d['values'][0] = 2.0  # engaged logit, not F2 placeholder
        d['values'][87:99] = [10, 2, 3, .1, .2, .3, 0, 0, 0, 0, 0, 0]
        p = decode(json.dumps(d)); before = p.raw_float32().tobytes()
        out = NativeVisionDecoder().parse(p)
        np.testing.assert_allclose(out['pose'][0, :3], [10, 2, 3], rtol=0, atol=0)
        np.testing.assert_allclose(out['pose'][0, 3:], [.1, .2, .3], rtol=1e-7)
        np.testing.assert_array_equal(out['pose_stds'], np.ones((1, 6)))
        self.assertGreater(float(out['meta'][0, 0]), .88)
        self.assertEqual(out['desire_pred'].shape, (1, 4, 8))
        np.testing.assert_allclose(out['desire_pred'].sum(axis=-1), 1., atol=1e-7)
        self.assertEqual(p.raw_float32().tobytes(), before)

    def test_parser_mutation_cannot_change_next_read(self):
        p = decode(json.dumps(fixture())); decoder = NativeVisionDecoder()
        one = decoder.parse(p); one['hidden_state'][:] = 99; one['desire_pred'][:] = 99
        two = decoder.parse(p)
        np.testing.assert_array_equal(two['hidden_state'], np.zeros((1, 512)))
        np.testing.assert_array_equal(two['desire_pred'], np.full((1, 4, 8), .125))

    def test_native_pin_rejects_a_changed_parser(self):
        pins = verify_native_sources()
        with tempfile.TemporaryDirectory() as directory:
            base = Path(directory)
            for rel in pins:
                p = base / rel; p.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(NAP / rel, p)
            p = base / 'selfdrive/modeld/parse_model_outputs.py'
            p.write_bytes(p.read_bytes() + b'\n# changed\n')
            with self.assertRaisesRegex(ValueError, 'native vision source changed'):
                verify_native_sources(base)


if __name__ == '__main__': unittest.main(verbosity=2)
