#!/usr/bin/env bash
# Arma los paquetes de la Release (modelos y binarios fuera de git) en una carpeta, troceados a 1,9 GB
# (GitHub no acepta ficheros de más de 2 GB en una Release) y con SHA256SUMS.
# Uso: scripts/preparar-release.sh <carpeta-destino> [paquete ...]
# Después: subir el contenido de la carpeta a una Release (a mano en la web, o con «gh release upload»).
set -euo pipefail
AQUI=$(cd "$(dirname "$0")/.." && pwd)
DEST=${1:?Uso: preparar-release.sh <carpeta-destino> [paquete ...]}; shift || true
QUIERO=("$@")
mkdir -p "$DEST"; DEST=$(cd "$DEST" && pwd)
NAP="$HOME/Documents/KnightOS/prexpilot-build/nap-java"
# Están en BINARIOS.sha256 pero no hacen falta para compilar ni para conducir (y a veces faltan).
NO_HACEN_FALTA='laika_repo/examples/|panda/docs/|selfdrive/assets/videos/|selfdrive/boardd/tests/|system/hardware/tici/'

quiere() { [ ${#QUIERO[@]} -eq 0 ] && return 0; local q; for q in "${QUIERO[@]}"; do [ "$q" = "$1" ] && return 0; done; return 1; }

declare -A LISTA
while read -r paquete ruta; do
  [[ -z "$paquete" || "$paquete" == \#* ]] && continue
  LISTA[$paquete]+="$ruta"$'\n'
done < "$AQUI/conf/release.conf"

for paquete in "${!LISTA[@]}"; do
  quiere "$paquete" || continue
  lista=$(mktemp)
  if [ "$paquete" = prexpilot-binarios ]; then
    (cd "$NAP" && sha256sum -c --quiet BINARIOS.sha256 2>/dev/null | grep -vE "$NO_HACEN_FALTA" || true) | grep . && { echo "  binarios de PrexPilot que no cuadran (arriba)"; exit 1; }
    awk '{print $2}' "$NAP/BINARIOS.sha256" | grep -vE "$NO_HACEN_FALTA" | sed "s#^\./#Documents/KnightOS/prexpilot-build/nap-java/#" > "$lista"
    echo "Documents/KnightOS/prexpilot-build/nap-java/BINARIOS.sha256" >> "$lista"
  else
    printf '%s' "${LISTA[$paquete]}" | while read -r r; do [ -n "$r" ] && echo "$r"; done > "$lista"
  fi
  while read -r r; do [ -e "$HOME/$r" ] || { echo "  falta $HOME/$r"; exit 1; }; done < "$lista"
  echo "== $paquete ($(cd "$HOME" && du -chL $(cat "$lista") | tail -1 | cut -f1))"
  rm -f "$DEST/$paquete".tar.part-*
  # Sin comprimir: los modelos ya no se comprimen y así el desempaquetado es rápido.
  tar -C "$HOME" --owner=0 --group=0 -cf - -T "$lista" | split -b 1900M -d -a 2 - "$DEST/$paquete.tar.part-"
  rm -f "$lista"
done

(cd "$DEST" && sha256sum *.tar.part-* > SHA256SUMS)
echo "Listo en $DEST:"; ls -lh "$DEST" | awk 'NR>1{print "  "$5"  "$9}'
