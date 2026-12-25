#!/bin/sh
# Compila PrexPilot desde esta copia (sin capas) y lo firma. El APK lleva el commit en el nombre.
# Uso: herramientas/compilar.sh   (desde la raíz del repositorio)
set -e
PB=${PB:-$(cd "$(dirname "$0")/../.." && pwd)}
cd "$(dirname "$0")/.."
git diff --quiet && git diff --cached --quiet || { echo "Hay cambios sin commit: primero commit, para que el APK sea reproducible"; exit 1; }
C=$(git rev-parse --short HEAD)
# La misma compilación que todas las versiones probadas en el coche desde noviembre (diagnósticos
# encendidos: DebugService/DebugPanel). La anterior (-PandroidSlim -PprexDiagnostics=false) los apagaba.
JAVA_HOME=$PB/jdk-11.0.32.1+1 ./gradlew --offline -q :android:assembleRelease
mkdir -p salida
python3 herramientas/firmar.py android/build/outputs/apk/release/android-release-unsigned.apk "salida/PrexPilot-$C.apk"
sha256sum "salida/PrexPilot-$C.apk"
