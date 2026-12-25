#!/usr/bin/env bash
# Construye los paquetes .deb de Knight OS y el repositorio local donde van todos (sin internet).
#
# Uso: paquetes/construir.sh <carpeta-de-salida> [almacén]
#   Deja en <salida>/repo/ los .deb y el índice (Packages) para «apt», y <salida>/instalar.sh:
#   esa carpeta es la que va al disco o USB. Con [almacén] (KNIGHTOS_LLENAR=1 + llenar-debian.sh)
#   añade los módulos knightos-module-* con todo lo necesario para instalar sin internet (modulos.conf).
#
# Paquetes:
#   knightos-base     nodo, panel de control, asistente e instalador; trae los paquetes del sistema
#   knightos-almacen-*, knightos-module-*, knightos-full: ver modulos.conf
set -euo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd); RAIZ=$(dirname "$AQUI")
SAL=${1:?Uso: construir.sh <carpeta-de-salida> [almacén]}; mkdir -p "$SAL/repo"; SAL=$(cd "$SAL" && pwd)
ALM=${2:-}
# Las pruebas salen como 1.0.0~prueba.<fecha>: Debian las ordena ANTES de 1.0.0, así que la primera entrega
# (KNIGHTOS_ENTREGA=1) es 1.0.0 limpia y sustituye a cualquier prueba instalada
VERSION=$(cat "$AQUI/VERSION")
[ "${KNIGHTOS_ENTREGA:-}" = 1 ] || VERSION="$VERSION~prueba.$(date +%Y%m%d%H%M)"
: "${KNIGHTOS_FIRMA:?falta KNIGHTOS_FIRMA (carpeta GnuPG con la clave del repositorio; ver firmar.sh)}"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT

# ------------------------------------------------------------------ knightos-base
D="$T/knightos-base"
mkdir -p "$D/DEBIAN" "$D/opt/knightos/instalador" "$D/usr/bin" "$D/usr/share/applications" \
         "$D/usr/share/icons/hicolor/scalable/apps" "$D/usr/lib/systemd/user"
