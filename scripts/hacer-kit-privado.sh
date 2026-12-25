#!/usr/bin/env bash
# Arma el KIT PRIVADO: lo que nunca va a GitHub (secretos, datos personales, voces reales, configuración
# propia de esta casa). Se guarda en el disco externo y en una segunda copia; NUNCA en internet.
# Uso: scripts/hacer-kit-privado.sh <carpeta-destino> [--sin-p30]
#
# El kit es una carpeta con:
#   home/...           ficheros con su ruta relativa a $HOME (el instalador los devuelve a su sitio)
#   p30/flowpilot/...  parámetros e interruptores del P30 (si está conectado)
#   maquina.env        IPs, nombres de equipos y opciones de esta casa (ver conf/maquina.env.ejemplo)
#   SHA256SUMS
set -euo pipefail
umask 077
DEST=${1:?Uso: hacer-kit-privado.sh <carpeta-destino> [--sin-p30]}
SIN_P30=${2:-}
AQUI=$(cd "$(dirname "$0")/.." && pwd)
mkdir -p "$DEST/home"; DEST=$(cd "$DEST" && pwd); chmod 700 "$DEST"

# Rutas relativas a $HOME. Lo que no exista se avisa y se salta.
PRIVADO=(
  # Secretos
  Documents/KnightOS/prex/server/.env
  .config/prex
  .config/prexpilot
  Documents/KnightOS/.signing
  Documents/KnightOS/prexpilot-build/prexpilot.keystore
  .ssh
  # Datos personales: memorias, Guardián, lugares, WhatsApp, voces de quien habla, frases reales...
  Documents/KnightOS/prex/server-data
  # Recuerdos, móviles enlazados y huellas de voz de una instalación nueva (sin PREX_DATA_DIR)
  Documents/KnightOS/prex/server/data
  Documents/KnightOS/prex/server/instance
  Documents/KnightOS/prex/server/guardian/data
  Documents/KnightOS/prex/server/guardian/work
  # Grabaciones de voces reales (referencias de clonado y clips del doblaje)
  Documents/KnightOS/prex/server/app/private_voices
  Documents/KnightOS/prex/kitt-frases
  # Música de terceros
  Documents/KnightOS/prex/server/app/static/music
)

# Los recuerdos, si PREX_DATA_DIR los tiene en otra carpeta
d=$(python3 -I "$AQUI/lib/datos.py" "$HOME/Documents/KnightOS/prex/server"); casa=$(realpath "$HOME")
case $d/ in
  "$casa"/Documents/KnightOS/prex/server-data/*|"$casa"/Documents/KnightOS/prex/server/data/*) ;;   # ya van
  "$casa"/*) PRIVADO+=("${d#"$casa"/}");;
  *) echo "AVISO: los recuerdos están fuera de tu carpeta personal ($d): cópialos aparte";;
esac

echo "== Ficheros privados del PC"
for r in "${PRIVADO[@]}"; do
  if [ -e "$HOME/$r" ]; then
    mkdir -p "$DEST/home/$(dirname "$r")"
    rsync -a --delete "$HOME/$r" "$DEST/home/$(dirname "$r")/"
    echo "  $r ($(du -sh "$HOME/$r" | cut -f1))"
  else
    echo "  (no existe) $r"
  fi
done

if [ "$SIN_P30" != --sin-p30 ] && command -v adb >/dev/null && adb get-state >/dev/null 2>&1; then
  echo "== P30: parámetros e interruptores de /sdcard/flowpilot (solo lectura)"
  mkdir -p "$DEST/p30/flowpilot"
  adb pull /sdcard/flowpilot/params "$DEST/p30/flowpilot/" >/dev/null
  adb pull /sdcard/flowpilot/.flowdrive "$DEST/p30/flowpilot/" >/dev/null 2>&1 || true
  # Interruptores: ficheros pequeños sueltos en /sdcard/flowpilot
  # «nap-conducir» no va: es el permiso para mover el volante, y se da a mano en cada móvil
  rm -f "$DEST/p30/flowpilot/nap-conducir"
  adb shell 'cd /sdcard/flowpilot && for f in *; do [ -f "$f" ] && [ "$f" != nap-conducir ] && [ $(stat -c %s "$f") -lt 4096 ] && echo "$f"; done; true' | tr -d '\r' |
    while read -r f; do adb pull "/sdcard/flowpilot/$f" "$DEST/p30/flowpilot/$f" >/dev/null; done
  echo "  $(ls "$DEST/p30/flowpilot" | wc -l) interruptores + params"
else
  echo "== P30 no conectado: sin sus parámetros (la calibración de cámara se rehace sola en marcha)"
fi

[ -f "$DEST/maquina.env" ] || { cp "$AQUI/conf/maquina.env.ejemplo" "$DEST/maquina.env"; echo "== maquina.env creado desde el ejemplo: RELLÉNALO"; }

(cd "$DEST" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
echo "Kit privado listo en $DEST ($(du -sh "$DEST" | cut -f1)). Guárdalo en el disco externo y en una segunda copia."
