# ------------------------------------------------------------------------------------------- privado
if quiere privado; then
  paso 'privado: secretos, memorias y voces reales desde el kit'
  if [ -z "$KIT" ]; then
    di '  instalación nueva: PREX empieza sin recuerdos (con --privado <carpeta> se recupera una copia)'
  else
    (cd "$KIT" && sha256sum -c --quiet SHA256SUMS) || { di '  El kit está dañado: no lo uso.'; exit 1; }
    # Las llaves de firma que se crearon aquí por no tener kit dejan su sitio a las de siempre
    for k in Documents/KnightOS/prexpilot-build/prexpilot.keystore:.config/prexpilot Documents/KnightOS/.signing/knightos.jks:Documents/KnightOS/.signing; do
      if [ -f "$HOME/${k%%:*}.provisional" ] && [ -d "$KIT/home/${k##*:}" ]; then
        rsync -a "$KIT/home/${k##*:}/" "$HOME/${k##*:}/"; [ ! -f "$KIT/home/${k%%:*}" ] || cp -p "$KIT/home/${k%%:*}" "$HOME/${k%%:*}"
        rm -f "${HOME:?}/${k%%:*}.provisional"
      fi
    done
    opc=(-a); $FORZAR || opc+=(--ignore-existing)
    rsync "${opc[@]}" "$KIT/home/" "$HOME/"
    # Lo personal que sustituye a lo de fábrica (p. ej. frases grabadas con tu nombre): siempre gana lo tuyo
    if [ -d "$KIT/superponer" ]; then
      rsync -a "$KIT/superponer/" "$HOME/"
      # queda apuntado en el git de este equipo: PrexPilot solo se compila sin cambios sueltos
      for r in "$SERVER" "$APP" "$NAP" "$HOME/Documents/KnightOS/atlas-recuerdos"; do
        [ -d "$r/.git" ] || continue
        [ -z "$(git -C "$r" status --porcelain -uno)" ] || git -C "$r" -c user.name="Knight OS" -c user.email=knightos@localhost commit -qam "Lo de esta casa"
      done
    fi
    mkdir -p "$(dirname "$MAQ")"
    if [ -f "$KIT/maquina.env" ] && { [ ! -f "$MAQ" ] || $FORZAR; }; then install -m 600 "$KIT/maquina.env" "$MAQ"; fi
    chmod 700 "$HOME/.config/prex" "$HOME/.config/prexpilot" "$C/.signing" 2>/dev/null || true
    [ -d "$HOME/.ssh" ] && chmod 700 "$HOME/.ssh" && chmod 600 "$HOME/.ssh"/id_* 2>/dev/null || true
    guardar_idioma
    $FORZAR && di '  restaurado (sobrescribiendo)' || di '  restaurado (sin tocar lo que ya existía)'
  fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
