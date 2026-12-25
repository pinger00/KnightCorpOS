#!/usr/bin/env bash
# Lo que se descarga de la Release para empezar sin USB: KnightOS.deb (Debian y Ubuntu) y KnightOS-Windows.zip.
# Se lanza desde la copia preparada por publicar.sh, que ya lleva la cuenta de GitHub puesta.
# Uso: KNIGHTOS_FIRMA=<carpeta GnuPG> paquetes/para-github.sh <carpeta nueva>
set -euo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd); RAIZ=$(dirname "$AQUI"); D=${1:?falta la carpeta de salida}
[ ! -e "$D" ] || { echo "ya existe: $D"; exit 1; }
grep -qE '^cuenta=[A-Za-z0-9-]+$' "$RAIZ/conf/github.conf" || { echo "falta la cuenta en conf/github.conf: usa la copia de publicar.sh"; exit 1; }
[ -z "$(git -C "$RAIZ" status --porcelain)" ] || { echo "hay cambios sin guardar en $RAIZ"; exit 1; }
mkdir -p "$D"; T=$(mktemp -d); trap 'rm -r "$T"' EXIT
"$AQUI/construir.sh" "$T/salida" >/dev/null
cp "$T"/salida/repo/knightos-base_*_amd64.deb "$D/KnightOS.deb"
mkdir -p "$T/zip/KnightOS/windows"
cp "$RAIZ/windows/Instalar en Windows.cmd" "$T/zip/KnightOS/"; cp "$RAIZ"/windows/*.ps1 "$T/zip/KnightOS/windows/"
(cd "$T/zip" && python3 -I -m zipfile -c "$T/KnightOS-Windows.zip" KnightOS); cp "$T/KnightOS-Windows.zip" "$D/"
(cd "$D" && sha256sum KnightOS.deb KnightOS-Windows.zip)
