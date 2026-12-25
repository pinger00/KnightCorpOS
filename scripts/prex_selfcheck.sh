#!/usr/bin/env bash
# PREX selfcheck: verifica sintaxis, pruebas y archivos críticos.
# Opcional: ejecuta Guardian en modo simulado con base temporal.
#   PREX_SELFCHECK_WITH_GUARDIAN=1 scripts/prex_selfcheck.sh
set -euo pipefail
cd "$(dirname "$0")/.."
PYTHON_BIN="${PREX_PYTHON:-.venv/bin/python}"
if [[ ! -x "$PYTHON_BIN" ]]; then
  echo "ERROR: no encuentro Python de PREX en $PYTHON_BIN" >&2
  exit 2
fi

echo "[1/5] Sintaxis Python"
"$PYTHON_BIN" -m py_compile app/*.py run.py

echo "[2/5] Sintaxis JavaScript"
node --check app/static/realtime.js
node --check app/static/script.js
node --check app/static/startup.js
node --check app/static/integration.js

echo "[3/5] Pruebas Python offline"
PYTHONPATH=. "$PYTHON_BIN" -m pytest tests -q

echo "[4/5] Pruebas Voicebox JS"
node --test tests/test_voicebox.cjs

echo "[5/5] Archivos críticos"
for path in \
  app/main.py \
  app/prex_realtime.py \
  app/prex_music.py \
  app/prex_vision.py \
  app/static/realtime.js \
  app/static/script.js \
  app/static/startup.js \
  app/templates/index.html \
  app/templates/login.html \
  tools/kinect_snapshot.c \
  tools/kinect_control.c \
  scripts/prex_unrecognized_commands.py \
  .env.example \
  README.md; do
  [[ -f "$path" ]] || { echo "ERROR: falta $path" >&2; exit 3; }
done

# Opcional: Guardian en modo simulado con base temporal
if [[ "${PREX_SELFCHECK_WITH_GUARDIAN:-0}" == "1" ]]; then
  echo "[extra] Guardian simulado"
  if [[ ! -d guardian ]]; then
    echo "ADVERTENCIA: directorio guardian/ no encontrado; se omite."
  else
    tmp_db="$(mktemp -u /tmp/prex-guardian-selfcheck-XXXXXX.sqlite3)"
    trap 'rm -f "$tmp_db"' RETURN
    PREX_SELFCHECK_TMP_DB="$tmp_db" \
    PYTHONPATH=guardian TESSIE_MOCK=true TESSIE_DB_PATH="$tmp_db" \
      "$PYTHON_BIN" -m pytest guardian/tests -q
  fi
fi

echo "PREX selfcheck OK"
