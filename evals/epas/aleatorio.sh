#!/bin/bash
# Differential fuzzing: N random simulated EPAS (seeds A..B), each recorded with NAP's own flash_epas.py and replayed
# in Java with random USB fragmentation. Any different write, return code or count is a failure.
set -u
cd "$(dirname "$0")/../.."
B=${PB:-$(cd .. && pwd)}
JDK=$B/jdk-11.0.32.1+1/bin
OUT=build/epas-tests; mkdir -p "$OUT/alea"
"$JDK/javac" -d "$OUT" common/java/ai.flow.common/EpasPanda.java common/java/ai.flow.common/EpasUds.java \
    common/java/ai.flow.common/EpasFlasher.java evals/epas/EpasReplayTest.java || exit 1
one() {
  k=$1; d=$OUT/alea/$k
  SIM=aleatorio SIM_SEED=$k $B/deps/nap-openpilot/.venv/bin/python $B/parche-movil/referencia/grabar_referencia.py "$d" > "$d.ref.txt" 2>&1 || { echo "semilla $k: FALLO al grabar NAP"; tail -3 "$d.ref.txt"; return; }
  if "$JDK/java" -Dfrag.seed=$k -cp "$OUT" EpasReplayTest "$d" $B/parche-movil/nap > "$d.java.txt" 2>&1; then
    echo "semilla $k: OK $(grep -o 'código [0-9]' "$d.java.txt" | tr '\n' ' ')"
  else
    echo "semilla $k: DIFERENTE"; grep -m3 -E "distinta|NAP:|Java:|código|Assertion|Exception" "$d.java.txt"
  fi
  rm -rf "$d"
}
export -f one; export OUT B JDK
seq "${1:-1}" "${2:-20}" | xargs -P "${3:-4}" -I{} bash -c 'one {}'
