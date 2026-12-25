# ------------------------------------------------------------------------------------------ servidor
if quiere servidor; then
  paso 'servidor: entornos de Python (PREX, Whisper y voz)'
  [ -d "$SERVER" ] || { di '  falta el repo del servidor (módulo repos)'; exit 1; }
  PY=$("$HOME/.local/bin/uv" python find "$PY_VERSION" 2>/dev/null) || { di '  falta Python $PY_VERSION (módulo herramientas)'; exit 1; }
  mkdir -p "$C/prex/logs" "$C/prex/server-data"
  for v in .venv .venv-tts; do [ -L "$SERVER/$v" ] && [ ! -e "$SERVER/$v" ] && rm "$SERVER/$v"; done
  if { $VENV_PREX || [ -d "$SERVER/.venv.antes" ]; } && entorno_nuevo "$SERVER/.venv"; then
    # requirements-lock.txt = versiones exactas que funcionan; si no está, las de requirements*.txt
    if [ -f "$SERVER/requirements-lock.txt" ]; then pip_instalar "$SERVER/.venv" prex "$SERVER/requirements-lock.txt"
    else pip_instalar "$SERVER/.venv" prex "$SERVER/requirements.txt" "$SERVER/requirements-stt.txt"; fi
    entorno_listo "$SERVER/.venv"
  fi
  $VENV_PREX && echo "  .venv: $("$SERVER/.venv/bin/python" --version)"
  if { $VENV_TTS || [ -d "$SERVER/.venv-tts.antes" ]; } && entorno_nuevo "$SERVER/.venv-tts"; then
    if [ -f "$SERVER/requirements-tts-lock.txt" ]; then pip_instalar "$SERVER/.venv-tts" voz "$SERVER/requirements-tts-lock.txt"
    else pip_instalar "$SERVER/.venv-tts" voz "$SERVER/requirements-tts.txt"; fi
    entorno_listo "$SERVER/.venv-tts"
  fi
  $VENV_TTS && di '  .venv-tts: listo (VoxCPM2 y Whisper bajan sus modelos públicos la primera vez que arrancan)'
  if $VENV_PREX; then
    # Verificador de voz («¿quién habla?»): run.py lo busca en estas carpetas (código, entorno y modelo)
    VD="$HOME/Documents/KnightOS/verificador-voz/codigo"; VR="$HOME/Documents/KnightOS/verificador-voz/entorno"
    mkdir -p "$VD"
    for f in service.py profiles.py fallback.py calibrate.py; do poner_nuestro "$AQUI/modulos/voz/verificador/$f" "$VD/$f"; done
    if huella_cambiada verificador "$AQUI/modulos/voz/verificador/runtime-lock.txt" && $ACTUALIZANDO; then apartar_entorno "$VR"; fi
    if entorno_nuevo "$VR"; then
      pip_instalar "$VR" verificador "$AQUI/modulos/voz/verificador/runtime-lock.txt"; entorno_listo "$VR"
    fi
    [ -f "$HOME/Documents/KnightOS/verificador-voz/modelo/embedding_model.ckpt" ] && di '  verificador de voz: listo' \
      || aviso 'verificador de voz sin modelo (paquete modelos-servidor de la Release)'
  fi
  if $VENV_PREX; then
  ENV_NUEVO=false
  [ -f "$SERVER/.env" ] || { cp "$SERVER/.env.example" "$SERVER/.env" && ENV_NUEVO=true && di '  configuración creada: server/.env (las claves de Tessie y demás servicios, en el asistente o a mano)'; }
  # Instalación sin kit: secretos internos aleatorios y contraseña de administración (solo se guarda su hash).
  # Un .env del kit NO se toca (sus tokens tienen que coincidir con los de los otros equipos).
  grep -qE '^ADMIN_PASSWORD(_HASH)?=[[:blank:]]*[^[:space:]#]' "$SERVER/.env" && ! $ENV_NUEVO && ENV_LISTO=true || ENV_LISTO=false
  if ! $ENV_LISTO && ! "$SERVER/.venv/bin/python" -I "$AQUI/lib/env_nuevo.py" "$SERVER/.env" </dev/null; then
    if [ -n "${KNIGHTOS_CONTRASENA_FICHERO:-}" ] && [ -s "$KNIGHTOS_CONTRASENA_FICHERO" ]; then
      "$SERVER/.venv/bin/python" -I "$AQUI/lib/env_nuevo.py" "$SERVER/.env" --contrasena < "$KNIGHTOS_CONTRASENA_FICHERO" && di '  contraseña guardada (solo su hash)'
    elif [ -t 0 ]; then
      while :; do
        read -r -s -p "$(t '  Contraseña de administración de PREX (no se muestra): ')" c1; echo
        read -r -s -p "$(t '  Repítela: ')" c2; echo
        [ -n "$c1" ] && [ "$c1" = "$c2" ] && break; di '  No coinciden o está vacía; otra vez.'
      done
      printf '%s\n' "$c1" | "$SERVER/.venv/bin/python" -I "$AQUI/lib/env_nuevo.py" "$SERVER/.env" --contrasena && di '  contraseña guardada (solo su hash)'
      unset c1 c2
    else
      aviso 'PREX no arrancará sin contraseña de administración: repite «--papeles prex» desde una terminal y te la pedirá'
    fi
  fi
  # actualizando sin nada nuevo, no hay nada que probar (tardan unos minutos)
  if ! ${ACTUALIZAR:-false} || $ACTUALIZANDO; then
  ( cd "$SERVER" && .venv/bin/python -m pytest -q -x tests >/tmp/prex-tests.$$ 2>&1 ) && echo "  pruebas del servidor: $(tail -1 /tmp/prex-tests.$$)" \
    || aviso 'pruebas del servidor con fallos: $(tail -1 /tmp/prex-tests.$$)'
  fi
  fi
  rm -f /tmp/prex-tests.$$
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
