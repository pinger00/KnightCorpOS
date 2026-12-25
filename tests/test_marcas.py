"""Ninguna marca (%CONDUCTOR%…) puede llegar a quien habla con PREX: siempre dentro de casa()."""
import ast
import re
from pathlib import Path

from app import prex_casa

APP = Path(prex_casa.__file__).parent


def test_marcas_siempre_dentro_de_casa():
    sueltas, usadas = [], set()
    for f in sorted(APP.glob("*.py")):
        if f.name == "prex_casa.py":
            continue
        arbol = ast.parse(f.read_text(encoding="utf-8"))
        dentro = {id(x) for n in ast.walk(arbol) if isinstance(n, ast.Call) and getattr(n.func, "id", "") == "casa" for x in ast.walk(n)}
        for n in ast.walk(arbol):
            if isinstance(n, ast.Constant) and isinstance(n.value, str):
                marcas = [m for m in re.findall(r"%[A-Za-z][A-Za-z_]{3,}%", n.value)]
                usadas |= set(marcas)
                if marcas and id(n) not in dentro:
                    sueltas.append((f.name, n.lineno, marcas))
    assert sueltas == []
    assert usadas <= set(prex_casa._MARCAS), usadas - set(prex_casa._MARCAS)


def test_no_queda_ninguna_al_cambiarlas():
    assert "%" not in "".join(prex_casa._MARCAS.values())
