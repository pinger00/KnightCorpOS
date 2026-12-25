#!/bin/bash
# Revisión semanal de accesos: entradas remotas, sesiones de Tailscale SSH, sudo fallido,
# servidor SSH, puertos abiertos fuera de este equipo y dispositivos nuevos en Tailscale.
# Solo lee. Compara con la referencia guardada en el primer uso y avisa si algo cambia.
# Uso: vigilar-accesos.sh          (revisión normal)
#      vigilar-accesos.sh --aceptar (lo que haya ahora pasa a ser la referencia)
set -uo pipefail
DIR="$HOME/.local/state/vigilar-accesos"
mkdir -p "$DIR"
DESDE="$(date -d '8 days ago' '+%Y-%m-%d %H:%M')"
INFORME="$DIR/$(date +%F).txt"
ALERTAS=()

# Puertos en escucha fuera de loopback: proceso y puerto (los efímeros se agrupan).
puertos() {
  ss -tlnpH | awk '$4 !~ /^(127\.|\[::1\])/ {
      n = split($4, a, ":"); p = a[n] + 0
      proc = "?"; if (match($0, /\(\("[^"]+"/)) proc = substr($0, RSTART + 3, RLENGTH - 4)
      print proc ":" (p >= 32768 ? "efimero" : p) }' | sort -u
}
dispositivos() { tailscale status 2>/dev/null | awk '$1 ~ /^100\./ {print $2}' | sort -u; }

if [ "${1:-}" = "--aceptar" ]; then
  puertos > "$DIR/ref-puertos"; dispositivos > "$DIR/ref-dispositivos"
  rm -f "$DIR/ALERTA"; echo "Referencia guardada en $DIR"; exit 0
fi
[ -f "$DIR/ref-puertos" ] || puertos > "$DIR/ref-puertos"
[ -f "$DIR/ref-dispositivos" ] || dispositivos > "$DIR/ref-dispositivos"

{
  echo "Revisión de accesos en $(hostname), $(date '+%F %H:%M'), desde $DESDE"

  echo; echo "== Entradas desde otra máquina (last)"
  REMOTAS=$(last -w --time-format iso --since "$DESDE" 2>/dev/null |
    awk '$1 != "reboot" && $1 != "" && $3 !~ /^:/ && $3 !~ /^[0-9]{4}-/ && $0 !~ /^wtmp/')
  if [ -n "$REMOTAS" ]; then echo "$REMOTAS"; ALERTAS+=("entradas remotas"); else echo "ninguna"; fi

  echo; echo "== Servidor SSH clásico"
  if systemctl is-active -q ssh 2>/dev/null; then echo "ACTIVO"; ALERTAS+=("sshd activo"); else echo "apagado"; fi

  echo; echo "== Tailscale SSH"
  tailscale debug prefs 2>/dev/null | grep -q '"RunSSH": true' && echo "activado" || echo "desactivado"
  if journalctl -q -u tailscaled -n 1 --no-pager >/dev/null 2>&1 && [ -n "$(journalctl -q -u tailscaled -n 1 --no-pager 2>/dev/null)" ]; then
    SESIONES=$(journalctl -q -u tailscaled --since "$DESDE" --no-pager 2>/dev/null | grep -E 'ssh-conn|ssh-session' | grep -iE 'from|accept|auth' )
    if [ -n "$SESIONES" ]; then echo "$SESIONES" | tail -40; ALERTAS+=("sesiones de Tailscale SSH (revisar si son tuyas)"); else echo "sin sesiones"; fi
    echo; echo "== sudo con contraseña incorrecta"
    FALLOS=$(journalctl -q --since "$DESDE" --no-pager _COMM=sudo 2>/dev/null | grep -c 'incorrect password')
    echo "$FALLOS"; [ "$FALLOS" -gt 0 ] && ALERTAS+=("$FALLOS sudo fallidos")
  else
    echo "sin permiso para leer el registro del sistema (falta el grupo systemd-journal)"
  fi

  echo; echo "== Puertos abiertos hacia fuera nuevos (respecto a la referencia)"
  NUEVOS=$(comm -13 "$DIR/ref-puertos" <(puertos))
  if [ -n "$NUEVOS" ]; then echo "$NUEVOS"; ALERTAS+=("puertos nuevos"); else echo "ninguno"; fi

  echo; echo "== Dispositivos nuevos en Tailscale"
  NUEVOSD=$(comm -13 "$DIR/ref-dispositivos" <(dispositivos))
  if [ -n "$NUEVOSD" ]; then echo "$NUEVOSD"; ALERTAS+=("dispositivos nuevos en Tailscale"); else echo "ninguno"; fi

  echo; echo "== Resultado"
  if [ ${#ALERTAS[@]} -gt 0 ]; then printf 'REVISAR: %s\n' "${ALERTAS[@]}"; else echo "todo en orden"; fi
} > "$INFORME"

if grep -q '^REVISAR' "$INFORME"; then
  grep '^REVISAR' "$INFORME" > "$DIR/ALERTA"
  notify-send -u critical "Revisión de accesos: hay algo que mirar" "$(grep '^REVISAR' "$INFORME" | tr '\n' ' ') — $INFORME" 2>/dev/null || true
else
  rm -f "$DIR/ALERTA"
fi
ls -1t "$DIR"/20*.txt 2>/dev/null | tail -n +27 | xargs -r rm --
cat "$INFORME"
