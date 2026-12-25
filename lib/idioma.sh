# Idioma del instalador y de PREX. Se carga con «. lib/idioma.sh» desde instalar-desde-cero.sh y estado.sh.
# Los mensajes se escriben en español entre comillas simples; t() los traduce con conf/idiomas/<idioma>.tsv
# (español <TAB> traducción) y DESPUÉS expande sus variables, así la traducción puede mover las variables.
# Idiomas: castellano y uno por cada conf/idiomas/<código>.tsv. PREX tiene los suyos en server/app/idiomas/.
IDIOMAS_DISPONIBLES=(es); for f in "$AQUI"/conf/idiomas/*.tsv; do IDIOMAS_DISPONIBLES+=("$(basename "$f" .tsv)"); done
IDIOMA=${IDIOMA:-}
declare -A _TR=()

cargar_idioma() {
  _TR=(); local f="$AQUI/conf/idiomas/$IDIOMA.tsv" a b
  [ "$IDIOMA" = es ] || [ ! -f "$f" ] && return 0
  while IFS=$'\t' read -r a b; do [ -n "$a" ] && [ -n "$b" ] && _TR["$a"]=$b; done < "$f"
}

# t 'plantilla con $variables'  -> texto traducido, con las variables del que llama ya expandidas
t() {
  local _p=$1
  [ -n "${_TR[$_p]+x}" ] && _p=${_TR[$_p]}
  eval "printf '%s' \"$_p\""
}
di() { printf '%s\n' "$(t "$1")"; }

# elegir_idioma [interactivo]: --idioma > pregunta (si hay terminal) > el guardado > el del sistema
elegir_idioma() {
  local guardado="$HOME/.config/prex/idioma" defecto=es r
  [ -f "$guardado" ] && defecto=$(cat "$guardado")
  [ -f "$guardado" ] || case "${LANG:-}" in es*|ca*|gl*|eu*) defecto=es;; "") ;; *) defecto=en; [ -f "$AQUI/conf/idiomas/${LANG:0:2}.tsv" ] && defecto=${LANG:0:2};; esac
  if [ -z "$IDIOMA" ] && [ "${1:-}" = interactivo ] && [ -t 0 ] && [ -t 1 ]; then
    local k n=1 cual=1
    printf '\nIdioma / Language:\n'
    for k in "${IDIOMAS_DISPONIBLES[@]}"; do   # el nombre, del .json de ese idioma
      printf '  %s) %s\n' "$n" "$(sed -n 's/^ *"nombre": "\(.*\)",$/\1/p' "$AQUI/conf/idiomas/$k.json" 2>/dev/null | sed -n 1p || true)"
      [ "$k" = "$defecto" ] && cual=$n; n=$((n+1))
    done
    printf '[%s] > ' "$cual"
    read -r r || r=""
    IDIOMA=$defecto; n=1
    for k in "${IDIOMAS_DISPONIBLES[@]}"; do [ "$r" = "$n" ] || [ "${r,,}" = "$k" ] && IDIOMA=$k; n=$((n+1)); done
  fi
  IDIOMA=${IDIOMA:-$defecto}
  case " ${IDIOMAS_DISPONIBLES[*]} " in *" $IDIOMA "*) ;; *) echo "Idioma no disponible / language not available: $IDIOMA (${IDIOMAS_DISPONIBLES[*]})"; exit 2;; esac
  cargar_idioma
}

# Guarda el idioma elegido y lo pone como idioma de PREX (PREX_DEFAULT_LANGUAGE en server/.env)
guardar_idioma() {
  mkdir -p "$HOME/.config/prex"; printf '%s\n' "$IDIOMA" > "$HOME/.config/prex/idioma"
  local env="$HOME/Documents/KnightOS/prex/server/.env"
  [ -f "$env" ] || return 0
  if grep -q '^PREX_DEFAULT_LANGUAGE=' "$env"; then sed -i "s/^PREX_DEFAULT_LANGUAGE=.*/PREX_DEFAULT_LANGUAGE=$IDIOMA/" "$env"
  else printf 'PREX_DEFAULT_LANGUAGE=%s\n' "$IDIOMA" >> "$env"; fi
}
