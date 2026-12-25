# ------------------------------------------------------------------------------------------ comprobar
# El idioma elegido al empezar también es el de PREX (server/.env y ~/.config/prex/idioma)
guardar_idioma

if quiere comprobar; then
  paso 'comprobar'
  ok() { printf '  %-34s %s\n' "$1" "$2"; }
  # Con --papeles, solo lo que lleva este equipo: lo demás no es que falte
  REPOS=(); { $VENV_PREX || $VENV_TTS; } && REPOS+=("$SERVER"); $REPOS_FORJA && REPOS+=("$APP" "$PB" "$NAP")
  for r in "${REPOS[@]}"; do ok "$(basename "$r")" "$([ -d "$r/.git" ] || [ -f "$r/.git" ] && echo "repo OK ($(git -C "$r" log --oneline -1 | cut -c1-40))" || echo FALTA)"; done
  if $VENV_PREX; then
    ok "servidor/.env" "$([ -f "$SERVER/.env" ] && echo OK || echo FALTA)"
    datos=$(sed -n 's/^PREX_DATA_DIR=//p' "$SERVER/.env" 2>/dev/null | tail -n 1 | sed 's/[[:space:]]*#.*//') || true; datos=${datos:-$SERVER/data}
    ok "memorias ($(basename "$datos"))" "$([ -f "$datos/prex.sqlite3" ] && echo OK || echo 'vacío (PREX empieza sin recuerdos)')"
  fi
  if $REPOS_FORJA; then
    ok "JDK 11 / 17" "$([ -x "$JDK11/bin/java" ] && echo -n OK || echo -n FALTA) / $([ -x "$JDK17/bin/java" ] && echo OK || echo FALTA)"
    ok "APK PrexPilot" "$(ls -t "$NAP"/salida/*.apk 2>/dev/null | sed -n 1p | xargs -r basename)$([ -z "$(ls "$NAP"/salida/*.apk 2>/dev/null)" ] && [ -f "$NAP/android/build/outputs/apk/release/android-release-unsigned.apk" ] && echo '(sin firmar: compilado)')"
    ok "modelos de conducción" "$([ -f "$PB/release-p30/models/scarab/policy.mnn" ] && echo OK || echo FALTA)"
  fi
  if $VENV_PREX; then
    puerto=$(grep -E '^PREX_PORT=' "$SERVER/.env" 2>/dev/null | cut -d= -f2 | tr -dc 0-9); puerto=${puerto:-8443}
    # recién activado tarda en cargar el oído y sus modelos: se le espera hasta 90 s
    for _ in $(seq 30); do curl -sf -m3 "http://127.0.0.1:$puerto/health" >/dev/null && break; systemctl --user is-active -q prex 2>/dev/null || break; sleep 3; done
    if curl -sf -m3 "http://127.0.0.1:$puerto/health" >/dev/null; then ok "PREX" "responde en 127.0.0.1:$puerto"; else ok "PREX" "no responde (aún arrancando, o servicios sin activar)"; fi
  fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
