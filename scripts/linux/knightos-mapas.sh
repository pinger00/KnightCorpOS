#!/usr/bin/env bash
# Mapas propios de Knight OS: nombres (Nominatim), lugares (Overpass) y rutas (OSRM), con Podman y sin ser administrador.
#
#   knightos-mapas zona <mapa>...   apunta qué mapas se quieren: rutas en download.geofabrik.de (europe/andorra/andorra-latest.osm.pbf)
#   knightos-mapas actualizar       los baja y los prepara, si hay unos más nuevos (el botón del panel, y solo cada semana)
#   knightos-mapas servir nombres|lugares|rutas    (lo usa systemd: knightos-mapas@.service)
#   knightos-mapas estado
#
# Los mapas de ahora siguen funcionando mientras se preparan los nuevos, y solo se cambian si los nuevos responden.
# Solo escuchan en este equipo (127.0.0.1); a los demás de la casa les llegan por el nodo, con la clave de casa.
set -euo pipefail
D="${KNIGHTOS_MAPAS:-$HOME/.local/share/knightos/mapas}"
WEB=https://download.geofabrik.de
NOMBRES=docker.io/mediagis/nominatim:5.1
LUGARES=docker.io/wiktorn/overpass-api:latest
RUTAS=docker.io/osrm/osrm-backend:latest
SERVICIOS=(nombres lugares rutas)
MAX_IMPORTAR=${KNIGHTOS_MAPAS_ESPERA:-64800}   # segundos: una zona grande en un equipo modesto tarda horas
NUEVA=""                                       # la versión que se está preparando; si algo falla, se tira
dice() { echo "$(date +%H:%M) $*"; }

zona() {
  [ $# -gt 0 ] || { echo "falta el mapa"; exit 2; }
  local m; for m in "$@"; do [[ "$m" =~ ^[a-z0-9/-]+-latest\.osm\.pbf$ ]] || { echo "no es un mapa de Geofabrik: $m"; exit 2; }; done
  mkdir -p "$D"; printf '%s\n' "$@" > "$D/mapas.txt"
}

lanzar() {   # lanzar <servicio> <versión> <nombre del contenedor> <puerto> [-d]
  local s=$1 v=$2 comun; comun=(run ${5:-} --rm --replace --name "$3" --shm-size 1g)
  case $s in
    nombres) set -- "${comun[@]}" -p "127.0.0.1:$4:8080" -e PBF_PATH=/data/mapa.osm.pbf -e FREEZE=true -e IMPORT_STYLE=full \
               -v "$D/$v:/data:ro,z" -v "knightos-nombres-$v:/var/lib/postgresql/16/main" $NOMBRES;;
    lugares) set -- "${comun[@]}" -p "127.0.0.1:$4:80" -e OVERPASS_MODE=init -e OVERPASS_PLANET_URL=file:///planeta/mapa.osm.bz2 -e OVERPASS_META=no \
               -v "$D/$v/planeta:/planeta:ro,z" -v "knightos-lugares-$v:/db" $LUGARES;;
    rutas)   set -- "${comun[@]}" -p "127.0.0.1:$4:5000" -v "$D/$v/osrm:/data:ro,z" $RUTAS osrm-routed --algorithm mld /data/mapa.osrm;;
    *) echo "servicio desconocido: $s"; exit 2;;
  esac
  podman "$@"
}
salud() {    # salud <servicio> <puerto>: el código que responde (200 = va)
  local r; case $1 in nombres) r=/status;; lugares) r='/api/interpreter?data=%5Bout%3Ajson%5D%3Bout%20count%3B';; *) r=/nearest/v1/driving/0,0;; esac
  curl -s -o /dev/null -m 8 -w '%{http_code}' "http://127.0.0.1:$2$r" || true
}
importar() { # importar <servicio> <versión> <puerto>: hasta que responda. Overpass se para al acabar de importar: se vuelve a lanzar
  local n="knightos-nuevo-$1" fin=$((SECONDS + MAX_IMPORTAR)) veces=0
  until [ "$(salud "$1" "$3")" = 200 ]; do
    [ $SECONDS -le $fin ] || { dice "los $1 tardan demasiado"; return 1; }
    if ! podman container exists "$n"; then
      veces=$((veces + 1)); [ $veces -le 5 ] || { dice "los $1 no se pueden importar"; return 1; }
      lanzar "$1" "$2" "$n" "$3" -d >/dev/null
    fi
    sleep 5
  done
  podman stop -t 60 "$n" >/dev/null
}
version() { [ -L "$D/actual" ] && basename "$(readlink "$D/actual")" || true; }
tirar() {    # tirar <versión>: sus datos y sus volúmenes
  [[ "${1:-}" =~ ^v[0-9]+$ ]] || return 0
  podman volume rm -f "knightos-nombres-$1" "knightos-lugares-$1" >/dev/null 2>&1 || true
  rm -rf "${D:?}/${1:?}"
}
al_salir() { # si se corta o falla a medias: fuera lo nuevo, y siguen los mapas de antes
  [ -n "$NUEVA" ] || return 0
  dice "no se ha podido: siguen los mapas de antes"
  podman stop -t 10 knightos-nuevo-nombres knightos-nuevo-lugares >/dev/null 2>&1 || true
  tirar "$NUEVA"
}

