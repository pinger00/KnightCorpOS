#!/usr/bin/env bash
# Baja al almacén los paquetes de Debian que Knight OS necesita, con TODAS sus dependencias,
# para instalar sin internet. Se ejecuta en un Debian de la misma versión que los equipos de destino.
#
# Uso: paquetes/llenar-debian.sh <almacén>     → <almacén>/debian/*.deb
set -euo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd); RAIZ=$(dirname "$AQUI")
ALM=${1:?Uso: llenar-debian.sh <almacén>}; mkdir -p "$ALM/debian"; ALM=$(cd "$ALM" && pwd)
# Lo que piden knightos-base (paquetes.conf + extras) y el .deb de LM Studio
PEDIDOS=$(grep -v '^#' "$RAIZ/conf/paquetes.conf" | while read -r g deb resto; do [ -n "$deb" ] && echo "$deb"; done)
PEDIDOS="$PEDIDOS python3-venv adb xdg-utils sudo dbus-user-session iproute2"   # las mismas que en construir.sh
PEDIDOS="$PEDIDOS $(grep '^knightos-module-' "$AQUI/modulos.conf" | cut -d'|' -f2 | tr ' ' '\n' | grep -vE '^(knightos-.*|lm-studio|)$' | sort -u | tr '\n' ' ')"   # lo que piden los módulos
LMS=$(ls "$ALM"/lmstudio/*.deb 2>/dev/null | sed -n 1p || true)
if [ -n "$LMS" ]; then
  PEDIDOS="$PEDIDOS $(dpkg-deb -f "$LMS" Depends | tr ',' '\n' | sed 's/(.*//; s/|.*//; s/ //g' | grep .)"
fi
# Todo lo que apt instalaría en un equipo VACÍO (el de destino puede no tener lo que hay aquí). Lo decide apt, y así
# acierta también con los nombres que da otro paquete (LM Studio pide libgtk-3-0, y en Debian 13 lo da libgtk-3-0t64)
TODOS=$(apt-get install -s --no-install-recommends -o Dir::State::status=/dev/null $PEDIDOS | sed -n 's/^Inst \([^ :]*\).*/\1/p' | sort -u)
[ -n "$TODOS" ] || { echo "apt no encuentra cómo instalar: $PEDIDOS"; exit 1; }
cd "$ALM/debian"
apt-get download $TODOS >/dev/null 2>&1 || { for p in $TODOS; do apt-get download "$p" >/dev/null 2>&1 || echo "  no se pudo bajar: $p"; done; }
echo "  $(ls *.deb | wc -l) paquetes de Debian en $ALM/debian ($(du -sh . | cut -f1))"
