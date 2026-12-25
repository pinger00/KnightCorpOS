from tessie_mcp.alerts import analyze_alerts
from tessie_mcp.subsystems import build_subsystems, classify_alert


def test_alert_classification_is_explainable_and_conservative():
    assert classify_alert("BMS_u018")["id"] == "hv_battery"
    assert classify_alert("MCU_w012", "TPMS system fault")["id"] == "tires"
    assert classify_alert("UNKNOWN_1")["id"] == "other"
    assert classify_alert("UNKNOWN_1")["confidence"] == "no_disponible"


def test_subsystems_keep_missing_low_voltage_visible():
    alerts = analyze_alerts({"results": []}, now=2_000_000_000)
    report = build_subsystems(
        {
            "state": "online",
            "charge_state": {"battery_level": 70, "charging_state": "Disconnected"},
            "drive_state": {"shift_state": "P"},
            "vehicle_state": {"locked": True},
        },
        {},
        alerts,
        [],
    )
    systems = {item["id"]: item for item in report["systems"]}
    assert systems["low_voltage"]["level"] == "neutral"
    assert systems["low_voltage"]["health_signal_available"] is False
    assert "12 V" in systems["low_voltage"]["missing"][0]
    assert systems["hv_battery"]["level"] == "verde"
    assert "certifica" in systems["hv_battery"]["explanation"]


def test_recent_bms_alert_is_not_called_an_active_failure():
    now = 2_000_000_000
    analysis = analyze_alerts({"results": [
        {"timestamp": now - 100, "name": "BMS_test", "impact": "Charge limited"},
    ]}, now=now)
    report = build_subsystems({}, {}, analysis, [])
    battery = next(item for item in report["systems"] if item["id"] == "hv_battery")
    assert battery["level"] == "ámbar"
    assert battery["alerts"]["recent_codes"] == 1
    assert "alerta" in battery["explanation"].lower()


def test_hv_subsystem_exposes_tessie_health_as_sourced_evidence():
    report = build_subsystems(
        {"charge_state": {"battery_level": 70}},
        {},
        analyze_alerts({"results": []}, now=2_000_000_000),
        [],
        {"latest": {"health_percent": 81.8, "capacity": 69.5}},
    )
    battery = next(item for item in report["systems"] if item["id"] == "hv_battery")
    facts = {item["label"]: item for item in battery["evidence"]}
    assert facts["Salud calculada por Tessie"]["value"] == "81.8 %"
    assert facts["Capacidad estimada BMS"]["source"] == "Tessie battery_health"


def test_alert_context_requires_a_nearby_local_capture():
    now = 2_000_000_000
    payload = {"results": [{"timestamp": now - 60, "name": "CHG_test"}]}
    history = [{
        "captured_at": now,
        "source": "state",
        "payload": {
            "state": "online",
            "charge_state": {"battery_level": 42, "charging_state": "Charging"},
            "climate_state": {"outside_temp": 31},
            "drive_state": {"shift_state": "P"},
        },
    }]
    group = analyze_alerts(payload, now=now, context_samples=history)["groups"][0]
    assert group["context"]["values"]["soc"] == 42
    assert group["context"]["values"]["outside_temp_c"] == 31
    assert "no prueba" in group["context"]["caveat"]

    old_history = [{**history[0], "captured_at": now - 13 * 3600}]
    assert analyze_alerts(payload, now=now, context_samples=old_history)["groups"][0]["context"] is None


def test_every_finding_reaches_its_own_system():
    """A low tyre or a weak cell left its system in green, because the rule had no system assigned."""
    from tessie_mcp.alerts import analyze_alerts
    from tessie_mcp.diagnostics import finding
    from tessie_mcp.subsystems import build_subsystems
    level = lambda rule, **ev: {r["id"]: r["level"] for r in build_subsystems({}, {}, analyze_alerts({"results": []}), [finding("ámbar", rule, "x", "x", ev, "x")])["systems"]}
    assert level("tire_pressure")["tires"] == "ámbar" and level("hv_cell_weak")["hv_battery"] == "ámbar" and level("capacity_trend")["hv_battery"] == "ámbar"
    assert level("serious_alert", sistema="thermal")["thermal"] == "ámbar"
