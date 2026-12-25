#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# Opcional: el acceso del Tesla no debe impedir el arranque de PREX.
if [[ "${PREX_CASTLA_REMOTE:-true}" == "true" ]] && [[ -f scripts/castla_remote.py ]]; then
    timeout --kill-after=1s 5s "${PREX_PYTHON:-.venv/bin/python}" -u scripts/castla_remote.py --start \
        || printf '%s\n' 'Castla: comprobación no disponible; PREX continúa.'
fi
# run.py carga .env antes de iniciar y supervisar los servicios propios.
exec "${PREX_PYTHON:-.venv/bin/python}" -u run.py
