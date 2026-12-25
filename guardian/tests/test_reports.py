import io

import pytest

from tessie_mcp.reports import _daily, _episodes, build_vehicle_report

pypdf = pytest.importorskip("pypdf")


def text(overview, trends=None):
    return " ".join(" ".join(p.extract_text() for p in pypdf.PdfReader(io.BytesIO(build_vehicle_report(overview, trends or {}))).pages).split())


def test_without_data_it_does_not_say_all_is_well():
    body = text({"state": {}, "diagnostic": {"nivel_global": "verde", "hallazgos": [], "comprobaciones": [{"nombre": "Celdas", "estado": "sin datos", "resultado": "x"}]}})
    assert "No hay datos para dar un diagnóstico" in body and "nada que vigilar" not in body


def test_every_warning_is_printed_and_the_vin_is_cut():
    f = lambda n: {"nivel": "ámbar", "regla": f"r{n}", "hecho_observado": f"hallazgo <{n}> & más", "inferencia": "i", "acción_recomendada": "a", "confianza": "baja"}
    body = text({"state": {"vin": "5YJTESTTESTTEST99", "display_name": "A & B"}, "diagnostic": {"nivel_global": "ámbar", "hallazgos": [f(1), f(2), f(3)], "comprobaciones": []}})
    assert all(f"Hallazgo <{n}> & más" in body for n in (1, 2, 3)) and "TEST99" in body and "5YJTEST" not in body


def test_short_stops_and_driver_notices_do_not_fill_the_report():
    night = {"started_at": 1_800_000_000, "duration_hours": 0.1, "battery_drop_percent": 1, "drop_percent_per_day": 457.14, "comparable": False}
    door = {"code": "MCU_u007_DoorOpen", "driver_notice": True, "last_30_days": 25, "days_since_last": 1, "occurrences": 257, "messages": ["Door open"]}
    body = text({"state": {}, "diagnostic": {}, "alert_analysis": {"records": 1, "groups": [door]}}, {"standby": {"series": [night]}})
    assert "457" not in body and "DoorOpen" not in body and "25 avisos normales" in body


def test_daily_median_and_past_episodes():
    rows = [{"timestamp": 1_800_000_000 + i, "v": v} for i, v in enumerate((400, 420, 500))]
    assert [r["v"] for r in _daily(rows, "v")] == [420]
    g = lambda code: {"serious": True, "last_seen": 1_755_500_000, "days_since_last": 480, "code": code, "subsystem": {"label": "Batería"}}
    assert _episodes([g("a"), g("b"), {**g("c"), "days_since_last": 3}]) == [("Agosto de 2025", "Batería", 2)]
