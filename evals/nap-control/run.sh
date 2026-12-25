#!/bin/sh
# NapControl (Java) = NAP sin tocar (oráculo en el PC), ciclo a ciclo y byte a byte, sobre viajes reales del conductor.
# Uso: run.sh <dir-referencia> [...] (cada dir con entradas.csv + salidas.jsonl de control-app/referencia/oraculo.py)
set -eu
cd "$(dirname "$0")/../.."
B=${PB:-$(cd .. && pwd)}
JDK=$B/jdk-11.0.32.1+1/bin
OUT=build/nap-control-tests; mkdir -p "$OUT"
"$JDK/javac" -d "$OUT" common/java/ai.flow.common/nap/*.java common/java/ai.flow.common/NapLateral.java common/java/ai.flow.common/PhoneImu.java common/java/ai.flow.common/PhoneSpeed.java evals/nap-control/NapControlParityTest.java evals/crucero-rapido/SimCamion.java evals/nap-control/NapDriverTest.java evals/nap-control/NapWakeTest.java evals/nap-control/NapConducirTest.java evals/nap-control/NapDesireTest.java evals/nap-control/NapThermalTest.java evals/nap-control/NapHandsTest.java evals/nap-control/CruiseSetTest.java evals/nap-control/EpasVigiaTest.java evals/nap-control/NapParamsTest.java evals/nap-control/NapLateralLpTest.java evals/nap-control/NapParamsGuardTest.java common/java/ai.flow.common/ChargeWatch.java evals/nap-control/ChargeWatchTest.java common/java/ai.flow.common/ModeloElegido.java evals/nap-control/ScarabTest.java selfdrive/modeld/java/ai.flow.modeld/PublishedPolicySnapshot.java selfdrive/modeld/java/ai.flow.modeld/PolicyDisplayBridge.java selfdrive/modeld/java/ai.flow.modeld/PolicyDisplayPath.java selfdrive/modeld/java/ai.flow.modeld/PlanEpochGate.java evals/nap-control/LineaAzulTest.java evals/nap-control/NapCruceroTest.java evals/nap-control/NapScarabTest.java evals/nap-control/CcGuardaTest.java selfdrive/modeld/java/ai.flow.modeld/JavaCalibrator.java selfdrive/modeld/java/ai.flow.modeld/RodarGravedad.java evals/nap-control/CalibracionListaTest.java evals/nap-control/RodarTest.java evals/nap-control/VolanteRectoTest.java evals/nap-control/CruceroActuaTest.java evals/nap-control/ai/flow/common/nap/ReplayCadena.java evals/nap-control/CruceroCadenaTest.java evals/crucero-rapido/AccRegistroTest.java evals/nap-control/PalancaFrescaTest.java evals/nap-control/CentradoTest.java
for d in "$@"; do "$JDK/java" -cp "$OUT" NapControlParityTest "$d"; done
"$JDK/java" -cp "$OUT" NapDriverTest "$1"
"$JDK/java" -cp "$OUT" NapWakeTest
"$JDK/java" -cp "$OUT" CalibracionListaTest
"$JDK/java" -cp "$OUT" RodarTest || exit 1
"$JDK/java" -cp "$OUT" VolanteRectoTest || exit 1
"$JDK/java" -cp "$OUT" CruceroActuaTest
"$JDK/java" -cp "$OUT" CruceroCadenaTest || exit 1
"$JDK/java" -Dprex.crucero.rapido=false -cp "$OUT" SimCamion test || exit 1
"$JDK/java" -cp "$OUT" AccRegistroTest || exit 1
"$JDK/java" -cp "$OUT" ai.flow.common.nap.PalancaFrescaTest || exit 1
"$JDK/java" -cp "$OUT" ai.flow.common.nap.CentradoTest || exit 1
"$JDK/java" -cp "$OUT" ai.flow.common.nap.CcGuardaTest
"$JDK/java" -cp "$OUT" ScarabTest
"$JDK/java" -cp "$OUT" ai.flow.modeld.LineaAzulTest
"$JDK/java" -cp "$OUT" NapConducirTest
"$JDK/java" -cp "$OUT" NapThermalTest
"$JDK/java" -cp "$OUT" NapHandsTest
"$JDK/java" -cp "$OUT" CruiseSetTest evals/nap-control/datos/crucero-fijada.csv
"$JDK/java" -cp "$OUT" EpasVigiaTest evals/nap-control/datos/epas-suelta.csv.gz
"$JDK/java" -cp "$OUT" NapCruceroTest evals/nap-control/datos/crucero-tramos.csv.gz
# Paramsd: NapParams = VehicleParamsLearner de NAP sin tocar (control-app/paramsd/referencia.py, un viaje grabado)
gzip -dc $(ls $B/control-app/paramsd/referencia*.csv.gz) > "$OUT/paramsd-ref.csv"
"$JDK/java" -cp "$OUT" NapParamsTest "$OUT/paramsd-ref.csv"
"$JDK/java" -cp "$OUT" NapParamsGuardTest
"$JDK/java" -cp "$OUT" ChargeWatchTest
# controlsd con liveParameters aprendidos (control-app/paramsd/lateral_lp_ref.py, semilla 1)
gzip -dc $B/control-app/paramsd/lateral-lp-semilla1.csv.gz > "$OUT/lateral-lp.csv"
"$JDK/java" -cp "$OUT" NapLateralLpTest "$OUT/lateral-lp.csv"
# DesireHelper: NAP sin tocar (control-app/referencia/desire_ref.py, semillas 1-3, 40000 pasos) contra NapDesire
for s in 1 2 3; do
  [ -f "$OUT/desire-$s.csv" ] || (cd $B/deps/nap-openpilot && PYTHONPATH=.:opendbc_repo .venv/bin/python ../../control-app/referencia/desire_ref.py "$OLDPWD/$OUT/desire-$s.csv" $s 40000 >/dev/null 2>&1)
done
"$JDK/java" -cp "$OUT" NapDesireTest "$OUT"/desire-*.csv
