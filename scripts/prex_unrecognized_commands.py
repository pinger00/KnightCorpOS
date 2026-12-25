#!/usr/bin/env python3
"""List recent Voicebox command candidates that PREX did not route."""
import argparse
from datetime import datetime
import os
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
VENV_PYTHON = ROOT / ".venv" / "bin" / "python"
if VENV_PYTHON.is_file() and Path(sys.prefix).resolve() != (ROOT / ".venv").resolve():
    os.execv(str(VENV_PYTHON), [str(VENV_PYTHON), __file__, *sys.argv[1:]])

sys.path.insert(0, str(ROOT))
os.environ.setdefault("PREX_STARTUP_CHECKS", "false")

from app.prex_integration import recent_unrecognized_commands


def main():
    parser = argparse.ArgumentParser(description="Muestra comandos Voicebox no reconocidos")
    parser.add_argument("--limit", type=int, default=50)
    parser.add_argument("--markdown", action="store_true", help="Salida Markdown para pegar en una nota o conversación")
    args = parser.parse_args()
    rows = recent_unrecognized_commands(args.limit)
    if not rows:
        print("No hay comandos no reconocidos registrados.")
        return 0
    if args.markdown:
        print("# Comandos Voicebox no reconocidos")
        print()
        print("| id | fecha | perfil | idioma | motivo | transcripción |")
        print("|---:|---|---|---|---|---|")
        for row in rows:
            ts = datetime.fromtimestamp(row["ts"]).strftime("%Y-%m-%d %H:%M:%S") if row.get("ts") else "sin fecha"
            text = str(row.get("text") or "").replace("|", "\\|").replace("\n", " ")
            print(f"| {row['id']} | {ts} | {row.get('profile') or '-'} | {row.get('language') or '-'} | {row.get('reason') or '-'} | {text} |")
        return 0
    for row in rows:
        ts = datetime.fromtimestamp(row["ts"]).strftime("%Y-%m-%d %H:%M:%S") if row.get("ts") else "sin fecha"
        print(f"#{row['id']} {ts} [{row.get('profile') or '-'} / {row.get('language') or '-'}] {row.get('reason') or '-'}")
        print(f"  {row.get('text') or ''}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
