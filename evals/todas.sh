#!/bin/sh
# Todas las baterías sin coche ni móvil, una tras otra. Obligatorio antes de compilar una versión para publicar.
# Uso: PB=<carpeta de herramientas> evals/todas.sh [<dir-referencia> ...]   (sin referencias, busca las del banco)
set -u
cd "$(dirname "$0")/.."
export PB="${PB:-$(cd .. && pwd)}"; J=$PB/jdk-11.0.32.1+1/bin; mal=0
[ -x "$J/javac" ] || { echo "Falta el JDK 11 en $PB (lo pone el instalador; o indica la carpeta con PB=)"; exit 2; }
if [ $# -eq 0 ]; then
  for d in "$PB"/control-app/referencia/salidas/*/; do [ -f "$d/entradas.csv" ] && [ -f "$d/salidas.jsonl" ] && set -- "$@" "$d"; done
fi
bateria() { n=$1; shift; r=build/bateria-$n.log; mkdir -p build
  if "$@" > "$r" 2>&1; then echo "BIEN   $n"; else echo "FALLA  $n (salida $?): $r"; tail -3 "$r"; mal=1; fi; }
# Clases que ModeloElegido necesita y que la batería de NAP no compila por su cuenta
O=build/nap-control-tests; mkdir -p "$O"
"$J/javac" -d "$O" common/java/ai.flow.common/PrimeraVez.java || exit 1
bateria pares sh evals/temporal-pairing/run.sh
bateria epas sh evals/epas/run.sh
bateria rafagas sh evals/rafagas-npu/run.sh
if [ $# -gt 0 ]; then bateria nap env CLASSPATH="$O" sh evals/nap-control/run.sh "$@"; else echo "SALTA  nap: faltan viajes de referencia"; mal=1; fi
[ $mal -eq 0 ] && echo "TODO BIEN" || echo "HAY FALLOS O PRUEBAS SIN HACER"
exit $mal
