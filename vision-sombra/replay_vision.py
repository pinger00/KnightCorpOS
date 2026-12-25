"""Cross-language raw vision replay. Real raw values; fixture host stages/IDs.

No inference, hardware, transport service or NAP Event. Output file must be new.
"""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

import numpy as np

from vision_contract import NativeVisionDecoder, SLICES, decode


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(manifest_path, layout_path, java_home, output):
    if output.exists():
        raise ValueError('output exists; preserve the previous receipt')
    source = Path(__file__).resolve().parent
    layout = json.loads(layout_path.read_text())['v0.11.1-driving_vision.onnx']
    ranges = {k: tuple(v[:2]) for k, v in layout['slices'].items() if k != 'pad'}
    if ranges != SLICES:
        raise ValueError('external checkpoint layout differs from decoder')
    manifest = json.loads(manifest_path.read_text())
    decoder = NativeVisionDecoder()
    frames = []; sources = []
    with tempfile.TemporaryDirectory(prefix='vision-snapshot-') as temp:
        temp = Path(temp); inputs = temp / 'input.txt'; encoded = temp / 'encoded.jsonl'
        with inputs.open('w') as stream:
            for window in manifest['results']:
                directory = Path(window['directory'])
                raw_path, index_path = directory / 'vision.bin', directory / 'vision.jsonl'
                for name in ('vision.bin', 'vision.jsonl'):
                    if digest(directory / name) != window['source_sha256'][name]:
                        raise ValueError('recorded source changed: ' + str(directory / name))
                sources.append(dict(directory=str(directory), vision_bin_sha256=digest(raw_path),
                                    vision_jsonl_sha256=digest(index_path)))
                raw = np.memmap(raw_path, dtype='<f4', mode='r')
                for line in index_path.read_text().splitlines():
                    m = json.loads(line)
                    if m['floats'] != 1576 or m['offset'] % 4:
                        raise ValueError('record layout')
                    at = m['offset'] // 4
                    values = raw[at:at + 1576].copy()
                    if values.shape != (1576,) or not np.isfinite(values).all():
                        raise ValueError('partial/nonfinite recorded frame')
                    frames.append((values, m['t_ns']))
                    # Only t_ns/raw bits/recorded epoch originate in the file.
                    # Java host stages and frame ID are fixture values, not measurements.
                    fixture_frame = len(frames) - 1
                    fields = [str(m['t_ns']), str(m['epoch']), str(fixture_frame), '0']
                    fields.extend(format(int(x), 'x') for x in values.view('<u4'))
                    stream.write(' '.join(fields) + '\n')
        classes = temp / 'classes'
        subprocess.run([str(java_home / 'bin/javac'), '-d', str(classes),
                        str(source / 'java/ai/flow/modeld/PublishedVisionSnapshot.java'),
                        str(source / 'tests/VisionRoundTrip.java')], check=True)
        with inputs.open('rb') as src, encoded.open('wb') as dst:
            subprocess.run([str(java_home / 'bin/java'), '-cp', str(classes), 'VisionRoundTrip'],
                           stdin=src, stdout=dst, check=True)
        count = heads_count = total_bytes = 0; max_size = 0
        decoded_frames = encoded.read_text().splitlines()
        if len(decoded_frames) != len(frames):
            raise AssertionError('dropped/extra cross-language frames')
        for i, (wire, (original, capture_ns)) in enumerate(zip(decoded_frames, frames)):
            packet = decode(wire)
            if packet.capture_ns != capture_ns or packet.frame_id != i:
                raise AssertionError('identity changed')
            if packet.raw_float32().tobytes() != original.tobytes():
                raise AssertionError('raw float32 bits changed')
            result = decoder.parse(packet)
            # Independent slicing from original checkpoint metadata, bypassing
            # the Java wire and this candidate's head slicing.
            baseline_heads = {k: original[slice(*v)].copy()[None, :]
                              for k, v in layout['slices'].items() if k != 'pad'}
            baseline = decoder._parser.parse_vision_outputs(baseline_heads)
            if set(result) != set(baseline):
                raise AssertionError('head set changed')
            for name in result:
                if result[name].shape != baseline[name].shape or result[name].tobytes() != baseline[name].tobytes():
                    raise AssertionError('native head differs: ' + name)
                heads_count += 1
            size = len(wire.encode()) + 1
            total_bytes += size; max_size = max(max_size, size); count += 1
        receipt = dict(scope='Java snapshot JSON -> strict PC decoder -> native vision parser',
                       recorded_frames=count, complete_raw_bit_matches=count,
                       native_head_arrays_equal=heads_count,
                       encoded_bytes=total_bytes, max_encoded_frame_bytes=max_size,
                       raw_frame_bytes=1576*4,
                       fixture_fields=['session', 'frame_id', 'camera_context', 'wide_input',
                                       'observed_ns', 'started_ns', 'finished_ns', 'published_ns'],
                       capture_clock_verified=False, physical_latency_measured=False,
                       installed=False, control_ready=False,
                       source_manifest_sha256=digest(manifest_path),
                       source_layout_sha256=digest(layout_path),
                       source_files=sources, native_sources=decoder.pins,
                       code_sha256={str(p.relative_to(source)): digest(p)
                                    for p in sorted(source.rglob('*')) if p.is_file()
                                    and p.suffix in ('.java', '.py', '.json') and '__pycache__' not in p.parts})
        with output.open('x') as stream:
            json.dump(receipt, stream, indent=2); stream.write('\n')
        print(json.dumps({k:receipt[k] for k in ('recorded_frames','complete_raw_bit_matches',
              'native_head_arrays_equal','max_encoded_frame_bytes','control_ready')}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', type=Path, required=True)
    parser.add_argument('--layout', type=Path, required=True)
    parser.add_argument('--java-home', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    a = parser.parse_args()
    run(a.manifest.resolve(), a.layout.resolve(), a.java_home.resolve(), a.output.resolve())
