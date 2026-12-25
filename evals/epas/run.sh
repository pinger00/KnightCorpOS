#!/bin/sh
# EpasFlasher (Java) = NAP's flash_epas.py (Python), transfer by transfer, against a simulated EPAS. Nothing real.
set -eu
cd "$(dirname "$0")/../.."
B=${PB:-$(cd .. && pwd)}
JDK=$B/jdk-11.0.32.1+1/bin
OUT=build/epas-tests; mkdir -p "$OUT"
"$JDK/javac" -d "$OUT" common/java/ai.flow.common/EpasPanda.java common/java/ai.flow.common/EpasUds.java \
    common/java/ai.flow.common/EpasFlasher.java common/java/ai.flow.common/EpasGuard.java \
    common/java/ai.flow.common/EpasCoche.java common/java/ai.flow.common/EpasPasos.java common/java/ai.flow.common/EpasEnsayo.java \
    common/java/ai.flow.common/PandaPrograma.java evals/epas/PandaProgramaTest.java evals/epas/EpasGuiadoTest.java evals/epas/EpasReplayTest.java evals/epas/EpasGuardTest.java evals/epas/EpasTransportTest.java
"$JDK/java" -cp "$OUT" EpasTransportTest
"$JDK/java" -cp "$OUT" ai.flow.common.PandaProgramaTest android/res/raw evals/epas/panda-referencia
"$JDK/java" -cp "$OUT" EpasGuardTest $B/deps/nap-openpilot/scripts/nap/firmware/epas-firmware-0x7000-0x45fff.bin
"$JDK/java" -cp "$OUT" ai.flow.common.EpasGuiadoTest $B/deps/nap-openpilot/scripts/nap/firmware/epas-firmware-0x7000-0x45fff.bin android/res/raw/epas_bootloader.bin
for sim in base bs0 bs2 otra-epas clave-mal sid-mal sid-mal-36 bloque-mal; do
  echo "== EPAS simulada: $sim"
  REF=$OUT/referencia-$sim
  SIM=$sim $B/deps/nap-openpilot/.venv/bin/python $B/parche-movil/referencia/grabar_referencia.py "$REF"
  "$JDK/java" -cp "$OUT" EpasReplayTest "$REF" $B/parche-movil/nap
done