actualizar() {
  [ -s "$D/mapas.txt" ] || { echo "falta elegir la zona"; exit 2; }
  exec 9>"$D/.cerrojo"; flock -n 9 || { echo "ya se están actualizando"; exit 0; }
  local m f antes x ficheros=() huellas="" M U
  mapfile -t M < "$D/mapas.txt"; antes=$(version)
  for m in "${M[@]}"; do
    x=$(curl -fsSL --retry 5 --retry-all-errors --retry-delay 20 "$WEB/$m.md5" | cut -d' ' -f1) || x=""
    [[ "$x" =~ ^[0-9a-f]{32}$ ]] || { echo "no se puede consultar $m: ¿hay internet?"; exit 1; }
    huellas+="$x $(basename "$m");"
  done
  if [ -n "$antes" ] && [ "$huellas" = "$(cat "$D/$antes/huellas.txt" 2>/dev/null)" ]; then dice "los mapas ya están al día"; return 0; fi
  for x in "$D"/v[0-9]*; do x=$(basename "$x"); [ "$x" = "$antes" ] || tirar "$x"; done   # restos de un intento cortado
  NUEVA="v$(date +%s)"; trap al_salir EXIT
  mkdir -p "$D/$NUEVA/osrm" "$D/$NUEVA/planeta" "$D/bajados"
  for m in "${M[@]}"; do
    f="$D/bajados/$(basename "$m")"; dice "bajando $(basename "$m")"
    curl -fsSL --retry 5 --retry-all-errors --retry-delay 60 -o "$f" "$WEB/$m"
    x=$(md5sum "$f" | cut -d' ' -f1)
    [[ "$huellas" == *"$x $(basename "$m");"* ]] || { dice "$(basename "$m") ha llegado mal"; exit 1; }
    ficheros+=("$f")
  done
  dice "preparando los lugares"
  osmium merge --no-progress "${ficheros[@]}" -o "$D/$NUEVA/mapa.osm.pbf"; rm -rf "${D:?}/bajados"
  osmium cat --no-progress "$D/$NUEVA/mapa.osm.pbf" -o "$D/$NUEVA/planeta/mapa.osm.bz2"
  dice "preparando las rutas"
  ln "$D/$NUEVA/mapa.osm.pbf" "$D/$NUEVA/osrm/mapa.osm.pbf"
  for m in "osrm-extract -p /opt/car.lua /d/mapa.osm.pbf" "osrm-partition /d/mapa.osrm" "osrm-customize /d/mapa.osrm"; do
    podman run --rm --network none -v "$D/$NUEVA/osrm:/d:Z" $RUTAS $m >"$D/preparar.log" 2>&1 || { tail -5 "$D/preparar.log"; exit 1; }
  done
  rm -f "${D:?}/${NUEVA:?}/osrm/mapa.osm.pbf"
  dice "importando los nombres (es lo que más tarda)"; importar nombres "$NUEVA" 18180
  dice "importando los lugares"; importar lugares "$NUEVA" 18181
  printf '%s' "$huellas" > "$D/$NUEVA/huellas.txt"
  ln -sfn "$NUEVA" "$D/actual.nuevo"; mv -T "$D/actual.nuevo" "$D/actual"; NUEVA=""
  mapfile -t U < <(printf 'knightos-mapas@%s.service\n' "${SERVICIOS[@]}")
  systemctl --user restart "${U[@]}" 2>/dev/null || true
  if [ -n "$antes" ]; then sleep 5; tirar "$antes"; fi
  dice "mapas al día"
}

servir() {
  local v; v=$(version); [ -n "$v" ] || { echo "aún no hay mapas: pulsa «Actualizar mapas» en el panel"; exit 1; }
  case $1 in nombres) lanzar nombres "$v" knightos-nombres 18080;; lugares) lanzar lugares "$v" knightos-lugares 18081;;
    rutas) lanzar rutas "$v" knightos-rutas 18082;; *) echo "servicio desconocido: $1"; exit 2;; esac
}

estado() {
  local s p=18080; echo "mapa: $( { tr '\n' ' ' < "$D/mapas.txt"; } 2>/dev/null || echo ninguno)"
  [ -z "$(version)" ] || echo "del: $(date -d "@$(version | tr -d v)" '+%d/%m/%Y')"
  for s in "${SERVICIOS[@]}"; do printf '%-8s %s\n' "$s" "$(salud "$s" $p)"; p=$((p + 1)); done
}

case "${1:-}" in
  zona) shift; zona "$@";;
  actualizar) actualizar;;
  servir) servir "${2:-}";;
  estado) estado;;
  *) sed -n '2,11p' "$0"; exit 2;;
esac
