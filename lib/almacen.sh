# Almacén: todo lo que se baja de internet puede venir ya de una carpeta (USB, disco o los paquetes
# knightos-module-*, que lo dejan en /opt/knightos/almacen). Sin internet se instala igual.
# KNIGHTOS_ALMACEN=<carpeta> añade otra; con KNIGHTOS_LLENAR=1 lo que se baja se guarda allí (para hacer el kit).
ALMACENES=(); for a in "${KNIGHTOS_ALMACEN:-}" /opt/knightos/almacen; do [ -n "$a" ] && [ -d "$a" ] && ALMACENES+=("$a"); done
# Código (bundles de git) y Release: si no se dice otra cosa, los del almacén
for a in "${ALMACENES[@]}"; do
  [ -z "$REPOS_DESDE" ] && [ -d "$a/repos" ] && REPOS_DESDE="$a/repos"
  [ -z "$RELEASE_DIR" ] && [ -f "$a/release/SHA256SUMS" ] && RELEASE_DIR="$a/release"
done
en_almacen() {   # en_almacen <nombre>: dice dónde está (o falla)
  local a; for a in "${ALMACENES[@]}"; do [ -f "$a/$1" ] && { echo "$a/$1"; return 0; }; done
  # --modelos-desde <carpeta>: una carpeta de modelos de LM Studio (o con el .deb), sin el prefijo del almacén
  [ -n "${MODELOS_DESDE:-}" ] && [ -f "$MODELOS_DESDE/${1#*/}" ] && { echo "$MODELOS_DESDE/${1#*/}"; return 0; }
  return 1
}
huella_de() {    # huella_de <nombre>: la del SHA256SUMS del almacén que lo tiene
  local a; for a in "${ALMACENES[@]}"; do [ -f "$a/SHA256SUMS" ] && grep -m1 "  $1\$" "$a/SHA256SUMS" | cut -d' ' -f1 && return 0; done; return 1
}
traer() {        # traer <url> <destino> <nombre en el almacén> [sha256]: del almacén si está; si no, de internet
  local url=$1 dst=$2 nom=$3 sha=${4:-} src
  [ -n "$sha" ] || sha=$(huella_de "$nom") || true
  if src=$(en_almacen "$nom"); then cp --reflink=auto "$src" "$dst.parcial"
  elif src=$(en_almacen "$nom.part-00"); then cat "${src%.part-00}".part-* > "$dst.parcial"   # ficheros grandes, en trozos
  else curl -fL --retry 3 -C - -o "$dst.parcial" "$url" 2>/dev/null || return 1   # el .parcial se queda: la próxima vez sigue
  fi
  if [ -n "$sha" ] && ! echo "$sha  $dst.parcial" | sha256sum -c --quiet - 2>/dev/null; then rm -f "$dst.parcial"; return 2; fi
  mv "$dst.parcial" "$dst"
  if [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ] && [ ! -f "$KNIGHTOS_ALMACEN/$nom" ]; then
    mkdir -p "$(dirname "$KNIGHTOS_ALMACEN/$nom")"; cp --reflink=auto "$dst" "$KNIGHTOS_ALMACEN/$nom"
    (cd "$KNIGHTOS_ALMACEN" && sha256sum "$nom" >> SHA256SUMS)
  fi
}
modelos_enteros() {   # los cuatro ficheros de los dos modelos de conducción, comprobados con su huella
  (cd "$PB/release-p30/models" 2>/dev/null && sha256sum -c --quiet "$AQUI/conf/modelos-conduccion.sha256" >/dev/null 2>&1)
}
