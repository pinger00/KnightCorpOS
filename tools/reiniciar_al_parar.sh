#!/bin/sh
# Reinicia PREX cuando el coche lleve 10 min sin mandar tramas al salpicadero (no cortar la voicebox conduciendo).
LOG="$HOME/Documents/KnightOS/prex/logs/prex-run.log"
while :; do
  ultimo=$(tail -c 3000000 "$LOG" | grep -a "Salpicadero: tramas" | tail -1 | cut -c1-19)
  if [ -z "$ultimo" ] || [ $(( $(date +%s) - $(date -d "$ultimo" +%s) )) -gt 600 ]; then
    systemctl --user restart prex
    echo "$(date '+%F %T') reiniciado tras parar el coche" >> "$HOME/Documents/KnightOS/prex/logs/reinicio-al-parar.log"
    exit 0
  fi
  sleep 60
done
