# Poner al día lo que ya está instalado, sin perder nada de la persona:
#   - sus cambios en el código se juntan con la versión nueva; si chocan, se queda la que tenía, entera
#   - antes de tocar PREX se para y se copian sus datos, claves y servicios
#   - si algo falla, o PREX respondía y la versión nueva no arranca, vuelve todo a como estaba
# Mientras exista $EST hay una actualización a medias: si se fue la luz, la siguiente pasada la deshace primero.
EST="$HOME/.local/state/knightos/actualizando"; HUELLAS="$HOME/.local/state/knightos/huellas"
ANTES="$HOME/.local/share/knightos/antes-de-actualizar"      # la última copia de los datos, por si acaso
ACTUALIZANDO=false; NUEVA=""; BASE=""; CHOQUE=""; PENDIENTES=()
SERVICIOS_CODIGO=(prex prex-voxcpm prex-whisper)
_git() { local r=$1; shift; git -C "$r" -c user.name="Knight OS" -c user.email=knightos@localhost -c commit.gpgsign=false -c core.hooksPath=/dev/null -c gc.auto=0 "$@"; }

base_instalada() {   # base_instalada <repo>: la versión nuestra de la que sale este código (falla si es código propio)
  local r=$1 b
  b=$(_git "$r" rev-parse -q --verify 'refs/knightos/base^{commit}') || {
    b=$(_git "$r" rev-list --max-parents=0 HEAD 2>/dev/null) || return 1
    [ -n "$b" ] && [[ "$b" != *$'\n'* ]] && [ "$(_git "$r" log -1 --format=%ce "$b")" = knightos@localhost ] || return 1
  }
  _git "$r" merge-base --is-ancestor "$b" HEAD || return 1
  echo "$b"
}

# version_nueva <repo> <bundle>: prepara en NUEVA el código al que hay que pasar, sin tocar todavía la carpeta.
# 0 hay versión nueva · 1 ya está al día · 2 choca con cambios propios (CHOQUE) · 3 código propio · 4 no se puede leer · 5 la instalada es más nueva
version_nueva() {
  local r=$1 b=$2 vieja n cab f w rc=0; NUEVA=""; BASE=""; CHOQUE=""
  vieja=$(base_instalada "$r") || return 3
  cab=$(git bundle list-heads "$b" 2>/dev/null | sed -n '1s/^[^ ]* //p'); [ -n "$cab" ] || return 4
  _git "$r" fetch -q --no-tags "$b" "+$cab:refs/knightos/llegada" 2>/dev/null || return 4
  n=$(_git "$r" rev-parse 'refs/knightos/llegada^{commit}') || return 4
  [ "$(_git "$r" rev-parse "$n^{tree}")" != "$(_git "$r" rev-parse "$vieja^{tree}")" ] || return 1
  f=$(_git "$r" log -1 --format=%ct "$n"); [ "$f" -ge "$(_git "$r" log -1 --format=%ct "$vieja")" ] || return 5
  # Cada versión llega sin historial: se cuelga de la anterior, y así git sabe qué ha cambiado cada uno
  BASE=$(_git "$r" log -1 --format=%B "$n" | GIT_AUTHOR_DATE="@$f +0000" GIT_COMMITTER_DATE="@$f +0000" _git "$r" commit-tree "$n^{tree}" -p "$vieja") || return 4
  if [ -e "$(_git "$r" rev-parse --absolute-git-dir)/MERGE_HEAD" ]; then CHOQUE=MERGE_HEAD; return 2; fi
  if [ -n "$(_git "$r" status --porcelain -uno)" ]; then _git "$r" commit -q --no-verify -am "Lo de esta casa" || return 4; fi
  if [ "$(_git "$r" rev-parse HEAD)" = "$vieja" ]; then NUEVA=$BASE; return 0; fi
  # con cambios propios: se juntan aparte, para que un choque no deje nada a medias
  mkdir -p "$HOME/.cache/knightos"; w=$(mktemp -d "$HOME/.cache/knightos/juntar.XXXXXX")
  if ! _git "$r" worktree add -q --detach "$w/x" HEAD 2>/dev/null; then rc=4
  elif _git "$w/x" merge -q --no-edit -m "Versión nueva de Knight OS" "$BASE" >/dev/null 2>&1; then NUEVA=$(_git "$w/x" rev-parse HEAD)
  else CHOQUE=$(_git "$w/x" diff --name-only --diff-filter=U | sed -n 1,5p | tr '\n' ' '); CHOQUE=${CHOQUE% }; rc=2; fi
  rm -rf "${w:?}"; _git "$r" worktree prune
  return $rc
}

poner_version() {   # poner_version <repo> <commit> <base>: si algo de la persona estorba, git se niega y no cambia nada
  _git "$1" merge -q --ff-only "$2" >/dev/null 2>&1 && _git "$1" update-ref refs/knightos/base "$3"
}

