#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
python3 -c 'import sys; assert sys.version_info >= (3,11), "Se necesita Python 3.11+"'
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
if [[ "${1:-}" == "--stt" ]]; then .venv/bin/python -m pip install -r requirements-stt.txt; fi
./install-tts.sh
printf 'Instalación terminada. Configura .env y ejecuta ./exec.sh\n'
