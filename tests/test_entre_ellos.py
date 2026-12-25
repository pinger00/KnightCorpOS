"""«debería distinguir si hablamos entre nosotros o con él»."""
import time

import pytest

from app import prex_realtime as rt, prex_speakers as sp

@pytest.fixture
def modelo(monkeypatch):
    dijo = {"palabra": "IA", "llamadas": 0}
    def completion(*_a, **_k):
        dijo["llamadas"] += 1
        return {"content": dijo["palabra"]}, None
    monkeypatch.setattr(rt, "_lmstudio_completion", completion)
    monkeypatch.setattr(sp, "known_people", lambda: ["Laura", "Alex"])
    return dijo


def test_nombre_entre_comas_es_para_la_otra_persona(modelo):
    assert rt._para_otra_persona("¿Qué te interesa, Laura?") is True
    assert rt._para_otra_persona("Laura, ¿tienes frío?") is True
    assert rt._para_otra_persona("Explícale a Laura cuál es tu música favorita.") is False
    assert rt._para_otra_persona("Estoy hablando con Laura que está") is False
    assert modelo["llamadas"] == 0


def test_nombrar_a_prex_siempre_es_para_el(modelo):
    modelo["palabra"] = "OTRA"
    assert rt._para_otra_persona("KITT, ¿qué hora es?") is False
    assert rt._para_otra_persona("Mira qué atardecer") is True


def test_sin_modelo_contesta_como_siempre(monkeypatch):
    monkeypatch.setattr(sp, "known_people", lambda: [])
    def falla(*_a, **_k):
        raise RuntimeError("LM Studio caído")
    monkeypatch.setattr(rt, "_lmstudio_completion", falla)
    assert rt._para_otra_persona("Cariño, ¿paramos?") is False


def test_solo_con_copiloto_y_no_tras_una_pregunta(modelo, monkeypatch):
    modelo["palabra"] = "OTRA"
    monkeypatch.setattr(rt, "_copiloto_a_bordo", lambda: False)
    assert rt._hablan_entre_ellos("Mira qué atardecer") is False                 # alone: everything is for PREX
    monkeypatch.setattr(rt, "_copiloto_a_bordo", lambda: True)
    assert rt._hablan_entre_ellos("Mira qué atardecer") is True
    rt._remember_spoken("¿Te lo leo?")
    assert rt._hablan_entre_ellos("No, no me lo leas") is False                  # the answer to its question
    rt._last_spoken["at"] = time.time() - rt.PREGUNTA_ABIERTA_S - 1
    assert rt._hablan_entre_ellos("Mira qué atardecer") is True
    monkeypatch.setenv("PREX_ENTRE_ELLOS", "0")
    assert rt._hablan_entre_ellos("Mira qué atardecer") is False