poner_al_dia() {   # poner_al_dia <nombre> <repo> <bundle>
  local nombre=$1 r=$2 b=$3 rc=0
  version_nueva "$r" "$b" || rc=$?
  case $rc in
    1) di '  al día: $nombre'; return 0;;
    2) aviso '$nombre: tus cambios chocan con la versión nueva en $CHOQUE. Se queda la que tenías, sin tocar'; return 0;;
    3) di '  ya está: $nombre (código propio: no se toca)'; return 0;;
    4) aviso '$nombre: no se puede leer la versión nueva. Se queda la que tenías, sin tocar'; return 0;;
    5) di '  ya está: $nombre (la instalada es más nueva)'; return 0;;
  esac
  case $nombre in
    knightos-server|atlas-recuerdos)   # con PREX parado, copia y vuelta atrás: actualizar_prex
      if quiere servidor && quiere servicios; then PENDIENTES+=("$r"$'\t'"$NUEVA"$'\t'"$BASE"); di '  versión nueva: $nombre'
      else aviso 'hay versión nueva de $nombre: para ponerla, «instalar-desde-cero.sh --actualizar»'; fi;;
    *) if poner_version "$r" "$NUEVA" "$BASE"; then di '  actualizado: $nombre'
       else aviso '$nombre: hay ficheros tuyos donde van los nuevos. Se queda la que tenías, sin tocar'; fi;;
  esac
}

de_env() { sed -n "s/^$1=//p" "$SERVER/.env" 2>/dev/null | sed -n '$p' | sed 's/[[:space:]]*#.*//; s/^["'\'']//; s/["'\'']*[[:space:]]*$//'; }
prex_sana() {
  local p h; p=$(de_env PREX_PORT | tr -dc 0-9); h=$(de_env PREX_HOST)
  case $h in ''|0.0.0.0|::) h=127.0.0.1;; esac
  curl -sf -m3 "http://$h:${p:-8443}/health" >/dev/null 2>&1
}

datos_de_prex() {   # todo lo que una versión nueva podría cambiar, y que no está en git
  local f s d
  d=$(de_env PREX_DATA_DIR); case $d in /*) ;; *) d="";; esac
  for f in "$C/prex/server-data" "$SERVER/data" "$SERVER/instance" "$SERVER/guardian/data" "$SERVER/guardian/work" "$d" "$SERVER/.env" "$HUELLAS" \
           "$HOME"/.config/prex/modelo-de-dia "$HOME"/.local/bin/knightos-{cerebro,lmstudio,mapas} "$HOME/.local/bin/vigilar-accesos.sh" \
           "$HOME/Documents/KnightOS/verificador-voz/codigo"/{service,profiles,fallback,calibrate}.py; do
    if [ -n "$f" ] && [ -e "$f" ]; then echo "$f"; fi
  done | sort -u
  for s in "$AQUI"/servicios/*; do f="$HOME/.config/systemd/user/$(basename "$s")"; [ ! -e "$f" ] || echo "$f"; done
}

entornos_de_prex() { printf '%s\n' "$SERVER/.venv" "$SERVER/.venv-tts" "$HOME/Documents/KnightOS/verificador-voz/entorno"; }

actualizar_prex() {   # lo apuntado en PENDIENTES. Llamar suelto (sin «||» ni «if»), para que un fallo pare y deshaga
  [ ${#PENDIENTES[@]} -gt 0 ] || return 0
  local x r n b f i=0 hace libre
  paso 'actualizar: copia de tus datos y versión nueva'
  hace=$(datos_de_prex | tr '\n' '\0' | du -scLk --files0-from=- 2>/dev/null | sed -n '$s/[^0-9].*//p' || true); libre=$(df -Pk "$HOME" | awk 'NR==2{print $4}')
  if [ "$libre" -lt $(( ${hace:-0} + 1048576 )) ]; then aviso 'no hay sitio en el disco para la copia de tus datos: no se actualiza nada'; PENDIENTES=(); return 0; fi
  mkdir -p "$(dirname "$EST")"; mkdir -m 700 "$EST"; echo $$ > "$EST/pid"
  for x in "${PENDIENTES[@]}"; do IFS=$'\t' read -r r n b <<< "$x"; printf '%s\t%s\t%s\n' "$r" "$(_git "$r" rev-parse HEAD)" "$(base_instalada "$r")"; done > "$EST/repos"
  for x in "${SERVICIOS_CODIGO[@]}"; do ! systemctl --user is-active -q "$x" 2>/dev/null || echo "$x"; done > "$EST/activos"
  if ! grep -qx prex "$EST/activos" || prex_sana; then : > "$EST/sana"; fi
  ACTUALIZANDO=true
  trap 'rc=$?; if $ACTUALIZANDO; then volver_atras; [ $rc -ne 0 ] || rc=1; fi; exit $rc' EXIT; trap 'exit 143' TERM HUP; trap 'exit 130' INT
  while read -r x; do systemctl --user stop "$x"; done < "$EST/activos"
  mkdir "$EST/parcial"
  while IFS= read -r f; do
    i=$((i+1)); if [ -d "$f" ]; then mkdir "$EST/parcial/$i"; cp -a --reflink=auto "$f/." "$EST/parcial/$i/"; else cp -aL --reflink=auto "$f" "$EST/parcial/$i"; fi
    printf '%s\t%s\n' "$i" "$f" >> "$EST/rutas"
  done < <(datos_de_prex)
  sync; mv "$EST/parcial" "$EST/datos"; di '  copia de tus datos: hecha'
  for x in "${PENDIENTES[@]}"; do
    IFS=$'\t' read -r r n b <<< "$x"
    if ! poner_version "$r" "$n" "$b"; then aviso 'hay ficheros tuyos donde van los nuevos ($r): no se actualiza'; exit 1; fi
  done
  # Las librerías, solo si han cambiado. Las de antes se guardan hasta ver que las nuevas van
  renovar_entorno "$SERVER/.venv" requirements-lock.txt; renovar_entorno "$SERVER/.venv-tts" requirements-tts-lock.txt
  di '  código nuevo: puesto'
}

