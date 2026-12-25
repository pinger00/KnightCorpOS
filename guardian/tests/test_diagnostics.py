from tessie_mcp.diagnostics import diagnose, safe_to_drive

def test_temperature_red_and_unavailable_12v():
    report=diagnose({"state":"online","charge_state":{"battery_level":70},"vehicle_state":{}},{"module_temp_min":15,"module_temp_max":27},{"results":[]},[])
    assert report["nivel_global"] == "rojo"
    assert any("12 V" in x for x in report["datos_no_disponibles"])

def test_safe_to_drive_never_certifies():
    report={"nivel_global":"verde"}
    result=safe_to_drive(report,{"vehicle_state":{},"in_service":False})
    assert result["recomendación"] == "SIN BLOQUEOS OBSERVADOS"
    assert "no certifica" in result["alcance"]

def test_range_trend_is_explainable():
    hist=[]
    for i,r in enumerate([250,248,247,215,214,212]): hist.append({"source":"battery","payload":{"battery_level":95,"battery_range":r}})
    report=diagnose({"charge_state":{}},{},{"results":[]},hist)
    finding=next(x for x in report["hallazgos"] if x["regla"]=="range_trend")
    assert finding["evidencia"]["samples"] == 6
    assert finding["clave_de_mensaje"] == "range_trend"

def test_recurrent_recent_alert_changes_global_level_without_claiming_active_failure():
    analysis = {
        "records": 3, "unique_codes": 1, "last_24_hours": 0, "last_30_days": 3,
        "last_90_days": 3, "recent_with_impact": 0, "historical_codes": 0,
        "historical_records": 0, "recent_unique_codes": 1,
        "groups": [{"status": "recent_recurrent", "impact": "", "resolution": {"confirmed": False}}],
    }
    report = diagnose({"charge_state": {}}, {}, {"results": []}, [], analysis)
    finding = next(item for item in report["hallazgos"] if item["regla"] == "firmware_alerts")
    assert report["nivel_global"] == "ámbar"
    assert finding["evidencia"]["watch_groups"] == 1
    assert "no representa averías activas" in finding["inferencia"]


def test_standby_outlier_is_explainable_but_does_not_limit_driving_by_itself():
    standby = {
        "available": True,
        "sessions": 6,
        "comparable_sessions": 6,
        "median_comparable_drop_per_day": 3.0,
        "outlier_threshold_percent_per_day": 5.0,
        "anomalies": [{"started_at": 1_700_000_000, "drop_percent_per_day": 12.0}, {"started_at": 1_700_200_000, "drop_percent_per_day": 11.0}],
    }
    # One bad night, or old ones, are noted but do not warn (this rule was on 60 of 77 days).
    old = diagnose({"charge_state": {}, "vehicle_state": {}}, {}, {"results": []}, [], standby_analysis=standby, now=1_703_000_000)
    assert old["nivel_global"] == "verde" and not any(i["regla"] == "standby_outlier" for i in old["hallazgos"])
    report = diagnose({"charge_state": {}, "vehicle_state": {}}, {}, {"results": []}, [], standby_analysis=standby, now=1_700_300_000)
    finding = next(item for item in report["hallazgos"] if item["regla"] == "standby_outlier")
    assert report["nivel_global"] == "ámbar"
    assert finding["relevancia_conducción"] == "no_directa"
    assert finding["evidencia"]["sesiones_atípicas"] == 2
    assert safe_to_drive(report, {"vehicle_state": {}})["recomendación"] == "SIN BLOQUEOS OBSERVADOS"


def test_charge_transfer_outlier_does_not_claim_vehicle_failure():
    charging = {
        "available": True,
        "sessions": 5,
        "comparable_sessions": 5,
        "median_transfer_efficiency_percent": 93.0,
        "outlier_thresholds_percent": {"other": 91.0},
        "anomalies": [],
        "series": [{"comparable": True, "started_at": 1_700_000_000 + i, "outlier": i in (2, 3, 4)} for i in range(5)],
    }
    once = {**charging, "series": [{**s, "outlier": i == 4} for i, s in enumerate(charging["series"])]}
    quiet = diagnose({"charge_state": {}, "vehicle_state": {}}, {}, {"results": []}, [], charging_analysis=once)
    assert quiet["nivel_global"] == "verde"
    assert next(c for c in quiet["comprobaciones"] if c["id"] == "charging")["estado"] == "anotado"
    report = diagnose({"charge_state": {}, "vehicle_state": {}}, {}, {"results": []}, [], charging_analysis=charging)
    finding = next(item for item in report["hallazgos"] if item["regla"] == "charge_transfer_outlier")
    assert finding["relevancia_conducción"] == "no_directa"
    assert finding["evidencia"]["sesiones_atípicas"] == 3
    assert "no demuestra" in finding["inferencia"].lower()


