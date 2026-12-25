"""Código de un solo uso para emparejar un móvil (o entrar desde un navegador de fuera) sin contraseña.

El conductor: desde internet ya no vale la contraseña. Ejecútalo en el PC de PREX y escribe el código en la
app, en el campo de la contraseña. Vale 10 minutos y una sola vez; el servidor solo guarda su huella.

    .venv/bin/python tools/codigo_emparejar.py
"""
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

# Same data folder as the running server (PREX_DATA_DIR in .env); nothing else is read from .env.
env = ROOT / ".env"
if not os.environ.get("PREX_DATA_DIR"):
    os.environ.pop("PREX_DATA_DIR", None)
if "PREX_DATA_DIR" not in os.environ and env.exists():
    for line in env.read_text().splitlines():
        if line.startswith("PREX_DATA_DIR="):
            value = line.split("=", 1)[1].strip().strip("\"'")
            if value:   # empty means the default, as in run.py; a relative path starts at the server folder
                os.environ["PREX_DATA_DIR"] = str(ROOT / value)

from app.prex_auth import PAIR_CODE_SECONDS, new_pair_code  # noqa: E402

if __name__ == "__main__":
    print(f"Código de un solo uso (válido {PAIR_CODE_SECONDS // 60} min): {new_pair_code()}")
