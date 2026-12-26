#!/bin/sh
# Trae las librerías grandes que no caben en git (671 MB), comprueba su huella y las deja en su sitio.
# Uso: herramientas/piezas.sh [prexpilot-binarios.tar.part-00 ya descargado]
set -e
cd "$(dirname "$0")/.."
SOBRAN='laika_repo/examples/|panda/docs/|selfdrive/assets/videos/|selfdrive/boardd/tests/|system/hardware/tici/'   # no hacen falta para compilar
faltan() { grep -vE "$SOBRAN" BINARIOS.sha256 | LC_ALL=C sha256sum -c --quiet - 2>/dev/null | sed 's/: .*//'; }
[ -n "$(faltan)" ] || { echo "Las piezas ya están"; exit 0; }
P=prexpilot-binarios.tar.part-00; U=${PIEZAS_URL:-https://github.com/pinger00/KnightCorpOS/releases/download/v1.0}
T=$(mktemp -d "$PWD/.piezas-XXXXXX"); trap 'rm -r "$T"' EXIT
if [ $# -gt 0 ]; then A=$1; else echo "Bajando $P (671 MB)…"; curl -fL --retry 3 -o "$T/$P" "$U/$P"; A=$T/$P; fi
curl -fsSL --retry 3 -o "$T/sumas" "$U/SHA256SUMS"
H=$(awk -v p="$P" '{sub(/^\*/,"",$2)} $2==p {print $1}' "$T/sumas")
[ -n "$H" ] && [ "$(sha256sum "$A" | cut -d' ' -f1)" = "$H" ] || { echo "$P no cuadra con su huella: vuelve a bajarlo"; exit 1; }
tar -xf "$A" -C "$T" --strip-components=4
rm -f "$T/BINARIOS.sha256" "$T/sumas" "$T/$P"
cp -R "$T/." .
F=$(faltan); [ -z "$F" ] || { echo "Siguen faltando:"; echo "$F"; exit 1; }
echo "Piezas completas"
