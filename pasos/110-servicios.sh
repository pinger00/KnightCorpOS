# ----------------------------------------------------------------------------------------- servicios
if quiere servicios; then
  paso 'servicios: systemd de usuario'
  U="$HOME/.config/systemd/user"; mkdir -p "$U" "$HOME/.local/bin"
  install -m 755 "$AQUI/scripts/linux/vigilar-accesos.sh" "$HOME/.local/bin/vigilar-accesos.sh"
  install -m 755 "$AQUI/scripts/linux/knightos-cerebro.sh" "$HOME/.local/bin/knightos-cerebro"
  CEREBRO=false; [ -x "$HOME/.lmstudio/bin/lms" ] && CEREBRO=true
  CORE_AQUI=false; case ",$PAPELES," in *,prex,*) CORE_AQUI=true;; esac; [ -f "$U/prex.service" ] && CORE_AQUI=true
  # Qué modelo: el nombre que LM Studio le da en este equipo (depende de cómo se bajó)
  modelo_de() { "$HOME/.lmstudio/bin/lms" ls --json 2>/dev/null | python3 -I -c 'import json, sys
print(next((m["modelKey"] for m in json.load(sys.stdin) if sys.argv[1].lower() in (m.get("path", "") + " " + m["modelKey"]).lower()), ""))' "$1" 2>/dev/null || true; }
  DIA=""; NOCHE=()
  install -m 755 "$AQUI/scripts/linux/knightos-lmstudio.sh" "$HOME/.local/bin/knightos-lmstudio"
  if $CEREBRO; then
    if $ARRANCAR; then di '  arrancando LM Studio'; "$HOME/.local/bin/knightos-lmstudio" || true; fi
    DIA=$(modelo_de gemma-4-e4b)
    # si aún no contesta, el nombre que le da con la carpeta donde lo deja este instalador
    [ -n "$DIA" ] || { [ -e "$HOME/.lmstudio/models/lmstudio-community/gemma-4-E4B-it-GGUF" ] && DIA=gemma-4-e4b-it; }
    [ -n "$DIA" ] || aviso 'LM Studio no encuentra el modelo de día (Gemma): ábrelo una vez y repite «--modulos servicios»'
    mkdir -p "$HOME/.config/prex"; [ -z "$DIA" ] || printf '%s\n' "$DIA" > "$HOME/.config/prex/modelo-de-dia"
    l=$(modelo_de qwen3.5-9b); r=$(modelo_de qwen4-35b-a3b-ud-q2_k_xl); [ -n "$l" ] && [ -n "$r" ] && NOCHE=(--noche "$l" "$r")
  fi
  if $CORE_AQUI && [ -f "$SERVER/.env" ]; then
    RECUERDOS=(); [ ! -d "$HOME/Documents/KnightOS/atlas-recuerdos/kitt" ] || RECUERDOS=(--recuerdos "$HOME/Documents/KnightOS/atlas-recuerdos")
    python3 -I "$AQUI/lib/reparto.py" "$SERVER/.env" --cerebro "$($CEREBRO && echo aqui || echo fuera)" \
      --voz "$([ -x "$SERVER/.venv-tts/bin/python" ] && echo aqui || echo fuera)" --modelo "$DIA" "${NOCHE[@]}" "${RECUERDOS[@]}" >/dev/null
  fi
  # El oído para otros: solo escucha en este equipo y a los demás les llega por el nodo, con la clave de casa
  if $SERVICIO_OIDO && [ ! -f "$HOME/.config/prex/oido.env" ]; then
    mkdir -p "$HOME/.config/prex"; ( umask 077; printf 'PREX_WHISPER_HOST=127.0.0.1\n' > "$HOME/.config/prex/oido.env" )
  fi
  [ ! -f "$HOME/.local/bin/knightos-mapas" ] || install -m 755 "$AQUI/scripts/linux/knightos-mapas.sh" "$HOME/.local/bin/knightos-mapas"
  activar=()
  for s in "$AQUI"/servicios/*; do
    n=$(basename "$s")
    case $n in knightos-mapas*) continue;; esac   # los pone el paso de los mapas
    if [ -n "$PAPELES" ]; then   # repartido: cada equipo, solo lo suyo. Con Core aquí, la voz y el cerebro los lleva él
      case $n in
        prex-whisper.service) $SERVICIO_OIDO || continue;;
        prex-voxcpm.service) $VENV_TTS && ! $CORE_AQUI || continue;;
        knightos-cerebro.service) $CEREBRO && ! $CORE_AQUI || continue;;
        *) case ",$PAPELES," in *,prex,*) ;; *) continue;; esac;;
      esac
    else
      case $n in prex-whisper.service|prex-voxcpm.service|knightos-cerebro.service) continue;; esac   # todo en un equipo: los lleva PREX
    fi
    # cloudflared puede estar en /usr/local/bin, /usr/bin o ~/.local/bin según cómo se instaló
    sed "s#/usr/local/bin/cloudflared#$(command -v cloudflared || echo /usr/local/bin/cloudflared)#" "$s" > "$U/$n"
    case $n in
      prex-tunnel.service) [ -f "$HOME/.config/prex/tunnel-token" ] && activar+=("$n") || di '  túnel de Cloudflare: sin configurar (opcional)';;
      castla-relay.service) [ -f "$MAQ" ] && command -v node >/dev/null && activar+=("$n") || di '  pantalla del móvil en el coche: sin configurar (opcional)';;
      vigilar-accesos.service) ;;
      prexpilot-viaje-auto.service) [ -x "$PB/viajes/viaje-auto.sh" ] && activar+=("$n");;   # viene con el código de PrexPilot (la Forja)
      prex-whisper.service) [ -f "$HOME/.config/prex/oido.env" ] && activar+=("$n") || aviso 'oído: crea ~/.config/prex/oido.env con PREX_WHISPER_HOST=<IP de Tailscale de este equipo> y PREX_WHISPER_TOKEN=<el mismo de server/.env del equipo de PREX>';;
      *) activar+=("$n");;
    esac
  done
  # La app del móvil, ya hecha: se deja a mano para pasarla al teléfono
  if $CORE_AQUI && x=$(en_almacen app/KnightCorp-OS.apk); then
    if (cd "$(dirname "$x")" && sha256sum -c --quiet KnightCorp-OS.apk.sha256 2>/dev/null); then
      install -D -m 644 "$x" "$HOME/KnightOS/KnightCorp-OS.apk"; di '  app del móvil: ~/KnightOS/KnightCorp-OS.apk (pásala al teléfono y ábrela allí)'
    else aviso 'la app del móvil no cuadra con su huella: no se copia'; fi
  elif $CORE_AQUI && [ ! -f "$HOME/KnightOS/KnightCorp-OS.apk" ]; then
    if x=$(bajar_app KnightCorp-OS.apk); then
      install -D -m 644 "$x" "$HOME/KnightOS/KnightCorp-OS.apk"; di '  app del móvil: ~/KnightOS/KnightCorp-OS.apk (pásala al teléfono y ábrela allí)'
    else aviso 'no se pudo bajar la app del móvil: descárgala en el teléfono desde la página de Knight OS en GitHub'; fi
  fi
  if systemctl --user daemon-reload 2>/dev/null; then
    # El nodo (panel y enlaces) viene con el paquete base y arranca con la sesión: que no haya que volver a entrar
    [ -f /usr/lib/systemd/user/knightos-nodo.service ] && $ARRANCAR && {
      # con el programa nuevo; pero si es él quien está instalando, pararlo cortaría esto a medias
      grep -q knightos-nodo /proc/self/cgroup || systemctl --user try-restart knightos-nodo.service; systemctl --user start knightos-nodo.service; } || true
    if [ ${#activar[@]} -gt 0 ]; then   # sin ninguno, systemctl da error y se pararía la instalación
      if $ARRANCAR; then systemctl --user enable --now "${activar[@]}"; else systemctl --user enable "${activar[@]}"; fi || aviso 'algún servicio no ha arrancado: míralo en el panel de control'
      di '  activados: ${activar[*]}'
    fi
    loginctl show-user "$USER" -p Linger 2>/dev/null | grep -q yes || { $RAIZ && sudo ${SUDO_ASKPASS:+-A} loginctl enable-linger "$USER" 2>/dev/null; } || aviso 'para que arranquen sin iniciar sesión: sudo loginctl enable-linger $USER'
  else
    aviso 'systemd de usuario no disponible aquí: unidades copiadas en $U, sin activar'
  fi
  puerto=$(grep -E '^PREX_PORT=' "$SERVER/.env" 2>/dev/null | cut -d= -f2 | tr -dc 0-9 || true); puerto=${puerto:-8443}
  $CORE_AQUI && command -v tailscale >/dev/null && ! tailscale serve status 2>/dev/null | grep -q ":$puerto" && aviso 'para que la app llegue a PREX desde fuera de casa: tailscale serve --bg $puerto'
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
