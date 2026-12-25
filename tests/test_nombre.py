"""El asistente se llama como el coche (prex_nombre.py); por dentro sigue siendo PREX."""
import json

import pytest

from app import prex_nombre as pn


def con(monkeypatch, nombre, oido=(), dicho=""):
    for k in ("NOMBRE", "OIDO", "DICHO", "_OIDO"):
        monkeypatch.setattr(pn, k, getattr(pn, k))   # vuelven solos al acabar
    pn._cargar({"nombre": nombre, "oido": list(oido), "dicho": dicho})


@pytest.mark.parametrize("nombre", ["", "KITT", "karr", "Prex", "x" * 40, "a\nb", "123", "<b>", "%CONDUCTOR%"])
def test_sin_nombre_valido_queda_prex(monkeypatch, nombre):
    con(monkeypatch, nombre)
    assert not pn.propio() and pn.sale("Soy PREX") == "Soy PREX" and pn.entra("Rayo, para") == "Rayo, para"
    m = [{"role": "user", "content": "PREX"}]
    assert pn.al_modelo(m)[0] is m


def test_entra_y_sale(monkeypatch):
    con(monkeypatch, "Halcón")
    for oido in ("Halcón, sube la música", "halcon, sube la música", "HALCÓN, sube la música", "Halcon, sube la música"):
        assert pn.entra(oido) == "PREX, sube la música"
    assert pn.entra("pásame con halcón") == "pásame con PREX"
    assert pn.entra("he visto un halcón en el campo") == "he visto un halcón en el campo"
    assert pn.sale("PREX y KITT; PrexPilot no cambia") == "Halcón y KITT; PrexPilot no cambia"
    assert pn.sale("Eres PREX, Proyecto Robótico Eléctrico X: la inteligencia") == "Eres Halcón: la inteligencia"


def test_palabra_corriente(monkeypatch):
    con(monkeypatch, "Blanco")
    assert pn.entra("mi coche es blanco") == "mi coche es blanco"
    assert pn.entra("Oye blanco, abre el maletero") == "Oye PREX, abre el maletero"


@pytest.mark.parametrize("nombre", ["Halcón", "Rayo Azul", "R2-D2"])
def test_del_modelo_a_trozos(monkeypatch, nombre):
    con(monkeypatch, nombre)
    texto = f"Hola, soy {nombre}. Todo bien, y {nombre} va contigo. Fin"
    for n in (1, 2, 3, 7, 50):
        trozos = [texto[i:i + n] for i in range(0, len(texto), n)]
        assert "".join(pn.del_modelo(iter(trozos))) == "Hola, soy PREX. Todo bien, y PREX va contigo. Fin"


def test_al_modelo_no_toca_imagenes_ni_nombres_de_herramienta(monkeypatch):
    con(monkeypatch, "Halcón")
    m, t = pn.al_modelo([{"role": "user", "content": [{"type": "text", "text": "PREX"}, {"type": "image_url", "image_url": {"url": "PREX"}}]}],
                        [{"type": "function", "function": {"name": "PREX", "description": "de PREX"}}])
    assert m[0]["content"][0]["text"] == "Halcón" and m[0]["content"][1]["image_url"]["url"] == "PREX"
    assert t[0]["function"] == {"name": "PREX", "description": "de Halcón"}


def test_servidor_entero(monkeypatch):
    """Por la web: se le llama por el nombre del coche y así contesta, y las reglas de siempre siguen valiendo."""
    from flask import Flask, jsonify, request
    con(monkeypatch, "Halcón")
    app = Flask(__name__)
    pn.registrar(app)
    visto = {}

    @app.post("/api/lmstudio/chat")
    def chat():
        visto["q"] = request.get_json()["text"]
        visto["h"] = request.get_json()["history"][0]["content"]
        return jsonify(answer="PREX a la escucha")

    @app.get("/")
    def pagina():
        return "<p>PREX</p><script>window.PREX_NOMBRE=1</script>"
    c = app.test_client()
    r = c.post("/api/lmstudio/chat", json={"text": "Halcón, marca", "history": [{"content": "Soy Halcón"}]})
    assert r.get_json()["answer"] == "Halcón a la escucha" and visto["q"] == "PREX, marca" and visto["h"] == "Soy PREX"
    assert c.get("/").get_data(as_text=True) == "<p>Halcón</p><script>window.PREX_NOMBRE=1</script>"


