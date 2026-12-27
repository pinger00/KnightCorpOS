#!/bin/sh
# Trae lo que la app necesita y no está en esta rama: la voz sin conexión y el túnel (89 MB, con su huella) y el servidor,
# de donde salen las pantallas del voicebox. Uso: herramientas/piezas.sh [app-binarios.tar.part-00 ya descargado]
set -e
cd "$(dirname "$0")/.."
estan() { [ -f app/src/main/assets/vosk-es/uuid ] && [ -f app/src/main/jniLibs/arm64-v8a/libcloudflared.so ]; }
G=https://github.com/pinger00/KnightCorpOS
if ! estan; then
  P=app-binarios.tar.part-00; U=${PIEZAS_URL:-$G/releases/download/v1.0}
  T=$(mktemp -d "$PWD/.piezas-XXXXXX"); trap 'rm -r "$T"' EXIT
  if [ $# -gt 0 ]; then A=$1; else echo "Bajando $P (89 MB)…"; curl -fL --retry 3 -o "$T/$P" "$U/$P"; A=$T/$P; fi
  curl -fsSL --retry 3 -o "$T/sumas" "$U/SHA256SUMS"
  H=$(awk -v p="$P" '{sub(/^\*/,"",$2)} $2==p {print $1}' "$T/sumas")
  [ -n "$H" ] && [ "$( (sha256sum "$A" 2>/dev/null || shasum -a 256 "$A") | cut -d' ' -f1)" = "$H" ] || { echo "$P no cuadra con su huella: vuelve a bajarlo"; exit 1; }
  mkdir "$T/x"; tar -xf "$A" -C "$T/x" --strip-components=4; cp -R "$T/x/." .
  estan || { echo "El paquete no traía lo esperado"; exit 1; }
fi
[ -f ../server/app/templates/index.html ] || { [ ! -e ../server ] || { echo "../server existe pero no es el servidor de Knight OS"; exit 1; }; git clone -q --depth 1 -b knightos-server "${SERVIDOR_GIT:-$G.git}" ../server; }
echo "Piezas completas"
