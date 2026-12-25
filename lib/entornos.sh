llenando_sin() {   # llenando_sin <nombre>: estamos llenando el almacén y aún no lo tiene (hay que traerlo igual)
  [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ] && [ ! -f "$KNIGHTOS_ALMACEN/$1" ]
}
# Un entorno a medias (corte, falta de red) no cuenta como instalado: la marca se quita solo al terminar bien
entorno_nuevo() { [ -e "$1/.instalando" ] && rm -rf "$1"; [ ! -x "$1/bin/python" ] || return 1; "$PY" -m venv "$1" && : > "$1/.instalando" || { di '  no se pudo crear el entorno de Python'; exit 1; }; }
entorno_listo() { rm -f "$1/.instalando"; }
pip_instalar() {  # pip_instalar <venv> <nombre> <requirements...>: del almacén (wheels/<nombre>) si está, sin red
  local venv=$1 nom=$2 a w=""; shift 2
  # /tmp está en la RAM en Debian 13: PyTorch con CUDA no cabe ahí
  local TMPDIR="$HOME/.cache/knightos/tmp"; mkdir -p "$TMPDIR"; export TMPDIR
  local reqs=(); for r in "$@"; do reqs+=(-r "$r"); done
  for a in "${ALMACENES[@]}"; do [ -d "$a/wheels/$nom" ] && { w="$a/wheels/$nom"; break; }; done
  if [ -z "$w" ] && [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ]; then
    # para el kit: se baja todo y luego se instala SIN red desde ahí (así se prueba que el almacén está completo)
    w="$KNIGHTOS_ALMACEN/wheels/$nom"
    "$venv/bin/pip" download -q -d "$w" "${reqs[@]}" || return 1
    # Las que vienen como código fuente se compilan ya (sin red no habría setuptools ni wheel para hacerlo)
    local f; for f in "$w"/*.tar.gz "$w"/*.zip; do
      [ -f "$f" ] || continue
      "$venv/bin/pip" wheel -q --no-deps -w "$w" "$f" && rm -f "$f" || return 1
    done
  fi
  if [ -n "$w" ]; then
    # «paquete @ git+https://…» se pide por su nombre: el almacén ya lo tiene compilado de ese mismo commit
    local sin=() r i=0; for r in "$@"; do i=$((i+1)); sed -E 's/^([A-Za-z0-9_.-]+) @ .*/\1/' "$r" > "$TMPDIR/req-$i.txt"; sin+=(-r "$TMPDIR/req-$i.txt"); done
    "$venv/bin/pip" install -q --no-index --find-links "$w" "${sin[@]}"
  else "$venv/bin/pip" install -q --upgrade pip && "$venv/bin/pip" install -q "${reqs[@]}"; fi
}
