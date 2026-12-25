"""Guardian's night review: what it judges, once, and what the morning says."""
from app import prex_guardian_noche as g

DAY = 86_400
NOW = 1_800_000_000


def _fetch(now):
    alerts = {"results": [
        {"name": "BMS_w010_SW_Neg_Contactor_Drive", "timestamp": NOW - 40 * DAY},
        {"name": "THC_w0105_coolantBottleLowLevel", "timestamp": NOW - 10 * DAY},
        {"name": "THC_w0105_coolantBottleLowLevel", "timestamp": NOW - 9 * DAY},
        {"name": "DI_u001_brakeShiftReq", "timestamp": NOW - 5 * DAY},              # notice: never judged
        {"name": "CHG_f035_pilotRationality", "timestamp": NOW - 3600},             # too recent: tomorrow
        {"name": "MCU_w004_TouchScreenError", "timestamp": NOW - 200 * DAY}]}       # too old
    return alerts, {"results": [{"started_at": NOW - 40 * DAY + 3600, "odometer_distance": 30}]}, {"results": []}


def test_judges_each_event_once_and_the_morning_says_taller_first(tmp_path, monkeypatch):
    monkeypatch.setenv("PREX_GUARDIAN_NIGHT_FILE", str(tmp_path / "noche.json"))
    seen = []

    def complete(messages):
        seen.append(messages[1]["content"])
        if "coolant" in messages[1]["content"]:
            return {"content": "razono...\nEXPLICACION: Falta refrigerante varias veces.\nVEREDICTO: TALLER"}, "m"
        return {"content": "EXPLICACION: Una vez y sin efecto.\nVEREDICTO: AISLADA"}, "m"

    new = g.review(complete, now=NOW, fetch=_fetch)
    assert sorted(n["veredicto"] for n in new) == ["AISLADA", "TALLER", "TALLER"]
    assert sorted(n["codigos"][0] for n in new) == ["BMS_w010_SW_Neg_Contactor_Drive",
                                                    "THC_w0105_coolantBottleLowLevel",
                                                    "THC_w0105_coolantBottleLowLevel"]
    assert not any("brakeShift" in s or "TouchScreen" in s or "pilotRationality" in s for s in seen)
    assert g.review(complete, now=NOW, fetch=_fetch) == []                      # nothing twice
    notes = g.morning_notes()
    assert len(notes) == 1 and notes[0].startswith("Para el taller") and "refrigerante" in notes[0]   # AISLADA is not said
    assert g.morning_notes() == []                                              # said once


def test_an_answer_without_verdict_is_not_stored(tmp_path, monkeypatch):
    monkeypatch.setenv("PREX_GUARDIAN_NIGHT_FILE", str(tmp_path / "noche.json"))
    assert g.review(lambda m: ({"content": "no sé"}, "m"), now=NOW, fetch=_fetch) == []
    assert g.load() == {}


def test_opening_the_voicebox_wakes_prex_only_while_asleep(monkeypatch):
    """At 3 h the night review held the GPU and the app never started; the status check wakes it."""
    from app import prex_memory as m
    woke = []
    monkeypatch.setattr(m, "touch", lambda profile="prex": woke.append(profile))
    monkeypatch.setitem(m._sleep_model, "id", None)
    monkeypatch.setitem(m._sleep_model, "restore", None)
    m._sleeping.clear()
    assert m.wake_if_sleeping() is False and woke == []          # awake: not counted as activity
    monkeypatch.setitem(m._sleep_model, "id", m.SLEEP_MODEL_ID)
    assert m.wake_if_sleeping() is True and woke == ["prex"]      # night model loaded: wake up
