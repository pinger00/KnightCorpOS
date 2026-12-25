import time

from tessie_mcp.alerts import analyze_alerts, is_driver_notice
from tessie_mcp.cells import analyze_cells, capacity_finding, cell_findings
from tessie_mcp.diagnostics import diagnose, finding, standby_trend

DAY = 86400


def sample(day, spread_mv=8, worst=42, soc=60, n=96, base=3.8):
    v = [base + (i % 3) * 0.001 for i in range(n)]
    v[worst] = base + 0.002 - spread_mv / 1000
    return {"source": "cells", "captured_at": 1_800_000_000 + int(day * DAY), "payload": {"v": v, "soc": soc}}


def rules(h):
    return {f["regla"]: f["nivel"] for f in cell_findings(analyze_cells(h), finding)}


def test_healthy_pack_says_nothing():
    a = analyze_cells([sample(d, 8, worst=d % 7) for d in range(12)])
    assert a["available"] and a["level"] == "verde" and rules([sample(d, 8, worst=d % 7) for d in range(12)]) == {}
    assert analyze_cells([]) == {"available": False, "samples": 0, "excluded": 0}


def test_spread_needs_two_readings_to_be_red_and_doubles_when_low():
    assert rules([sample(0, 70)]) == {"hv_cell_spread": "ámbar"}
    assert rules([sample(0, 70), sample(1, 72)])["hv_cell_spread"] == "rojo"
    assert rules([sample(0, 45, soc=12)]) == {} and rules([sample(0, 65, soc=12)]) == {"hv_cell_spread": "ámbar"}


def test_same_cell_always_lowest_is_named():
    h = [sample(d, 24, worst=42) for d in range(6)]
    f = [x for x in cell_findings(analyze_cells(h), finding) if x["regla"] == "hv_cell_weak"][0]
    assert "celda 43 (módulo 8)" in f["hecho_observado"]
    assert "hv_cell_weak" not in rules([sample(d, 24, worst=d * 9) for d in range(6)])


def test_growing_spread_and_other_pack_sizes():
    h = [sample(d, 8, worst=d % 5) for d in range(0, 12, 2)] + [sample(50 + d, 22, worst=d % 5) for d in range(4)]
    assert rules(h) == {"hv_cell_trend": "ámbar"}
    assert analyze_cells([sample(0, 8, n=84)])["last"]["cells"] == 84
    broken = sample(0); broken["payload"]["v"][3] = None
    assert not analyze_cells([broken])["available"]


def test_capacity_drop_only_with_warm_pack_and_enough_readings():
    b = lambda d, c, t=22: {"source": "battery", "captured_at": 1_800_000_000 + int(d * DAY), "payload": {"nominal_full_pack_energy": c, "module_temp_max": t}}
    old = [b(d, 68) for d in range(0, 20, 2)]
    assert capacity_finding(old + [b(60 + d, 67) for d in range(10)], finding) == []
    assert capacity_finding(old + [b(60 + d, 64) for d in range(10)], finding)[0]["nivel"] == "ámbar"
    assert capacity_finding(old + [b(60 + d, 60) for d in range(10)], finding)[0]["nivel"] == "rojo"
    assert capacity_finding(old + [b(60 + d, 60, t=5) for d in range(10)], finding) == []


def alert(code, days, message):
    return {"name": code, "timestamp": int(time.time() - days * DAY), "customer_facing_messages": [message]}


def level(rows, **kw):
    a = analyze_alerts({"results": rows}, **kw)
    return {f["evidencia"]["código"]: f["nivel"] for f in diagnose({}, {}, {"results": rows}, [], a)["hallazgos"] if f["regla"] == "serious_alert"}


def test_cell_imbalance_alert_is_not_a_driver_notice():
    u18 = "BMS_u018_SOC_Imbalance_Limiting"
    assert not is_driver_notice(u18) and is_driver_notice("MCU_u007_DoorOpen", ["Door open"])
    assert level([alert(u18, 1, "Maximum battery charge level reduced")]) == {u18: "rojo"}
    assert level([alert(u18, 40, "Maximum battery charge level reduced")]) == {u18: "ámbar"}
    assert level([alert(u18, 120, "x")]) == {}
    assert level([alert(u18, 1, "x")], resolutions={u18: {"resolved_at": int(time.time())}}) == {}


def test_any_alert_asking_for_a_workshop_counts():
    assert level([alert("ZZZ_u900_new", 2, "OK to drive - Schedule service")]) == {"ZZZ_u900_new": "rojo"}
    assert level([alert("PLCRLY_a132_contractAuthTimeout", 2, "Charging station authentication required"), alert("DI_w124_cruiseFault", 2, "Cruise control disabled")]) == {}


def test_parked_consumption_trend():
    s = lambda d, pct: {"comparable": True, "started_at": 1_800_000_000 + d * DAY, "duration_hours": 24.0, "battery_drop_percent": pct}
    assert standby_trend({"series": [s(d, 2) for d in range(20)] + [s(60 + d, 5) for d in range(8)]})[0]["regla"] == "standby_trend"
    assert standby_trend({"series": [s(d, 2) for d in range(20)] + [s(60 + d, 2.5) for d in range(8)]}) == [] and standby_trend(None) == []


def charge(day, soc=95, fast=False):
    return {"source": "state", "captured_at": 1_800_000_000 + int(day * DAY), "payload": {"charge_state": {"charging_state": "Charging", "fast_charger_present": fast, "battery_level": soc}}}


def test_no_alarm_before_balancing_but_yes_if_it_stays():
    spread = [sample(40 + d, 60) for d in range(6)]
    assert rules([charge(0), charge(39, fast=True)] + spread) == {}                  # only Superchargers lately: balance first
    assert analyze_cells([charge(0)] + spread)["balance_pending"]
    assert rules([charge(39)] + spread)["hv_cell_spread"] == "rojo"                  # balanced and still there
    assert rules([charge(0)] + [sample(40 + d, 130) for d in range(2)])["hv_cell_spread"] == "rojo"   # too large to wait
    assert rules(spread)["hv_cell_spread"] == "rojo"                                 # OBD only: charges unknown


def test_readings_taken_while_charging_are_left_out():
    """Five «resting» readings came from a Supercharger the OBD could not see."""
    state = {"source": "state", "captured_at": 1_800_000_000 + 600, "payload": {"charge_state": {"charging_state": "Charging", "battery_level": 60, "fast_charger_present": True}}}
    a = analyze_cells([sample(0, 55), state])
    assert not a["available"] and a["excluded"] == 1
    assert analyze_cells([sample(0, 8), sample(1, 9), state])["samples"] == 1


def test_one_afternoon_does_not_name_a_weak_cell():
    assert "hv_cell_weak" not in rules([sample(i / 24, 28) for i in range(8)])
