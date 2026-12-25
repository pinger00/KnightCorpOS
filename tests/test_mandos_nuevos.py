"""Maletero, frunk, desempañar y asientos calefactados (grupos maletero, desempanar, asientos)."""
import json

import pytest

from app import prex_commands as pc
from app import prex_realtime as rt
from app.prex_tessie_tools import physical_action_requested


@pytest.mark.parametrize("name,text", [
    ("open_front_trunk", "Abre el frunk"),
    ("open_front_trunk", "Abre el maletero delantero, por favor"),
    ("activate_rear_trunk", "Abre el maletero"),
    ("start_defrost", "Desempaña el parabrisas"),
    ("start_defrost", "Pon el antivaho"),
    ("start_defrost", "Quítame el vaho"),
    ("stop_defrost", "Apaga el desempañado"),
    ("set_seat_heat", "Pon el asiento del conductor al 2"),
    ("set_seat_heat", "Calienta el asiento del copiloto"),
    ("set_seat_heat", "Apaga el asiento"),
])
def test_clear_orders_are_accepted(name, text):
    assert physical_action_requested(name, text)


@pytest.mark.parametrize("name,text", [
    ("open_front_trunk", "¿Qué llevo en el frunk?"),
    ("start_defrost", "No desempañes todavía"),
    ("set_seat_heat", "El asiento está muy duro"),
    ("set_seat_heat", "Luego pon el asiento al 2"),
])
def test_other_sentences_are_not_orders(name, text):
    assert not physical_action_requested(name, text)


@pytest.mark.parametrize("text,args", [
    ("Pon el asiento del conductor al 2", {"asiento": "conductor", "nivel": 2}),
    ("Calienta el asiento del copiloto", {"asiento": "copiloto", "nivel": 3}),
    ("Apaga el asiento", {"asiento": "conductor", "nivel": 0}),
    ("Pon el asiento a tres", {"asiento": "conductor", "nivel": 3}),
])
def test_seat_arguments(text, args):
    assert rt._seat_heat_args(text) == args


def test_tessie_calls(monkeypatch):
    calls = []
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "maletero,desempanar,asientos")
    monkeypatch.setattr(pc, "_request", lambda method, path, params=None, command=False: calls.append((path, params)) or {"result": True})
    pc.open_front_trunk(); pc.start_max_defrost(); pc.stop_max_defrost(); pc.set_seat_heat("copiloto", 2)
    assert [c[0] for c in calls] == ["/command/open_front_trunk", "/command/start_max_defrost",
                                     "/command/stop_max_defrost", "/command/set_seat_heat"]
    assert calls[-1][1]["seat"] == "front_right" and calls[-1][1]["level"] == 2
    with pytest.raises(ValueError):
        pc.set_seat_heat("conductor", 5)


def test_disabled_group_refuses(monkeypatch):
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "clima")
    monkeypatch.delenv("CONTROL_ENABLED", raising=False)
    with pytest.raises(pc.TessieError):
        pc.start_max_defrost()


def test_tools_offered_only_when_group_enabled(monkeypatch):
    monkeypatch.delenv("CONTROL_ENABLED", raising=False)
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "clima")
    names = {t["name"] for t in rt._tools_for_turn("Desempaña el parabrisas")}
    assert "start_defrost" not in names and "open_front_trunk" not in names
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "clima,maletero,desempanar,asientos")
    names = {t["name"] for t in rt._tools_for_turn("Desempaña el parabrisas")}
    assert {"start_defrost", "stop_defrost", "open_front_trunk", "activate_rear_trunk", "set_seat_heat"} <= names
    assert "unlock_car" not in names


def test_direct_call_for_a_seat_order(monkeypatch):
    monkeypatch.setenv("PREX_CONTROLES_PERMITIDOS", "asientos")
    tools = rt._chat_tools(rt._tools_for_turn("Pon el asiento del copiloto al 1"))
    call = rt._direct_tool_call("Pon el asiento del copiloto al 1", tools)
    assert call["function"]["name"] == "set_seat_heat"
    assert json.loads(call["function"]["arguments"]) == {"asiento": "copiloto", "nivel": 1}
