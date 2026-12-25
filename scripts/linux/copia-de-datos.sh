#!/usr/bin/env bash
# Copia de lo que es de la persona (recuerdos, ajustes y claves) en un .tgz, antes de desinstalar en Windows.
# KNIGHTOS_COPIA = fichero de destino. Sale con 3 si no hay nada que guardar. Para algo más completo: hacer-kit-privado.sh
set -euo pipefail
: "${KNIGHTOS_COPIA:?falta KNIGHTOS_COPIA}"
cd "$HOME"; hay=()
for f in Documents/KnightOS/prex/server-data Documents/KnightOS/prex/server/.env Documents/KnightOS/.signing \
         Documents/KnightOS/prexpilot-build/prexpilot.keystore .config/knightos .config/prex .config/prexpilot; do
  if [ -e "$f" ]; then hay+=("$f"); fi
done
[ ${#hay[@]} -gt 0 ] || exit 3
systemctl --user stop prex.service 2>/dev/null || true      # para que la base de datos se copie entera
tar -czf "$KNIGHTOS_COPIA" "${hay[@]}"
tar -tzf "$KNIGHTOS_COPIA" >/dev/null      # que se pueda leer entera antes de borrar nada