def test_formas_en_que_se_oye(monkeypatch):
    con(monkeypatch, "Halcón", ["al con", "alcon", "que", "a"])
    assert pn.OIDO == ["al con", "alcon"]
    assert pn.entra("Al con, sube la música") == "PREX, sube la música" == pn.entra("Alcón, sube la música")
    assert pn.entra("Al con sube la música") == "PREX sube la música"
    assert pn.entra("vete al con de siempre") == "vete al con de siempre"
    assert pn.entra("Falcón, para") == "PREX, para"            # nunca oído, pero casi igual y llamándole
    assert pn.entra("Balcón abierto") == "Balcón abierto"
    assert pn.entra("Bueno, sube la música") == "Bueno, sube la música"


def test_como_suena(monkeypatch):
    from app.prex_realtime import _localize_spoken_text
    con(monkeypatch, "X-Wing", dicho="Equis Uing")
    assert _localize_spoken_text("Hola, soy X-Wing.", "es") == "Hola, soy Equis Uing."
    assert pn.sale("PREX") == "X-Wing"


def test_guardar_y_pagina(monkeypatch, tmp_path):
    from flask import Flask

    from app import prex_casa
    con(monkeypatch, "")
    monkeypatch.setattr(prex_casa, "FICHERO", tmp_path / "casa.json")
    (tmp_path / "casa.json").write_text('{"conductor": "Alex", "coche": {"modelo": "Model S"}}')
    app = Flask("app", root_path=str(prex_casa.Path(prex_casa.__file__).parent))
    pn.registrar(app)
    c = app.test_client()
    r = c.post("/api/nombre", json={"nombre": "  Halcón ", "oido": ["Al con.", "que"], "dicho": ""}).get_json()
    assert r == {"ok": True, "nombre": "Halcón", "oido": ["al con"]}
    d = json.loads((tmp_path / "casa.json").read_text())
    assert d["conductor"] == "Alex" and d["coche"]["modelo"] == "Model S" and d["coche"]["nombre"] == "Halcón"
    assert 'value="Halcón"' in c.get("/nombre").get_data(as_text=True)
    assert c.post("/api/nombre", json={"nombre": "KITT"}).status_code == 400 and pn.NOMBRE == "Halcón"
    monkeypatch.setattr(pn, "_escuchar", lambda a, i: ["al con", "que"])
    f = c.post("/api/nombre/oir", data={"file": (__import__("io").BytesIO(b"x" * 600), "n.webm")}).get_json()["formas"]
    assert f == [{"texto": "al con", "vale": True}, {"texto": "que", "vale": False}]
    assert c.post("/api/nombre", json={"nombre": ""}).get_json()["nombre"] == "PREX"


def test_las_dos_voces_de_kitt(monkeypatch, tmp_path):
    from flask import Flask

    from app import prex_casa, prex_realtime as rt
    app = Flask("app", root_path=str(prex_casa.Path(prex_casa.__file__).parent))
    pn.registrar(app)
    casa = tmp_path / "casa.json"
    casa.write_text('{"conductor": "Alex", "coche": {"nombre": "Halcón"}}', encoding="utf-8")
    monkeypatch.setattr(prex_casa, "FICHERO", casa)
    monkeypatch.setitem(prex_casa.CASA, "voz_kitt", "a")
    c = app.test_client()
    assert rt._voice_for_language("kitt", "es") == "kitt" and rt._voice_for_language("kitt", "es", "b") == "kitt_b"
    assert c.post("/api/voz-kitt", json={"voz": "b"}).get_json() == {"ok": True, "voz": "b"}
    guardado = json.loads(casa.read_text(encoding="utf-8"))
    assert guardado == {"conductor": "Alex", "coche": {"nombre": "Halcón"}, "voz_kitt": "b"} and prex_casa.leer(casa)["voz_kitt"] == "b"
    assert rt._voice_for_language("kitt", "es") == "kitt_b" and rt._voice_for_language("kitt", "es", "a") == "kitt"
    assert rt._voice_for_language("kitt", "en") == "kitt_en" and rt._voice_for_language("karr", "es") == "karr"
    assert c.post("/api/voz-kitt", json={"voz": "z"}).status_code == 400 and prex_casa.CASA["voz_kitt"] == "b"
    assert 'value="b" checked' in c.get("/nombre").get_data(as_text=True)
    muestra = rt._voxcpm_payload("Hola.", "kitt_b")
    assert muestra["prompt_wav_path"].endswith("kitt_reference_es_b.wav") and muestra["prompt_text"].startswith("He detectado")
