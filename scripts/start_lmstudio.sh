#!/usr/bin/env bash
# start-lmstudio.sh - Auto-start LM Studio with a specific model
set -euo pipefail

# Configuración
LM_STUDIO_PATH="${HOME}/.local/share/lm-studio"  # o la ruta donde tengas LM Studio
MODEL_NAME="qwen3-4b-instruct"  # Cambia por el modelo que tengas descargado
LM_STUDIO_BIN="${HOME}/Applications/LM Studio.app/Contents/MacOS/LM Studio"

# Detectar sistema operativo
OS_TYPE=$(uname -s)

if [[ "$OS_TYPE" == "Darwin" ]]; then
    # macOS - ruta por defecto de LM Studio
    if [[ -x "/Applications/LM Studio.app/Contents/MacOS/LM Studio" ]]; then
        LM_STUDIO_BIN="/Applications/LM Studio.app/Contents/MacOS/LM Studio"
    elif [[ -x "$LM_STUDIO_PATH/LM Studio" ]]; then
        LM_STUDIO_BIN="$LM_STUDIO_PATH/LM Studio"
    else
        echo "⚠️  LM Studio no encontrado. Instálalo desde https://lmstudio.ai"
        exit 1
    fi
elif [[ "$OS_TYPE" == "Linux" ]]; then
    # Linux - LM Studio desde AppImage o Snap/Flatpak
    if command -v lm-studio &> /dev/null; then
        LM_STUDIO_BIN="lm-studio"
    else
        echo "⚠️  LM Studio no encontrado. Instálalo o agrega al PATH"
        exit 1
    fi
else
    echo "⚠️  Sistema operativo no soportado: $OS_TYPE"
    exit 1
fi

# Verificar si ya está corriendo
if lsof -i :1234 &> /dev/null; then
    echo "✅ LM Studio ya está corriendo en puerto 1234"
    exit 0
fi

echo "🚀 Iniciando LM Studio..."

# Iniciar LM Studio en background
if [[ "$OS_TYPE" == "Darwin" ]]; then
    open -a "LM Studio" --args --model "$MODEL_NAME" 2>/dev/null || \
    "$LM_STUDIO_BIN" &
elif [[ "$OS_TYPE" == "Linux" ]]; then
    "$LM_STUNITY_BIN" & 2>/dev/null || \
    "$LM_STUDIO_BIN" --model "$MODEL_NAME" & 2>/dev/null || \
    "$LM_STUDIO_BIN" &
fi

# Esperar a que esté disponible
echo "⏳ Esperando a que LM Studio escuche en puerto 1234..."
for i in {1..30}; do
    if curl -s http://127.0.0.1:1234/v1/models > /dev/null 2>&1; then
        echo "✅ LM Studio listo en http://127.0.0.1:1234"
        exit 0
    fi
    sleep 2
done

echo "⚠️  LM Studio no respondió en 60 segundos"
exit 1