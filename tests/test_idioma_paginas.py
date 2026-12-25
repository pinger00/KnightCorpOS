"""En inglés las páginas cargan static/idioma-en.js; en castellano, ni se menciona."""
import re
import unittest
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1] / "app"


class IdiomaPaginas(unittest.TestCase):
    def test_todas_las_paginas_lo_cargan_solo_en_ingles(self):
        for f in (RAIZ / "templates").glob("*.html"):
            if f.name != "login.html":   # esa trae los dos idiomas dentro
                self.assertIn('{% if casa_en %}<script src="/static/idioma-en.js"></script>{% endif %}', f.read_text(encoding="utf-8"), f.name)

    def test_tabla_sin_repetidos_y_con_los_mismos_huecos(self):
        texto = (RAIZ / "static" / "idioma-en.js").read_text(encoding="utf-8")
        pares = re.findall(r'\["((?:[^"\\]|\\.)*)", "((?:[^"\\]|\\.)*)"\]', texto)
        self.assertGreater(len(pares), 300)
        claves = [a for a, _ in pares]
        self.assertEqual([], sorted({c for c in claves if claves.count(c) > 1}))
        for a, b in pares:
            self.assertEqual(a.count("{}"), b.count("{}"), a)

    def test_ayuda_traducida(self):
        html = (RAIZ / "templates" / "index.html").read_text(encoding="utf-8")
        tabla = (RAIZ / "static" / "idioma-en.js").read_text(encoding="utf-8")
        html = re.sub(r"<(script|style)\b.*?</\1>", "", html, flags=re.S)
        for t in re.findall(r">([^<>{}]+)<", html):
            t = " ".join(t.split())
            if re.search(r"[¿¡ñáéíóú«]", t) and "PREX" not in t:
                self.assertIn('["' + t + '"', tabla)


if __name__ == "__main__":
    unittest.main()
