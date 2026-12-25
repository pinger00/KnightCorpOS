"""El informe en inglés, con la misma tabla que la página (static/idioma-en.js). En castellano no cambia nada."""
from __future__ import annotations

import json
import os
import re
from functools import lru_cache
from pathlib import Path


def ingles() -> bool:
    return os.getenv("PREX_DEFAULT_LANGUAGE", "es").strip().lower().startswith("en")


@lru_cache(maxsize=1)
def _tabla() -> tuple[dict[str, str], list[tuple[re.Pattern[str], str]]]:
    texto = (Path(__file__).resolve().parent / "static" / "idioma-en.js").read_text(encoding="utf-8")
    pares = json.loads("[" + texto.split("var TABLA = [", 1)[1].split("\n  ];", 1)[0] + "]")
    moldes = [(re.compile("(.*?)".join(re.escape(x) for x in a.split("{}")), re.S), b) for a, b in pares if "{}" in a]
    moldes.sort(key=lambda m: -len(m[0].pattern))   # primero el más concreto
    exactas = {a: b for a, b in pares if "{}" not in a}
    for a, b in list(exactas.items()):   # y cada frase suelta de los textos largos
        unas, otras = a.split(". "), b.split(". ")
        if len(unas) == len(otras) > 1:
            for i, (x, y) in enumerate(zip(unas, otras)):
                fin = "." if i < len(unas) - 1 else ""
                exactas.setdefault(x + fin, y + fin)
    return exactas, moldes


def _frase(texto: str) -> str:
    limpio = " ".join(texto.split())
    exactas, moldes = _tabla()
    dicho = exactas.get(limpio)
    if dicho is None:
        for molde, ingles_ in moldes:
            hallado = molde.fullmatch(limpio)
            if hallado:
                trozos = iter(hallado.groups())
                dicho = re.sub(r"\{\}", lambda _: re.sub(r"(\d),(\d{1,2})(?!\d)", r"\1.\2", _frase(next(trozos))), ingles_)
                break
    if dicho is None and ". " in limpio:   # varias frases seguidas: una a una
        frases = [x + "." for x in limpio.split(". ")]
        frases[-1] = frases[-1][:-1]
        hechas = [_frase(x) for x in frases]
        hechas = [_frase(x[:-1]) + "." if h == x and x.endswith(".") else h for x, h in zip(frases, hechas)]
        dicho = " ".join(hechas) if hechas != frases else None
    if dicho is None:
        return texto
    return (" " if texto[:1].isspace() else "") + dicho + (" " if texto[-1:].isspace() else "")


def traduce(texto: str) -> str:
    """Traduce lo que se ve; las etiquetas (<b>, <font>…) se quedan como están."""
    if not ingles():
        return texto
    return "".join(x if x.startswith("<") else _frase(x) for x in re.split(r"(<[^<>]*>)", str(texto)) if x)
