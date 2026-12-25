"""What PREX reads about the car: live dashboard, nights from Tessie idles, Guardian alerts. Read only."""
import datetime
import json
import sqlite3

from app import prex_diagnostico as d

T = lambda *a: datetime.datetime(2026, 11, *a).timestamp()


def _idle(a, b, s, e, kwh=0.5, clima=0.0, sentry=0.0):
    return {"started_at": a, "ended_at": b, "starting_battery": s, "ending_battery": e, "energy_used": kwh,
            "climate_fraction": clima, "sentry_fraction": sentry}


def _db(tmp_path, snaps=(), alerts=()):
    p = tmp_path / "g.sqlite3"
    con = sqlite3.connect(p)
    con.execute("CREATE TABLE snapshots (vin, captured_at, source, payload)")
    con.execute("CREATE TABLE alert_events (vin, occurred_at, code, payload, first_captured_at, last_captured_at)")
    for t, e, used, temp in snaps:
        con.execute("INSERT INTO snapshots VALUES ('v', ?, 'battery', ?)",
                    (t, json.dumps({"energy_remaining": e, "lifetime_energy_used": used, "module_temp_max": temp})))
    for t, code in alerts:
        con.execute("INSERT INTO alert_events VALUES ('v', ?, ?, '{}', ?, ?)", (t, code, t, t))
    con.commit(); con.close()
    return p


def test_live_says_only_fresh_figures_and_marks_old_ones():
    c = {"motorTemp": {"v": 41, "age": 3}, "invTemp": {"v": 35, "age": 3}, "cellVMin": {"v": 3.95, "age": 2},
         "cellVMax": {"v": 3.97, "age": 2}, "batt": {"v": 64, "age": 900}}
    s = d.live(c)
    assert "motor 41 °C" in s and "inversor 35 °C" in s and "diferencia 20 mV" in s and "64" not in s
    old = d.live({"motorTemp": {"v": 41, "age": 3600}})
    assert old.startswith("No llegan datos en directo") and "hace 60 min" in old
    assert "no está conectado" in d.live({})


def test_worst_night_by_rate_with_guardian_explanation(tmp_path):
    idles = [_idle(T(10, 22), T(13, 7), 83, 77, 2.8),            # a whole weekend: 6 % but slow
             _idle(T(16, 21), T(17, 8), 70, 69, 0.4),
             _idle(T(17, 19), T(18, 8, 30), 21, 16, 3.1),          # last night: 5 % in 13 h
             _idle(T(13, 20), T(14, 9), 69, 68, 0.6, clima=0.45)]
    db = _db(tmp_path, snaps=[(T(17, 19, 30), 19.8, 73563.1, 29), (T(18, 8), 16.4, 73568.6, 16.5)])
    s = d.nights_sentence(idles, now=T(18, 20), db=db)
    assert "la peor fue la del martes 17: un 5 %" in s
    assert "5,5 kWh gastados aparcado" in s and "puede que se despertara a refrigerarla" in s
    assert "viernes 13 el clima o el ventilador estuvo encendido unas 6 horas" in s


def test_a_drop_without_energy_is_a_recalibration(tmp_path):
    idles = [_idle(T(14, 21), T(15, 8), 80, 79), _idle(T(15, 21), T(16, 8), 75, 74), _idle(T(16, 21), T(17, 8), 70, 69),
             _idle(T(17, 21), T(18, 8), 60, 54, 0.3)]
    db = _db(tmp_path, snaps=[(T(17, 21, 30), 20.0, 1000.0, 20), (T(18, 7), 17.0, 1000.2, 18)])
    assert "reajuste del porcentaje" in d.nights_sentence(idles, now=T(18, 20), db=db)


def test_alerts_counted_by_code(tmp_path):
    db = _db(tmp_path, alerts=[(T(17, 10), "BMS_x"), (T(17, 11), "BMS_x"), (T(1, 1), "OLD")])
    s = d.alerts_sentence(now=T(18, 12), db=db)
    assert "BMS_x (2 veces)" in s and "OLD" not in s


def test_live_cinturones():
    from app.prex_diagnostico import live
    s = live({"beltDriver": {"v": True, "age": 1}, "beltPassenger": {"v": False, "age": 1}})
    assert "conductor abrochado" in s and "copiloto sin cinturón puesto" in s
    assert "cinturones" not in live({"beltDriver": {"v": True, "age": 9999}, "speedShown": {"v": 50, "age": 1}})