# El instalador tal cual está en git (sin pruebas ni copias locales)
git -C "$RAIZ" archive HEAD | tar -x -C "$D/opt/knightos/instalador"
rm -rf "$D/opt/knightos/instalador/docs/capturas"
python3 -I "$RAIZ/docs/enlaces-amazon.py" quitar "$D/opt/knightos/instalador/docs"
rm -f "$D/opt/knightos/instalador/docs/COMPRAR.md" "$D/opt/knightos/instalador/docs/WHERE-TO-BUY.md"   # solo en la web de GitHub
! grep -rqE 'link\.amazon|tag=[a-z]+-21' "$D/opt/knightos/instalador" || { echo 'hay enlaces de afiliado dentro del paquete'; exit 1; }
cp "$AQUI/knightos.svg" "$D/usr/share/icons/hicolor/scalable/apps/knightos.svg"
cp "$AQUI/knightos-nodo.service" "$D/usr/lib/systemd/user/"
cp "$AQUI/knightos-panel" "$AQUI/knightos-instalar" "$AQUI/knightos-forja" "$AQUI/knightos-conocer" "$AQUI/knightos-desinstalar" "$D/usr/bin/"
cp "$AQUI"/*.desktop "$D/usr/share/applications/"
# La panda: quien tiene la sesión abierta puede leerla (knightos-conocer solo hace lecturas)
mkdir -p "$D/usr/lib/udev/rules.d"; install -m 644 "$AQUI/60-knightos-panda.rules" "$D/usr/lib/udev/rules.d/"
# Fondos de pantalla: aparecen en el selector de KDE y de GNOME; no se cambia el fondo de nadie sin pedirlo
mkdir -p "$D/usr/share/backgrounds/knightos" "$D/usr/share/gnome-background-properties"
cp "$AQUI"/fondos/*.jpg "$D/usr/share/backgrounds/knightos/"
{ echo '<?xml version="1.0"?>'; echo '<!DOCTYPE wallpapers SYSTEM "gnome-wp-list.dtd">'; echo '<wallpapers>'
  for f in "$AQUI"/fondos/*.jpg; do n=$(basename "$f" .jpg)
    echo "  <wallpaper deleted=\"false\"><name>${n//-/ }</name><filename>/usr/share/backgrounds/knightos/$n.jpg</filename><options>zoom</options></wallpaper>"
    mkdir -p "$D/usr/share/wallpapers/$n/contents/images"
    ln -s "/usr/share/backgrounds/knightos/$n.jpg" "$D/usr/share/wallpapers/$n/contents/images/$(magick identify -format %wx%h "$f" 2>/dev/null || echo 1920x1080).jpg"
    printf '{"KPlugin":{"Id":"%s","Name":"%s","Authors":[{"Name":"KnightCorp"}]}}\n' "$n" "${n//-/ }" > "$D/usr/share/wallpapers/$n/metadata.json"
  done; echo '</wallpapers>'; } > "$D/usr/share/gnome-background-properties/knightos.xml"
chmod 755 "$D/usr/bin/"*
# El panel añade módulos con este programa (sin contraseña, solo él: comprueba el nombre del módulo)
mkdir -p "$D/usr/lib/knightos" "$D/etc/sudoers.d"
install -m 755 "$AQUI/knightos-modulo" "$D/usr/lib/knightos/knightos-modulo"
python3 -I -c 'import json, sys
print(*(m["paquete"] for m in json.load(open(sys.argv[1], encoding="utf-8"))["modulos"]), "knightos-full", sep="\n")' \
  "$RAIZ/conf/modulos.json" > "$D/usr/lib/knightos/modulos.lista"; chmod 644 "$D/usr/lib/knightos/modulos.lista"
/usr/sbin/visudo -cqf "$AQUI/knightos.sudoers"      # una regla mal escrita dejaría sudo inservible
install -m 440 "$AQUI/knightos.sudoers" "$D/etc/sudoers.d/knightos"
# La clave pública con la que apt comprueba el repositorio
mkdir -p "$D/usr/share/keyrings"
gpg --homedir "$KNIGHTOS_FIRMA" --batch --yes --quiet --export -o "$D/usr/share/keyrings/knightos.gpg"
[ -s "$D/usr/share/keyrings/knightos.gpg" ] || { echo "no hay ninguna clave en $KNIGHTOS_FIRMA"; exit 1; }
chmod 644 "$D/usr/share/keyrings/knightos.gpg"
DEPENDS=$(grep -v '^#' "$RAIZ/conf/paquetes.conf" | while read -r g deb resto; do [ -n "$deb" ] && printf '%s, ' "$deb"; done)
cat > "$D/DEBIAN/control" <<E
Package: knightos-base
Version: $VERSION
Section: misc
Priority: optional
Architecture: amd64
Maintainer: KnightCorp <knightos@localhost>
Depends: ${DEPENDS}python3-venv, adb, xdg-utils, sudo, dbus-user-session, iproute2
Description: Knight OS: núcleo, panel de control e instalador
 Nodo de cada equipo (estado, recursos y enlaces seguros entre equipos),
 panel de control KnightCorp y asistente para instalar los módulos.
E
cat > "$D/DEBIAN/postinst" <<'E'
#!/bin/sh
set -e
# El nodo arranca con la sesión de cada usuario (y sin sesión si ese usuario tiene «linger»)
systemctl --global enable knightos-nodo.service >/dev/null 2>&1 || true
udevadm control --reload >/dev/null 2>&1 || true
# En Windows (WSL), el programa que ve la gráfica está en una carpeta que Debian no mira
[ -x /usr/lib/wsl/lib/nvidia-smi ] && [ ! -e /usr/local/bin/nvidia-smi ] && ln -s /usr/lib/wsl/lib/nvidia-smi /usr/local/bin/nvidia-smi || true
# Ubuntu no deja que un programa sin permiso cree una jaula: se le da a bubblewrap, y solo si nadie se lo ha dado ya
R=/proc/sys/kernel/apparmor_restrict_unprivileged_userns
if [ -f "$R" ] && [ "$(cat "$R")" = 1 ] && [ -d /etc/apparmor.d ] && ! grep -rqs '/usr/bin/bwrap' /etc/apparmor.d; then
  printf '%s\n' '# Knight OS: la jaula de la Forja' 'abi <abi/4.0>,' 'include <tunables/global>' \
    'profile knightos-bwrap /usr/bin/bwrap flags=(unconfined) {' '  userns,' '}' > /etc/apparmor.d/knightos-bwrap
  apparmor_parser -r /etc/apparmor.d/knightos-bwrap >/dev/null 2>&1 || rm -f /etc/apparmor.d/knightos-bwrap
fi
exit 0
E
cat > "$D/DEBIAN/prerm" <<'E'
#!/bin/sh
set -e
[ "$1" = remove ] && systemctl --global disable knightos-nodo.service >/dev/null 2>&1 || true
if [ "$1" = remove ] && [ -f /etc/apparmor.d/knightos-bwrap ]; then
  apparmor_parser -R /etc/apparmor.d/knightos-bwrap >/dev/null 2>&1 || true; rm -f /etc/apparmor.d/knightos-bwrap
fi
exit 0
E
chmod 755 "$D/DEBIAN/postinst" "$D/DEBIAN/prerm"
dpkg-deb --root-owner-group -Zxz --build "$D" "$SAL/repo/knightos-base_${VERSION}_amd64.deb" >/dev/null
echo "  knightos-base_${VERSION}_amd64.deb"

cp "$AQUI/instalar.sh" "$SAL/instalar.sh"; chmod 755 "$SAL/instalar.sh"
cp "$RAIZ/windows/"*.cmd "$SAL/"; mkdir -p "$SAL/windows"; cp "$RAIZ/windows/"*.ps1 "$SAL/windows/"
# El manual, a la vista y como .txt: se abre con doble clic en cualquier equipo
cp "$T/knightos-base/opt/knightos/instalador/docs/MANUAL.md" "$SAL/LEEME.txt"; cp "$T/knightos-base/opt/knightos/instalador/docs/MANUAL.en.md" "$SAL/README.txt"
# El Linux ya preparado y el adb de Windows (el de Google, tal cual), para no necesitar internet
if [ -n "$ALM" ]; then for f in debian-wsl.tar.gz platform-tools-windows.zip; do [ ! -f "$ALM/windows/$f" ] || cp --reflink=auto "$ALM/windows/$f" "$SAL/windows/"; done; fi

# ------------------------------------------------------------------ módulos (del almacén) e índice del repositorio
if [ -n "$ALM" ]; then
  python3 -I "$AQUI/empaquetar_almacen.py" "$ALM" "$SAL/repo" --version "$VERSION"
else
  python3 -I "$AQUI/indexar.py" "$SAL/repo"
  echo "Repositorio: $SAL/repo (solo la base: sin almacén no hay módulos)"
fi
"$AQUI/firmar.sh" "$SAL/repo" "$SAL/knightos.gpg"
