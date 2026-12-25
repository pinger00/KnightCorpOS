#!/bin/sh
# NapLateral (Java) against NAP's Python trip. Shadow math only: no CAN, no panda.
set -eu
cd "$(dirname "$0")/../.."
B=${PB:-$(cd .. && pwd)}
JDK=$B/jdk-11.0.32.1+1/bin
OUT=build/nap-lateral-tests; mkdir -p "$OUT"
G=${GOLDEN:-$OUT/golden.txt}
[ -s "$G" ] && [ "$G" -nt evals/nap-lateral/golden.py ] && [ "$G" -nt $B/deps/nap-openpilot/.git/HEAD ] || PYTHONPATH=$B/deps/nap-openpilot $B/deps/nap-openpilot/.venv/bin/python evals/nap-lateral/golden.py \
    "${PLAN:?carpeta plan de un viaje grabado}" "${CAN:?csv de la panda de ese viaje}" "$G"
"$JDK/javac" -d "$OUT" common/java/ai.flow.common/NapLateral.java evals/nap-lateral/NapLateralTest.java
"$JDK/java" -cp "$OUT" NapLateralTest "$G"
D=$OUT/sombra; rm -rf "$D"
"$JDK/javac" -d "$OUT" common/java/ai.flow.common/CanStatus.java common/java/ai.flow.common/NapLateral.java \
    common/java/ai.flow.common/NapSombra.java evals/nap-lateral/NapSombraTest.java
"$JDK/java" -Dprex.napsombra=true -Dprex.napsombra.dir="$D" -cp "$OUT" NapSombraTest "$G"
$B/deps/nap-openpilot/.venv/bin/python - "$D" <<'PY'
import glob, json, sys
r = [json.loads(l) for f in glob.glob(sys.argv[1] + '/*.jsonl') for l in open(f)]
assert len(r) == 1500, len(r)
e = max(abs(x['pedido_deg'] - x['volante_deg']) for x in r)
assert e <= 0.051, e          # the wheel was set to NAP's own 15:1 request, quantized to the EPAS 0.1°
assert all(not x['tx'] and not x['nap_activo'] for x in r)
print(f'NapSombra: {len(r)} líneas, |pedido − volante| máx {e:.3f}° (cuantización EPAS)')
PY
