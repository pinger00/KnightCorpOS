#!/usr/bin/env bash
# En Windows: los modelos de Knight OS viven en el LM Studio de su Linux. Esto los copia también al LM Studio de Windows.
#   MODELOS_WINDOWS=/mnt/c/Users/yo/.lmstudio/models modelos-a-windows.sh [--cuanto]
# --cuanto: solo dice cuántos GB faltan por copiar (0 = nada). Lo que ya está, con el mismo tamaño, se salta.
set -euo pipefail
O="$HOME/.lmstudio/models"; D=${MODELOS_WINDOWS:?falta MODELOS_WINDOWS}; faltan=(); total=0
[ -d "$O" ] || { [ "${1:-}" != --cuanto ] || echo 0; exit 0; }
while IFS= read -r -d '' f; do
  r=${f#"$O"/}; n=$(stat -Lc %s "$f")
  if [ "$(stat -c %s "$D/$r" 2>/dev/null || echo no)" != "$n" ]; then faltan+=("$r"); total=$((total + n)); fi
done < <(find -L "$O" -type f \( -iname '*.gguf' -o -iname '*.json' \) -print0)
if [ "${1:-}" = --cuanto ]; then echo $(((total + 999999999) / 1000000000)); exit 0; fi
libre=$(($(df --output=avail -B1 "$(dirname "$(dirname "$D")")" | tail -1)))
[ "$libre" -gt $((total + 5000000000)) ] || { echo "No caben: hacen falta $((total / 1000000000 + 5)) GB libres y hay $((libre / 1000000000))"; exit 4; }
for r in "${faltan[@]}"; do
  echo "  $r"; mkdir -p "$D/$(dirname "$r")"
  # con otro nombre hasta que está entero: LM Studio no debe ver un modelo a medias
  cp -L "$O/$r" "$D/$r.copiando" && mv "$D/$r.copiando" "$D/$r" || { rm -f "$D/$r.copiando"; echo "  no se ha podido copiar $r"; exit 5; }
done