def test_driving_relevant_finding_is_ordered_before_context_only_anomaly():
    standby = {
        "available": True, "sessions": 5, "comparable_sessions": 5,
        "median_comparable_drop_per_day": 2.0,
        "outlier_threshold_percent_per_day": 5.0,
        "anomalies": [{"started_at": 1_700_000_000, "drop_percent_per_day": 8.0}],
    }
    analysis = {
        "records": 1, "unique_codes": 1, "last_24_hours": 1, "last_30_days": 1,
        "last_90_days": 1, "recent_with_impact": 1, "historical_codes": 0,
        "historical_records": 0, "recent_unique_codes": 1,
        "groups": [{"status": "recent", "impact": "Limitación", "resolution": {"confirmed": False}}],
    }
    report = diagnose({"charge_state": {}}, {}, {"results": []}, [], analysis, standby)
    assert report["hallazgos"][0]["regla"] == "firmware_alerts"
    drive = safe_to_drive(report, {"vehicle_state": {}})
    assert drive["recomendación"] == "PRECAUCIÓN"
    assert drive["motivos"] == [report["hallazgos"][0]["motivo_conducción"]]
    assert "1 código técnico en 30 días" in drive["motivos"][0]


def test_tire_findings_low_wheel_flags_and_recent_alert():
    from tessie_mcp.diagnostics import tire_findings
    vs = {"tpms_pressure_fl": 3.05, "tpms_pressure_fr": 3.02, "tpms_pressure_rl": 2.97, "tpms_pressure_rr": 2.80,
          "tpms_rcp_front_value": 3.1, "tpms_rcp_rear_value": 3.1}
    alerts = {"results": [{"name": "MCU_w010_TPMS_globalSoftWarn", "timestamp": 1000.0},
                          {"name": "MCU_w012_TPMS_systemFault", "timestamp": 1000.0}]}
    out = tire_findings({"vehicle_state": vs}, alerts, now=1000.0 + 7200)
    rules = [(f["nivel"], f["regla"]) for f in out]
    assert ("ámbar", "tire_pressure") in rules and ("ámbar", "tire_alert_recent") in rules
    assert "trasera derecha" in out[0]["hecho_observado"] and "2,8 bar" in out[0]["hecho_observado"]
    hard = tire_findings({"vehicle_state": {**vs, "tpms_hard_warning_fl": True}}, {}, now=0)
    assert hard[0]["nivel"] == "rojo" and "delantera izquierda" in hard[0]["hecho_observado"]
    ok = tire_findings({"vehicle_state": {**vs, "tpms_pressure_rr": 3.05}}, {"results": []}, now=0)
    assert ok == []


def test_tire_finding_says_when_an_old_reading_was_taken():
    """TPMS only reports while driving: a parked car's pressure is the last known one, not today's."""
    from tessie_mcp.diagnostics import tire_findings
    vs = {"tpms_pressure_fl": 3.1, "tpms_pressure_fr": 3.1, "tpms_pressure_rl": 3.1, "tpms_pressure_rr": 2.7,
          "tpms_rcp_front_value": 3.1, "tpms_rcp_rear_value": 3.1}
    vs.update({f"tpms_last_seen_pressure_time_{w}": 1000.0 for w in ("fl", "fr", "rl", "rr")})
    fresh, = tire_findings({"vehicle_state": vs}, {}, now=1000.0 + 600)
    assert "última lectura" not in fresh["hecho_observado"] and fresh["evidencia"]["lectura_hace_h"] == 0.2
    old, = tire_findings({"vehicle_state": vs}, {}, now=1000.0 + 3 * 86400)
    assert "última lectura (hace 3 días)" in old["hecho_observado"]


