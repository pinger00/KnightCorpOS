#!/bin/bash
# Modelo pequeño de Vosk en castellano (Apache-2.0, alphacephei.com) en assets/vosk-es, para «prepara auto» sin conexión.
set -euo pipefail
D=$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/vosk-es
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
curl -sSfL -o "$T/m.zip" https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip
unzip -q "$T/m.zip" -d "$T"
rm -rf "$D"; mkdir -p "$D"; cp -r "$T"/vosk-model-small-es-0.42/* "$D/"
echo "vosk-model-small-es-0.42" > "$D/uuid"   # StorageService.unpack lo compara para saber si ya está copiado
echo "modelo en $D ($(du -sh "$D" | cut -f1))"
