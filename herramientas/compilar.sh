#!/bin/sh
# Compila PrexPilot desde esta copia (sin capas) y lo firma. El APK lleva el commit en el nombre.
# Uso: herramientas/compilar.sh   (desde la raíz del repositorio)
#      PB=<carpeta> si las herramientas no están en la carpeta de al lado; sin ellas, JAVA_HOME (JDK 11) y ANDROID_HOME.
set -e
PB=${PB:-$(cd "$(dirname "$0")/../.." && pwd)}; export PB
cd "$(dirname "$0")/.."
git diff --quiet && git diff --cached --quiet || { echo "Hay cambios sin commit: primero commit, para que el APK sea reproducible"; exit 1; }
[ -f android/libs/snpe-release.aar ] && [ -f libs/onnxruntime-stripped-1.7.0.jar ] || { echo "Faltan las librerías grandes: herramientas/piezas.sh"; exit 1; }
[ ! -x "$PB/jdk-11.0.32.1+1/bin/java" ] || JAVA_HOME=$PB/jdk-11.0.32.1+1
[ -n "$JAVA_HOME" ] && "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"11\.' || { echo "Hace falta el JDK 11 (JAVA_HOME)"; exit 1; }
[ ! -d "$PB/sdk/platforms" ] || ANDROID_HOME=$PB/sdk
[ -f local.properties ] || [ -d "${ANDROID_HOME:-/no}" ] || { echo "Hace falta el SDK de Android (ANDROID_HOME)"; exit 1; }
export JAVA_HOME; [ -z "$ANDROID_HOME" ] || export ANDROID_HOME
C=$(git rev-parse --short HEAD)
# La misma compilación que todas las versiones probadas en el coche desde noviembre (diagnósticos
# encendidos: DebugService/DebugPanel). La anterior (-PandroidSlim -PprexDiagnostics=false) los apagaba.
# RED=1 la primera vez, para que gradle baje sus dependencias.
[ -n "$RED" ] && RED= || RED=--offline
./gradlew $RED -q :android:assembleRelease
mkdir -p salida; S=android/build/outputs/apk/release/android-release-unsigned.apk
if [ -f "$PB/prexpilot.keystore" ] && [ -f "$HOME/.config/prexpilot/firma.pass" ]; then
  python3 herramientas/firmar.py $S "salida/PrexPilot-$C.apk"; A=salida/PrexPilot-$C.apk
else cp $S "salida/PrexPilot-$C-sin-firmar.apk"; A=salida/PrexPilot-$C-sin-firmar.apk; echo "Sin llave de firma: el móvil no lo instalará hasta que lo firmes (COMPILAR.md)"; fi
sha256sum "$A"
