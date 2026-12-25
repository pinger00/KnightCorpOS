"""Modo acampada / perro / mantener clima (Tessie set_climate_keeper_mode), en el grupo clima."""
import json

import pytest

from app import prex_commands as pc
from app import prex_realtime as rt
from app.prex_tessie_tools import physical_action_requested


@pytest.mark.parametrize("text,mode", [
    ("Pon el modo acampada", "acampada"),
    ("Activa el modo perro", "perro"),
    ("PREX, pon modo camping", "acampada"),
    ("Apaga el modo acampada", "apagado"),
    ("Activa mantener clima", "mantener"),
])
def test_direct_call(monkeypatch, text, mode):
    monkeypatch.delenv("CONTROL_ENABLED", raising=False)
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "clima")
    assert physical_action_requested("set_climate_mode", text)
    call = rt._direct_tool_call(text, rt._chat_tools(rt._tools_for_turn(text)))
    assert call["function"]["name"] == "set_climate_mode"
    assert json.loads(call["function"]["arguments"]) == {"modo": mode}


@pytest.mark.parametrize("text", ["¿Qué es el modo acampada?", "Luego pon el modo perro", "No pongas el modo perro",
                                  "Pon el clima"])
def test_not_an_order(text):
    assert not physical_action_requested("set_climate_mode", text)


def test_tessie_call(monkeypatch):
    calls = []
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "clima")
    monkeypatch.setattr(pc, "_request", lambda method, path, params=None, command=False: calls.append((path, params)) or {"result": True})
    pc.set_climate_keeper("acampada"); pc.set_climate_keeper("apagado")
    assert [c[0] for c in calls] == ["/command/set_climate_keeper_mode"] * 2
    assert calls[0][1]["mode"] == 3 and calls[1][1]["mode"] == 0
    with pytest.raises(ValueError):
        pc.set_climate_keeper("sauna")


def test_refused_without_clima(monkeypatch):
    monkeypatch.delenv("CONTROL_ENABLED", raising=False)
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "luces")
    with pytest.raises(pc.TessieError):
        pc.set_climate_keeper("perro")
    assert "set_climate_mode" not in {t["name"] for t in rt._tools_for_turn("Pon el modo perro")}


@pytest.mark.parametrize("name,text", [
    ("start_defrost", "Descongela el coche"),
    ("start_defrost", "Descongela el parabrisas"),
    ("start_defrost", "Quítame el hielo"),
    ("stop_defrost", "Apaga el descongelado"),
])
def test_descongelar(monkeypatch, name, text):
    """«descongelar» es el «Descongelar coche» de la app de Tesla = Tessie start_max_defrost."""
    monkeypatch.delenv("CONTROL_ENABLED", raising=False)
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "desempanar")
    assert physical_action_requested(name, text)
    assert rt._direct_tool_call(text, rt._chat_tools(rt._tools_for_turn(text)))["function"]["name"] == name
    assert not physical_action_requested("start_defrost", "¿Cuánto tarda en descongelar?")
