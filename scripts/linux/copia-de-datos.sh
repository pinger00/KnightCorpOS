#!/usr/bin/env bash
# Copia de lo que es de la persona (recuerdos, ajustes y claves) en un .tgz, antes de desinstalar en Windows.
# KNIGHTOS_COPIA = fichero de destino. Sale con 3 si no hay nada que guardar. Para algo más completo: hacer-kit-privado.sh
set -euo pipefail
: "${KNIGHTOS_COPIA:?falta KNIGHTOS_COPIA}"
YO=$(dirname "$(readlink -f "$0")"); cd "$HOME"; hay=()
S=Documents/KnightOS/prex/server
# Los recuerdos y los móviles enlazados están en server/data, o donde diga PREX_DATA_DIR; las huellas de voz, en server/instance
d=$(python3 -I "$YO/../../lib/datos.py" "$S"); casa=$(realpath "$HOME"); base=$d/prex.sqlite3
case $d in "$casa"/*) d=${d#"$casa"/};; esac                # fuera de la carpeta personal, con su ruta entera
case $d/ in Documents/KnightOS/prex/server-data/*|"$S"/data/*) d='';; esac      # ya va
for f in Documents/KnightOS/prex/server-data "$S/.env" "$S/data" "$S/instance" "$S/guardian/data" "$S/guardian/work" ${d:+"$d"} Documents/KnightOS/.signing \
         Documents/KnightOS/prexpilot-build/prexpilot.keystore .config/knightos .config/prex .config/prexpilot; do
  if [ -e "$f" ]; then hay+=("$f"); fi
done
[ ${#hay[@]} -gt 0 ] || exit 3
systemctl --user stop prex.service 2>/dev/null || true      # para que la base de datos se copie entera
tar -czf "$KNIGHTOS_COPIA" "${hay[@]}"
dentro=$(tar -tzf "$KNIGHTOS_COPIA")      # que se pueda leer entera antes de borrar nada
# Y que lleve los recuerdos: sin ellos no es una copia, y quien llama no debe borrar nada
if [ -f "$base" ] && ! grep -q '/prex\.sqlite3$' <<<"$dentro"; then echo "La copia no lleva los recuerdos ($base)" >&2; exit 4; fi
