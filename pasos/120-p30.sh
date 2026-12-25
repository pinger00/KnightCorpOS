# ----------------------------------------------------------------------------------------------- p30
poner_movil() {   # dentro de «||»: aquí «set -e» no actúa, así que cada orden que importa dice qué pasa si falla
  A=("$ADB" -s "$P30_SERIE")
  "${A[@]}" shell mkdir -p /sdcard/flowpilot/selfdrive/assets/models || return 1
  "${A[@]}" push --sync "$PB/release-p30/models/." /sdcard/flowpilot/selfdrive/assets/models/ | tail -1 | sed 's/^/  /' || return 1
  if [ -n "$KIT" ] && [ -d "$KIT/p30/flowpilot" ]; then
    # sin «nap-conducir», que las copias antiguas traen: el permiso para mover el volante se da a mano en cada móvil
    limpio=$(mktemp -d) && cp -r "$KIT/p30/flowpilot/." "$limpio/" && rm -f "$limpio/nap-conducir" || return 1
    "${A[@]}" push "$limpio/." /sdcard/flowpilot/ | tail -1 | sed 's/^/  parámetros: /' || return 1
    rm -r "$limpio"
  else
    aviso 'móvil nuevo: la cámara se calibra sola en los primeros viajes; las opciones de PrexPilot, a tu gusto'
  fi
  apk=$(ls -t "$NAP"/salida/PrexPilot-*.apk 2>/dev/null | sed -n 1p || true)
  [ -z "$apk" ] && [ -n "$KIT" ] && [ -f "$KIT/p30/PrexPilot.apk" ] && apk="$KIT/p30/PrexPilot.apk"   # la tuya, con tus frases
  # sin haberla compilado aquí: la que viene hecha y firmada en el paquete, comprobada por su huella
  if [ -z "$apk" ] && x=$(en_almacen pilot/PrexPilot.apk); then
    (cd "$(dirname "$x")" && sha256sum -c --quiet PrexPilot.apk.sha256) || { di '  la app de PrexPilot no cuadra con su huella: no se instala'; return 1; }
    apk=$x
  fi
  [ -n "$apk" ] || apk=$(bajar_app PrexPilot.apk) || apk=""
  if [ -n "$apk" ]; then
    "${A[@]}" install -r "$apk" 2>&1 | tail -1 | sed 's/^/  /' || return 1
    echo "  instalado $(basename "$apk") ($(sha256sum "$apk" | cut -c1-12))"
  else aviso 'no hay app de PrexPilot: falta el módulo PrexPilot, o compilarla en La Forja'; fi
  mkdir -p "$HOME/.config/knightos"; printf 'P30_SERIE=%s\n' "$P30_SERIE" > "$HOME/.config/knightos/movil.env"   # para el panel y el informe de viajes
  # el informe de viajes no hacía nada sin saber qué móvil es
  if ${ARRANCAR:-true} && systemctl --user is-enabled -q prexpilot-viaje-auto.service 2>/dev/null; then systemctl --user restart prexpilot-viaje-auto.service || true; fi
}
if quiere p30; then
  paso 'móvil: modelos, parámetros e instalación de PrexPilot'
  P30_SERIE=${KNIGHTOS_MOVIL:-${P30_SERIE:-}}   # el elegido en el asistente; si no, el de maquina.env
  ADB=$(command -v adb || echo "$SDK/platform-tools/adb")
  # Que el móvil no esté a mano no estropea lo demás: se avisa y se puede repetir
  if [ -z "${P30_SERIE:-}" ]; then aviso 'móvil: no hay ninguno elegido. Conéctalo y repite, marcando solo «PrexPilot en el móvil»'
  elif ! "$ADB" -s "$P30_SERIE" get-state >/dev/null 2>&1; then aviso 'móvil: no está conectado por USB, o no ha aceptado la depuración. Conéctalo y repite, marcando solo «PrexPilot en el móvil»'
  else poner_movil || aviso 'móvil: no se ha podido terminar. Mira el error de arriba y repite, marcando solo «PrexPilot en el móvil»'; fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
