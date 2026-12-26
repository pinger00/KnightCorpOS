#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
python3 -c 'import sys; assert sys.version_info >= (3,11), "Se necesita Python 3.11+"'
python3 -m venv .venv
# Con Python 3.13, las versiones exactas con las que se prueba (oído incluido); con otro, las compatibles
if python3 -c 'import sys; sys.exit(sys.version_info[:2] != (3,13))'; then .venv/bin/python -m pip install -r requirements-lock.txt
else
  .venv/bin/python -m pip install -r requirements.txt
  if [[ "${1:-}" == "--stt" ]]; then .venv/bin/python -m pip install -r requirements-stt.txt; fi
fi
./install-tts.sh
printf 'Instalación terminada. Configura .env y ejecuta ./exec.sh\n'