renovar_entorno() {   # renovar_entorno <entorno> <lista de versiones>
  local vieja; vieja=$(awk -F'\t' -v r="$SERVER" '$1==r{print $2}' "$EST/repos")
  [ -n "$vieja" ] && [ -x "$1/bin/python" ] || return 0
  _git "$SERVER" diff --quiet "$vieja" HEAD -- "$2" || apartar_entorno "$1"
}
apartar_entorno() { rm -rf "${1:?}.antes"; mv "$1" "$1.antes"; }

volver_atras() {   # como estaba: código, librerías, datos y servicios. Vale también para una actualización que cortó un apagón
  set +e; trap '' TERM HUP INT; ACTUALIZANDO=false
  local r h b i f e x mal=false
  di '  volviendo a la versión de antes…'
  for x in "${SERVICIOS_CODIGO[@]}"; do systemctl --user stop "$x" 2>/dev/null; done
  while IFS=$'\t' read -r r h b; do
    rm -f "$(_git "$r" rev-parse --absolute-git-dir)/index.lock"
    _git "$r" reset -q --hard "$h" && _git "$r" update-ref refs/knightos/base "$b" || mal=true
  done < "$EST/repos"
  while IFS= read -r e; do if [ -d "$e.antes" ]; then rm -rf "${e:?}"; mv "$e.antes" "$e" || mal=true; fi; done < <(entornos_de_prex)
  if [ -d "$EST/datos" ]; then
    while IFS=$'\t' read -r i f; do
      if [ -d "$EST/datos/$i" ]; then find "$f/" \( -name '*-wal' -o -name '*-shm' \) -type f -delete; cp -a --reflink=auto "$EST/datos/$i/." "$f/" || mal=true
      else cp -a --reflink=auto --remove-destination "$EST/datos/$i" "$f" || mal=true; fi
    done < "$EST/rutas"
  fi
  systemctl --user daemon-reload 2>/dev/null
  while read -r x; do systemctl --user reset-failed "$x" 2>/dev/null; systemctl --user start "$x" || mal=true; done < "$EST/activos"
  if $mal; then aviso 'no se ha podido volver atrás del todo: tus datos están a salvo en $EST/datos. Vuelve a pasar el instalador'; rm -f "$EST/pid"
  elif [ "${1:-}" = apagon ]; then rm -rf "${EST:?}"; di '  deshecha: PREX vuelve a estar como antes de aquella actualización'
  else rm -rf "${EST:?}"; aviso 'no se ha actualizado: PREX sigue con la versión de antes y tus datos, como estaban'; fi
  set -e
}

deshacer_a_medias() {   # al empezar: lo que dejó un apagón
  [ -d "$EST" ] || return 0
  local p; p=$(cat "$EST/pid" 2>/dev/null || true)
  if [ -n "$p" ] && [ "$p" != $$ ] && [ -r "/proc/$p/cmdline" ] && tr '\0' ' ' < "/proc/$p/cmdline" | grep -q instalar-desde-cero; then di 'Ya hay una actualización en marcha en este equipo.'; exit 1; fi
  paso 'actualizar: la última se quedó a medias'
  if [ -f "$EST/repos" ] && [ -f "$EST/activos" ]; then volver_atras apagon; trap - TERM HUP INT; [ ! -d "$EST" ] || exit 1; else rm -rf "${EST:?}"; fi
}

