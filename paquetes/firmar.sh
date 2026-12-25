#!/usr/bin/env bash
# Firma el índice del repositorio: apt rechaza cualquier paquete que no esté en un índice firmado con nuestra clave.
# Hace falta porque el panel añade módulos sin contraseña (knightos-modulo) desde una carpeta que otros podrían tocar.
#
# Uso: KNIGHTOS_FIRMA=<carpeta GnuPG con la clave> paquetes/firmar.sh <repo> [salida-clave-pública]
#   La carpeta de la clave NUNCA va en git, ni en el USB, ni en los paquetes: solo la parte pública (knightos.gpg).
set -euo pipefail
REPO=$(cd "${1:?Uso: firmar.sh <repo> [clave-pública]}" && pwd); PUB=${2:-}
: "${KNIGHTOS_FIRMA:?falta KNIGHTOS_FIRMA (carpeta GnuPG con la clave del repositorio)}"
G=(gpg --homedir "$KNIGHTOS_FIRMA" --batch --yes --quiet)
cd "$REPO"; [ -s Packages ] && [ -s Packages.gz ] || { echo "falta el índice (Packages) en $REPO"; exit 1; }
{ printf 'Origin: KnightCorp\nLabel: Knight OS\nSuite: knightos\nCodename: knightos\nArchitectures: amd64 all\nDate: %s\nSHA256:\n' "$(LC_ALL=C date -Ru)"
  for f in Packages Packages.gz; do printf ' %s %s %s\n' "$(sha256sum "$f" | cut -d' ' -f1)" "$(stat -c %s "$f")" "$f"; done; } > Release
"${G[@]}" --clearsign -o InRelease Release && rm -f Release
[ -z "$PUB" ] || "${G[@]}" --export -o "$PUB"
echo "  repositorio firmado"