def test_owner_cold_pressure_overrides_the_car_placard(monkeypatch):
    """The car's placard says 3.1 bar, the driver inflates to 2.9 cold and the warning never went away."""
    from tessie_mcp.diagnostics import tire_findings
    vs = {"tpms_pressure_fl": 2.875, "tpms_pressure_fr": 2.85, "tpms_pressure_rl": 2.825, "tpms_pressure_rr": 2.925,
          "tpms_rcp_front_value": 3.1, "tpms_rcp_rear_value": 3.1}
    monkeypatch.delenv("GUARDIAN_TIRE_RCP_BAR", raising=False)
    assert any(f["regla"] == "tire_pressure" for f in tire_findings({"vehicle_state": vs}, {}, now=1000.0))
    monkeypatch.setenv("GUARDIAN_TIRE_RCP_BAR", "2,9")
    assert not tire_findings({"vehicle_state": vs}, {}, now=1000.0)
    low = {**vs, "tpms_pressure_rl": 2.6}                       # a real deficit is still reported, against 2.9
    out = tire_findings({"vehicle_state": low}, {}, now=1000.0)
    assert out and out[0]["evidencia"]["recomendada_bar"] == 2.9 and "la recomendada es 2,9" in out[0]["hecho_observado"]
    monkeypatch.setenv("GUARDIAN_TIRE_RCP_BAR", "basura")        # invalid: back to the car's value
    assert any(f["regla"] == "tire_pressure" for f in tire_findings({"vehicle_state": vs}, {}, now=1000.0))


T0 = 1_800_000_000


def _temp(at, lo, hi, charging):
    return [{"source": "state", "captured_at": at, "payload": {"charge_state": {"charging_state": "Charging" if charging else "Disconnected"}}},
            {"source": "battery", "captured_at": at, "payload": {"module_temp_min": lo, "module_temp_max": hi}}]


def _spread(history, charging, lo=29, hi=34.5):
    state = {"charge_state": {"charging_state": "Charging" if charging else "Disconnected"}}
    report = diagnose(state, {"module_temp_min": lo, "module_temp_max": hi}, {"results": []}, history, now=T0)
    level = next((f["nivel"] for f in report["hallazgos"] if f["regla"] == "hv_temperature_spread"), None)
    return level, next(c for c in report["comprobaciones"] if c["id"] == "temperature")["estado"]


def test_temperature_spread_is_judged_by_what_the_car_was_doing():
    assert _spread([], True) == (None, "anotado")                                            # end of a fast charge
    assert _spread(_temp(T0 - 1200, 30, 33, True), False) == (None, "anotado")               # just unplugged
    assert _spread([], False) == (None, "anotado")                                           # once: not yet
    assert _spread(_temp(T0 - 3 * 86400, 20, 25.5, False), False) == ("ámbar", "vigilar")    # twice without charging
    assert _spread(_temp(T0 - 3 * 86400, 20, 25.5, True), False) == (None, "anotado")        # the earlier one was a charge
    assert _spread([], False, 15, 27)[0] == "rojo"
    assert _spread([], True, 15, 27)[0] == "ámbar" and _spread(_temp(T0 - 86400, 15, 26, True), True, 15, 27)[0] == "rojo"
    assert _spread([], False, 20, 21) == (None, "correcto")


def test_missing_data_is_never_reported_as_fine():
    report = diagnose({"charge_state": {}, "vehicle_state": {}}, {}, {"results": []}, [], now=T0)
    assert {c["estado"] for c in report["comprobaciones"]} == {"sin datos"}


def test_several_faults_of_one_system_in_a_week_are_red():
    group = lambda code, days, done=False: {"code": code, "status": "recent", "days_since_last": days, "impact": "", "driver_notice": False,
                                            "resolution": {"confirmed": done}, "subsystem": {"id": "hv_battery", "label": "Batería de alta tensión"}}
    analysis = lambda gs: {"records": 9, "unique_codes": 3, "last_24_hours": 0, "last_30_days": 3, "last_90_days": 3, "recent_with_impact": 0,
                           "historical_codes": 0, "historical_records": 0, "recent_unique_codes": 3, "groups": gs}
    level = lambda gs: diagnose({"charge_state": {}}, {}, {"results": []}, [], analysis(gs), now=T0)["nivel_global"]
    assert level([group("BMS_f017", 1), group("BMS_w107", 2), group("BMS_f097", 3)]) == "rojo"
    assert level([group("BMS_f017", 1), group("BMS_w107", 2), group("BMS_f097", 3, True)]) == "verde"
    assert level([group("BMS_f017", 1), group("BMS_w107", 2), group("BMS_f097", 20)]) == "verde"


def test_an_open_door_only_blocks_on_the_move():
    base = {"nivel_global": "verde", "hallazgos": []}
    assert safe_to_drive(base, {"vehicle_state": {"df": 1}, "drive_state": {"shift_state": "P"}})["recomendación"] == "PRECAUCIÓN"
    assert safe_to_drive(base, {"vehicle_state": {"df": 1}, "drive_state": {"shift_state": "D"}})["recomendación"] == "NO CONDUCIR"
