#!/usr/bin/env bash
# Arranca LM Studio sin ventana y carga el modelo de día, con los mismos ajustes que usa KnightCorp Core.
# Solo en un equipo con el cerebro y sin Core: con Core en el mismo equipo, lo hace él.
set -euo pipefail
LMS="${PREX_LMS_BIN:-$HOME/.lmstudio/bin/lms}"
MODELO=$(cat "$HOME/.config/prex/modelo-de-dia" 2>/dev/null || true)
[ -x "$LMS" ] || { echo "no está LM Studio ($LMS)"; exit 1; }
"$HOME/.local/bin/knightos-lmstudio"
[ -n "$MODELO" ] || { echo "sin modelo elegido"; exit 0; }
"$LMS" ps --json | grep -qF "\"$MODELO\"" || "$LMS" load "$MODELO" -c "${PREX_LMSTUDIO_CONTEXT:-16384}" --parallel 1 --identifier "$MODELO" -y
