"""Mirada de PrexPilot: solo se dice si el conductor lo pregunta; el endpoint valida y limita."""
import base64
import time

import app.prex_mirada as m
from app.prex_realtime import _plain_words

JPEG = b"\xff\xd8" + b"x" * 100


def test_preguntas():
    si = ["¿Por qué se ha soltado?", "por qué ha soltado PrexPilot", "¿Por qué se ha desenganchado?", "¿por qué se soltó?",
          "por qué ha dejado de conducir"]
    no = ["por qué quitas la música", "por qué se desconecta el bluetooth", "por qué llueve", "pon música"]
    assert all(m.es_pregunta(_plain_words(q)) for q in si)
    assert not any(m.es_pregunta(_plain_words(q)) for q in no)


def test_procesar_no_anuncia_y_responde(tmp_path, monkeypatch):
    monkeypatch.setattr(m, "DIR", tmp_path)
    dichas = []
    frase = m.procesar({"quien": "solo"}, JPEG, completar=lambda *a, **k: ({"content": "Hay obras: conduce tú."}, "x"),
                       decir=dichas.append)
    assert frase == "Hay obras: conduce tú." and dichas == []
    assert m.respuesta() == "Hay obras: conduce tú."
    assert m.es_pregunta(_plain_words("¿qué ha pasado?"))
    assert m.respuesta(ahora=lambda: time.time() + 300).startswith("Hace 5 minutos: ")
    assert m.respuesta(ahora=lambda: time.time() + 3600) == "No tengo ninguna mirada reciente de PrexPilot."


def test_sin_lmstudio_guarda_y_lo_dice(tmp_path, monkeypatch):
    monkeypatch.setattr(m, "DIR", tmp_path)
    def falla(*a, **k): raise RuntimeError("sin modelo")
    assert m.procesar({}, JPEG, completar=falla, decir=lambda t: None) is None
    assert m.respuesta() == "Guardé la foto, pero no he podido analizarla."
    assert len(list(tmp_path.glob("*.jpg"))) == 1


def test_recibir_valida_y_limita():
    t = [1e9]
    ok = {"estado": {"kmh": 50}, "foto": base64.b64encode(JPEG).decode()}
    assert m.recibir(ok, lanzar=False, ahora=lambda: t[0])[1] == 202
    assert m.recibir(ok, lanzar=False, ahora=lambda: t[0])[1] == 429
    t[0] += m.ESPERA_S + 1
    assert m.recibir(ok, lanzar=False, ahora=lambda: t[0])[1] == 202
    assert m.recibir({"estado": {}}, lanzar=False, ahora=lambda: t[0] + 100)[1] == 400
    assert m.recibir({"estado": {}, "foto": base64.b64encode(b"hola").decode()}, lanzar=False, ahora=lambda: t[0] + 200)[1] == 400
    assert m.recibir({"estado": {}, "foto": "%%%"}, lanzar=False, ahora=lambda: t[0] + 300)[1] == 400
