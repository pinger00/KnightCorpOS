#!/bin/sh
# Prueba de la grabadora de ráfagas (RafagasNpu). Uso: evals/rafagas-npu/run.sh
set -e
cd "$(dirname "$0")/../.."
PB=${PB:-$(cd .. && pwd)}; J=$PB/jdk-11.0.32.1+1/bin; T=$(mktemp -d)
$J/javac -d $T selfdrive/modeld/java/ai.flow.modeld/RafagasNpu.java evals/rafagas-npu/RafagasNpuTest.java
$J/java -cp $T ai.flow.modeld.RafagasNpuTest
rm -r $T
