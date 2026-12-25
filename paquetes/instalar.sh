#!/usr/bin/env bash
# Knight OS: instalar desde esta carpeta (USB o disco), sin internet.
#
#   bash instalar.sh            instala la base y abre el asistente (que pregunta qué hace este equipo)
#   bash instalar.sh --sin-asistente
#
# Lo que hace con permisos de administrador (te pide la contraseña una vez):
#   1. apunta dónde está el repositorio de esta carpeta (/etc/knightos/usb.list). apt solo lo ve mientras se instala:
#      si se quedara en sus listas, «apt update» daría error cada vez que el USB no estuviera enchufado
#   2. instala knightos-base (panel, nodo y asistente) con los paquetes del sistema que necesita
# Después, sin permisos especiales, abre el asistente en el navegador.
set -euo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd)
REPO="$AQUI/repo"
LISTA=/etc/apt/sources.list.d/knightos.list
USB=/etc/knightos/usb.list

if [ "${1:-}" = --parte-administrador ]; then
  [ -f "$REPO/InRelease" ] && [ -f "$AQUI/knightos.gpg" ] || { echo "No encuentro el repositorio en $REPO"; exit 1; }
  # Con la clave pública de Knight OS, apt rechaza cualquier paquete de esta carpeta que no hayamos firmado
  install -m 644 "$AQUI/knightos.gpg" /usr/share/keyrings/knightos.gpg
  # apt no admite espacios en la dirección, y un disco se puede llamar «My Book»
  DIR=${REPO//%/%25}; DIR=${DIR// /%20}
  install -d -m 755 "${USB%/*}"; echo "deb [signed-by=/usr/share/keyrings/knightos.gpg] file:$DIR ./" > "$USB"
  trap 'rm -f /etc/apt/sources.list.d/knightos.list' EXIT; trap 'exit 1' HUP INT TERM
  install -m 644 "$USB" "$LISTA"
  # solo este repositorio: sin internet, los demás fallarían
  apt-get update -q -o Dir::Etc::sourcelist="$LISTA" -o Dir::Etc::sourceparts=- -o APT::Get::List-Cleanup=0
  # Los módulos que trae, para que el panel los ofrezca (el índice ya lo ha dado por bueno apt)
  sed -n 's/^Package: \(knightos-module-.*\|knightos-full\)$/\1/p' "$REPO/Packages" | sort -u > "${USB%/*}/modulos-usb"; chmod 644 "${USB%/*}/modulos-usb"
  # Lo de Knight OS que ya estuviera puesto pasa también a la versión de este USB (apt no lo haría solo)
  puestos=$(dpkg-query -W -f '${Package} ${db:Status-Status}\n' 'knightos-*' 2>/dev/null | sed -n 's/ installed$//p') || puestos=""
  DEBIAN_FRONTEND=noninteractive apt-get install -y -q knightos-base $puestos
  # El panel añade módulos con knightos-modulo sin pedir contraseña. La regla del paquete vale para el grupo «sudo»;
  # si quien instala es administrador de otra forma, se le da a él ese permiso, y solo ese
  u=${SUDO_USER:-}; [ -n "$u" ] || u=$(id -nu "${PKEXEC_UID:-0}")
  if [ "$u" != root ] && [[ "$u" =~ ^[a-z_][a-z0-9_-]{0,31}$ ]] && ! id -nG "$u" | tr ' ' '\n' | grep -qx sudo; then
    r=$(mktemp); echo "$u ALL=(root) NOPASSWD: /usr/lib/knightos/knightos-modulo" > "$r"
    visudo -cqf "$r" && install -m 440 "$r" /etc/sudoers.d/knightos-usuario
    rm -f "${r:?}"
  fi
  exit 0
fi

[ -f /etc/debian_version ] || { echo "Este instalador es para Debian/Ubuntu. En otros sistemas: instalar-desde-cero.sh"; exit 1; }
[ "$(uname -m)" = x86_64 ] || { echo "Knight OS se instala en equipos x86-64 (Intel/AMD de 64 bits)."; exit 1; }
echo "Knight OS: instalando la base desde $AQUI"
if [ "$(id -u)" -eq 0 ]; then bash "$0" --parte-administrador
elif [ -t 0 ]; then sudo bash "$0" --parte-administrador
else pkexec bash "$0" --parte-administrador
fi
[ "${1:-}" = --sin-asistente ] && exit 0
[ "$(id -u)" -eq 0 ] && { echo "Hecho. Abre «Knight OS · Instalar módulos» con tu usuario (no como root)."; exit 0; }
exec knightos-instalar
