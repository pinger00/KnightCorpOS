#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
JDK=${PB:-$(cd .. && pwd)}/jdk-11.0.32.1+1/bin
OUT=build/temporal-pairing-tests
mkdir -p "$OUT"
"$JDK/javac" -cp libs/opencv-nolibs-4.5.1-2.jar -d "$OUT" \
  common/java/ai.flow.common/ShadowUsbBench.java common/java/ai.flow.common/BufferUtils.java common/java/ai.flow.common/FrameRing.java common/java/ai.flow.common/CanStatus.java common/java/ai.flow.common/CarSpeed.java common/java/ai.flow.common/PhoneSpeed.java \
 selfdrive/modeld/java/ai.flow.modeld/FrameCadence.java \
 selfdrive/modeld/java/ai.flow.modeld/TemporalPairContext.java \
 selfdrive/modeld/java/ai.flow.modeld/TemporalPairHistory.java \
 selfdrive/modeld/java/ai.flow.modeld/PipelineTrace.java \
 selfdrive/modeld/java/ai.flow.modeld/CajaNegra.java \
 evals/temporal-pairing/TemporalPairingTest.java evals/temporal-pairing/ReplayTemporalInputs.java \
 evals/temporal-pairing/CajaPairMetadataTest.java evals/temporal-pairing/CajaModosTest.java
"$JDK/java" -cp "$OUT":libs/opencv-nolibs-4.5.1-2.jar TemporalPairingTest
"$JDK/java" -cp "$OUT" ai.flow.modeld.CajaModosTest "$OUT"
"$JDK/java" -cp "$OUT" ai.flow.modeld.CajaPairMetadataTest "$OUT" > "$OUT/blackbox-path.txt"
python3 - "$OUT/blackbox-path.txt" <<'PY'
import json,sys
from pathlib import Path
p=Path(Path(sys.argv[1]).read_text().strip().split('=',1)[1])
rows=[json.loads(s) for s in (p/'frames.jsonl').read_text().splitlines()]
assert [r['frame'] for r in rows]==[4,5,6,7]
assert [r['index'] for r in rows]==list(range(4))
assert all(r['t_ns']-r['narrow_previous_ns']==200000000 and
           r['wide_previous_ns']==r['narrow_previous_ns'] and r['temporal_support'] for r in rows[:3])
assert rows[-1]['narrow_previous_ns']==rows[-1]['wide_previous_ns']==-1
assert rows[-1]['temporal_support'] is False
raw=(p/'frames.bin').read_bytes();plane=6*128*256
assert len(raw)==4*2*plane
for k in range(4):
 assert set(raw[k*2*plane:k*2*plane+plane])=={k+4}
 assert set(raw[k*2*plane+plane:(k+1)*2*plane])=={k+104}
print('PASS: black-box wraparound, exact pair metadata, legacy unknowns and unchanged pixel layout')
PY