esperar_prex() {   # arrancar tarda: carga el oído y sus modelos. Si systemd lo relanza dos veces, es que no arranca
  local n0 n i; n0=$(systemctl --user show -p NRestarts --value prex 2>/dev/null); n0=${n0:-0}
  for i in $(seq "${KNIGHTOS_ESPERA:-100}"); do
    if prex_sana; then sleep 5; prex_sana && return 0; fi
    systemctl --user is-failed -q prex 2>/dev/null && return 1
    n=$(systemctl --user show -p NRestarts --value prex 2>/dev/null); [ $(( ${n:-0} - n0 )) -lt 2 ] || return 1
    sleep 3
  done
  return 1
}

terminar_actualizacion() {
  $ACTUALIZANDO || return 0
  local x bien=true e
  paso 'actualizar: comprobar que arranca'
  while read -r x; do systemctl --user start "$x" || bien=false; done < "$EST/activos"
  if grep -qx prex "$EST/activos"; then esperar_prex || bien=false
  elif [ -s "$EST/activos" ]; then sleep "${KNIGHTOS_REPOSO:-20}"; while read -r x; do systemctl --user is-active -q "$x" || bien=false; done < "$EST/activos"; fi
  if ! $bien; then
    if [ -f "$EST/sana" ]; then aviso 'la versión nueva no arranca aquí (el motivo, en $C/prex/logs/prex-run.log)'; exit 1; fi   # el EXIT lo deshace
    aviso 'PREX no respondía antes de actualizar y sigue sin responder: mira $C/prex/logs/prex-run.log'
  fi
  # Primero deja de estar «a medias», de un golpe; luego se recoge
  sync; rm -rf "${EST:?}.hecho"; mv "$EST" "$EST.hecho"; ACTUALIZANDO=false; trap - EXIT TERM HUP INT
  mkdir -p "$(dirname "$ANTES")"; rm -rf "${ANTES:?}"; mv "$EST.hecho" "$ANTES"
  while IFS= read -r e; do rm -rf "${e:?}.antes"; done < <(entornos_de_prex)
  if [ ! -s "$ANTES/activos" ]; then di '  actualizado (estaba parado: no se ha arrancado para comprobarlo)'; elif $bien; then di '  actualizado: PREX responde con la versión nueva. Copia de tus datos de antes: $ANTES'; fi
}

huella_cambiada() {   # huella_cambiada <nombre> <fichero>: ¿es otro que la última vez? (la primera, no se sabe: que no) y lo apunta
  local h v; h=$(sha256sum "$2" | cut -d' ' -f1); mkdir -p "$(dirname "$HUELLAS")"; touch "$HUELLAS"
  v=$(sed -n "s/^$1 //p" "$HUELLAS"); { grep -v "^$1 " "$HUELLAS" || true; echo "$1 $h"; } > "$HUELLAS.n"; mv "$HUELLAS.n" "$HUELLAS"
  [ -n "$v" ] && [ "$v" != "$h" ]
}
poner_nuestro() {   # poner_nuestro <origen> <destino>: un fichero nuestro fuera de git; si la persona lo ha cambiado, se respeta
  local v h destino=$2; v=$(sed -n "s#^$2 ##p" "$HUELLAS" 2>/dev/null || true)
  if [ -f "$2" ] && ! cmp -s "$1" "$2"; then
    h=$(sha256sum "$2" | cut -d' ' -f1)
    [ "$h" = "$v" ] || { aviso 'no se cambia $destino: no es el que puso este instalador'; return 0; }
  fi
  cmp -s "$1" "$2" || cp "$1" "$2"
  h=$(sha256sum "$2" | cut -d' ' -f1); mkdir -p "$(dirname "$HUELLAS")"; touch "$HUELLAS"
  { grep -vF "$2 " "$HUELLAS" || true; echo "$2 $h"; } > "$HUELLAS.n"; mv "$HUELLAS.n" "$HUELLAS"
}

lo_instalado() {   # los papeles que ya lleva este equipo, para --actualizar
  local U="$HOME/.config/systemd/user" p=()
  [ -e "$SERVER/.git" ] && [ -x "$SERVER/.venv/bin/python" ] && [ -f "$U/prex.service" ] && p+=(prex)
  [ -e "$SERVER/.git" ] && [ -f "$U/prex-whisper.service" ] && p+=(oido)
  [ -x "$SERVER/.venv-tts/bin/python" ] && p+=(voz)
  [ -f "$U/knightos-cerebro.service" ] && p+=(llm)
  [ -e "$NAP/.git" ] && [ -e "$APP/.git" ] && p+=(compilar)
  (IFS=,; echo "${p[*]}")
}
