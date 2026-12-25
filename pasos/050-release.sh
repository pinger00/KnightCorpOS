# ------------------------------------------------------------------------------------------- release
bajar_viendo() {   # bajar_viendo <url> <fichero> <nombre>: sigue donde se quedó y va diciendo cuántos MB lleva
  local u=$1 f=$2 nombre=$3 total llevo antes=-1 pid
  total=$(curl -fsSIL --retry 3 "$u" 2>/dev/null | tr -d '\r' | sed -n 's/^[Cc]ontent-[Ll]ength: *//p' | tail -1) || true
  total=${total:-0}
  # Un trozo igual o mayor que el entero no se puede seguir: es de otra versión
  if [ "$total" -gt 0 ] && [ "$(stat -c %s "$f" 2>/dev/null || echo 0)" -ge "$total" ]; then rm -f "$f"; fi
  total=$((total / 1000000))
  curl -fsSL --retry 5 -C - -o "$f" "$u" & pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    llevo=$(stat -c %s "$f" 2>/dev/null || echo 0); llevo=$((llevo / 1000000))
    if [ "$total" -gt 0 ] && [ "$llevo" != "$antes" ]; then di '  Descargando $nombre: $llevo de $total MB'; antes=$llevo; fi
    sleep "${CADA:-5}"
  done
  wait "$pid"
}
bajar_release() {   # bajar_release <paquete> <carpeta>: de GitHub; si el repositorio es privado, con la sesión de gh
  local p=$1 d=$2 u f
  [ -n "$GH_USUARIO" ] || return 1
  u="${RELEASE_URL:-https://github.com/$GH_USUARIO/KnightCorpOS/releases/download/$RELEASE_TAG}"
  if curl -fsSL --retry 3 -o "$d/SHA256SUMS" "$u/SHA256SUMS" 2>/dev/null; then
    for f in $(sed -n "s/^[0-9a-f]*  \($p\.tar\.part-[0-9]*\)$/\1/p" "$d/SHA256SUMS"); do
      (cd "$d" && grep " $f\$" SHA256SUMS | sha256sum -c --quiet - >/dev/null 2>&1) || bajar_viendo "$u/$f" "$d/$f" "$p" || return 1
    done
    return 0
  fi
  command -v gh >/dev/null && gh auth status >/dev/null 2>&1 || return 1
  gh release download "$RELEASE_TAG" -R "$GH_USUARIO/KnightCorpOS" -D "$d" -p "$p.tar.part-*" -p SHA256SUMS
}
bajar_app() {   # bajar_app <app.apk>: sin USB, la de la Release, comprobada con su huella. Dice dónde ha quedado
  local n=$1 u d="$HOME/.cache/knightos" h
  [ -n "$GH_USUARIO" ] || return 1
  u="${RELEASE_URL:-https://github.com/$GH_USUARIO/KnightCorpOS/releases/download/$RELEASE_TAG}"
  h=$(curl -fsSL --retry 3 "$u/SHA256SUMS" 2>/dev/null | sed -n "s/^\([0-9a-f]\{64\}\)  $n\$/\1/p"); [ -n "$h" ] || return 1
  mkdir -p "$d"
  if ! echo "$h  $d/$n" | sha256sum -c --quiet - >/dev/null 2>&1; then
    curl -fsSL --retry 5 -o "$d/$n.parcial" "$u/$n" 2>/dev/null || return 1
    echo "$h  $d/$n.parcial" | sha256sum -c --quiet - >/dev/null 2>&1 || { rm -f "$d/$n.parcial"; return 1; }
    mv "$d/$n.parcial" "$d/$n"
  fi
  echo "$d/$n"
}
traer_paquete() {   # traer_paquete <paquete>  -> desempaqueta en $HOME
  local p=$1 d="$HOME/.cache/knightos/bajando-$1"; mkdir -p "$d"   # no en /tmp: suele ser memoria, y son gigas
  if [ -n "$RELEASE_DIR" ]; then
    cp "$RELEASE_DIR/SHA256SUMS" "$d/"; ln -sf "$RELEASE_DIR"/"$p".tar.part-* "$d/"
  else
    bajar_release "$p" "$d" || { aviso 'no se pudo bajar $p de la Release de GitHub'; return 1; }   # lo bajado se queda: la próxima vez sigue
  fi
  grep -q " $p.tar.part-" "$d/SHA256SUMS" || { aviso '$p no está en la Release'; rm -r "$d"; return 0; }
  (cd "$d" && grep " $p.tar.part-" SHA256SUMS | sha256sum -c --quiet -) || { di '  $p: la descarga no cuadra'; rm -rf "$d"; return 1; }
  cat "$d/$p".tar.part-* | tar -C "$HOME" -xf -
  rm -rf "$d"; di '  $p: listo'
}
a_medias() { [ -d "$HOME/.cache/knightos/bajando-$1" ]; }   # se cortó al bajar o al desempaquetar: lo que haya no vale
if quiere release; then
  HF="$HOME/.cache/huggingface/hub"
  paso 'descarga: voz, oído, memoria y conducción (puede tardar)'
  if $RELEASE_TODO; then   # para compilar PrexPilot: solo la Forja
    if [ -n "$(binarios_que_faltan)" ]; then
      traer_paquete prexpilot-binarios
    else di '  binarios de PrexPilot: ya están'; fi
    [ -f "$APP/app/src/main/assets/vosk-es/uuid" ] && [ -f "$APP/app/src/main/jniLibs/arm64-v8a/libcloudflared.so" ] && ! a_medias app-binarios && di '  voz sin conexión de la app: ya está' || traer_paquete app-binarios
  fi
  if $MODELOS_CONDUCCION; then
    if modelos_enteros; then di '  modelos de conducción: ya están'
    else
      traer_paquete modelos-conduccion
      modelos_enteros || aviso 'los modelos de conducción no están enteros: repite este paso antes de preparar el móvil'
    fi
  fi
  if $VENV_PREX; then      # el servidor: oído, memoria y quién habla
    # Sin ellos PREX funciona (avisa y baja lo público al arrancar): solo paran una instalación completa
    [ -d "$C/prex/models/stt" ] && [ -f "$HOME/Documents/KnightOS/verificador-voz/modelo/embedding_model.ckpt" ] && ! a_medias modelos-servidor && di '  modelos del servidor: ya están' \
      || traer_paquete modelos-servidor || ! $RELEASE_TODO
    [ -d "$HF/models--Systran--faster-whisper-small/snapshots" ] && ! a_medias modelo-oido && di '  Whisper: ya está' || traer_paquete modelo-oido || true
  fi
  # Sin estos dos no se para nada: con internet, Whisper y la voz los bajan solos la primera vez que arrancan
  if $VENV_TTS; then
    [ -d "$HF/models--openbmb--VoxCPM2/snapshots" ] && ! a_medias modelo-voz && di '  voz clonada: ya está' || traer_paquete modelo-voz || true
  fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
