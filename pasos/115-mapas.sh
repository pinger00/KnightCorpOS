# --------------------------------------------------------------------------------------------- mapas
# Nominatim, Overpass y OSRM con Podman, sin ser administrador. Preparar puede tardar; repetirlo pone el mapa al día.
if quiere mapas; then
  paso 'mapas: direcciones, lugares y rutas de tu zona'
  falta=(); for x in podman osmium; do command -v $x >/dev/null || falta+=("$x"); done
  if [ ${#falta[@]} -gt 0 ] && $RAIZ && [ "$FAMILIA" = debian ]; then
    sudo ${SUDO_ASKPASS:+-A} env DEBIAN_FRONTEND=noninteractive apt-get install -y -q podman osmium-tool uidmap passt && falta=()
  fi
  mapfile -t MAPAS < <(python3 -I "$AQUI/lib/mapas.py" "$AQUI/conf/zonas.json" "$ZONA_MAPAS" "$C/prex/server-data/casa.json" "$HOME/.local/share/knightos/mapas/mapas.txt")
  if [ ${#falta[@]} -gt 0 ]; then aviso 'mapas: faltan programas (${falta[*]}): instala podman y osmium-tool con tu distribución y repite'
  elif [ ${#MAPAS[@]} -eq 0 ]; then
    aviso 'mapas: no sé de qué zona. Repite con --papeles mapas --mapas <zona> (los nombres están en conf/zonas.json)'
  else
    install -D -m 755 "$AQUI/scripts/linux/knightos-mapas.sh" "$HOME/.local/bin/knightos-mapas"
    if x=$(en_almacen mapas/programas.tar); then podman load -q -i "$x" >/dev/null || aviso 'mapas: los programas del paquete no se han podido cargar; se bajarán de internet'; fi
    "$HOME/.local/bin/knightos-mapas" zona "${MAPAS[@]}"
    US="$HOME/.config/systemd/user"
    for u in knightos-mapas@.service knightos-mapas-actualizar.service knightos-mapas-actualizar.timer; do install -D -m 644 "$AQUI/servicios/$u" "$US/$u"; done
    if systemctl --user daemon-reload 2>/dev/null; then
      U=(knightos-mapas@nombres.service knightos-mapas@lugares.service knightos-mapas@rutas.service knightos-mapas-actualizar.timer)
      systemctl --user enable "${U[@]}"
      loginctl show-user "$USER" -p Linger 2>/dev/null | grep -q yes || { $RAIZ && sudo ${SUDO_ASKPASS:+-A} loginctl enable-linger "$USER" 2>/dev/null; } || true
      if $ARRANCAR; then
        systemctl --user start knightos-mapas-actualizar.timer
        systemctl --user start --no-block knightos-mapas-actualizar.service   # en segundo plano: la instalación no espera
        di '  el mapa de tu zona se está bajando y preparando: de minutos a horas. Mientras, PREX usa los públicos'
        di '  se pone al día solo cada semana, y con «Actualizar mapas» en el panel'
      fi
    fi
  fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
