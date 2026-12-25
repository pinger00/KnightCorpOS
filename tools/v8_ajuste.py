"""Fits the FUEL V8's sound parameters (V8_TUNE in app/static/audio/v8-worklet.js) to a real recording's idle:
band balance (20 Hz-8 kHz, 7 bands) and engine-order profile (orders 1-16 of rpm/120). Claude. python
tools/v8_ajuste.py referencia.raw inicio fin rpm_referencia [iteraciones] (raw = mono f32le 48 kHz) The
reference stays out of the repository (Freesound preview, only to compare)."""
import json, os, random, subprocess, sys, tempfile
import numpy as np

FS = 48000
BANDS = [(20, 60), (60, 120), (120, 250), (250, 500), (500, 1000), (1000, 2000), (2000, 8000)]
RANGES = dict(bankR=(0.3, 1.0), hpHz=(30, 75), bodyHz=(55, 115), bodyQ=(0.5, 2.5), bodyGain=(0.2, 2.5), lpGain=(0.15, 2.5), fb=(0.05, 0.6), pulseIdleMs=(2, 14), roughIdle=(0.05, 0.6))
HERE = os.path.dirname(os.path.abspath(__file__))


def spec(x):
    n = 65536; w = np.hanning(n); P = None
    for i in range(0, len(x) - n, n // 4):
        s = np.abs(np.fft.rfft(x[i:i + n] * w)) ** 2
        P = s if P is None else P + s
    return np.fft.rfftfreq(n, 1 / FS), P


def features(x, rpm=None):
    fr, P = spec(x)
    m = (fr > 20) & (fr < 8000); tot = P[m].sum()
    bands = [10 * np.log10(P[(fr >= lo) & (fr < hi)].sum() / tot) for lo, hi in BANDS]
    if rpm is None:
        mm = (fr > 40) & (fr < 80); rpm = fr[mm][np.argmax(P[mm])] * 15
    o = []
    for k in range(1, 17):
        mm = (fr > k * rpm / 120 - 0.6) & (fr < k * rpm / 120 + 0.6); o.append(10 * np.log10(P[mm].max() + 1e-30))
    r = max(o)
    return np.array(bands), np.maximum(np.array(o) - r, -45), rpm


def render(tune):
    with tempfile.TemporaryDirectory() as d:
        g = os.path.join(d, "g.json"); w = os.path.join(d, "s.wav")
        open(g, "w").write("[[0,0,0],[12,0,0]]")
        subprocess.run(["node", os.path.join(HERE, "v8_demo.cjs"), w, g], check=True, capture_output=True,
                       env=dict(os.environ, V8_TUNE=json.dumps(tune)))
        x = np.frombuffer(open(w, "rb").read()[44:], np.int16).astype(np.float32) / 32768
    return x[4 * FS:11 * FS]


def main():
    ref = np.fromfile(sys.argv[1], np.float32)[int(float(sys.argv[2]) * FS):int(float(sys.argv[3]) * FS)]
    rb, ro, _ = features(ref, float(sys.argv[4]))
    its = int(sys.argv[5]) if len(sys.argv) > 5 else 60
    score = lambda t: (lambda b, o, _: float(np.sum((b - rb) ** 2) + 0.5 * np.sum((o - ro) ** 2) / 16))(*features(render(t)))
    random.seed(23)
    best = {k: v for k, v in json.loads(subprocess.run(['node', '-e', 'process.stdout.write(JSON.stringify(require(process.argv[1]).V8_TUNE))', os.path.join(HERE, '..', 'app', 'static', 'audio', 'v8-worklet.js')], capture_output=True, text=True).stdout).items()}
    bs = score(best)
    print("inicial", round(bs, 1), flush=True)
    for i in range(its):
        t = {k: min(hi, max(lo, best[k] + random.gauss(0, (hi - lo) * (0.25 if i < its // 2 else 0.08)))) for k, (lo, hi) in RANGES.items()}
        s = score(t)
        if s < bs:
            bs, best = s, t
            print(i, round(bs, 1), {k: round(v, 2) for k, v in best.items()}, flush=True)
    b, o, rpm = features(render(best))
    print(json.dumps({"tune": {k: round(v, 3) for k, v in best.items()}, "puntos": round(bs, 1),
                      "bandas_ref": np.round(rb, 1).tolist(), "bandas_sint": np.round(b, 1).tolist(),
                      "ordenes_ref": np.round(ro).astype(int).tolist(), "ordenes_sint": np.round(o).astype(int).tolist()}))


if __name__ == "__main__":
    main()
