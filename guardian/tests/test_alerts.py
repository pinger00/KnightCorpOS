from tessie_mcp.alerts import DAY, analyze_alerts


def test_alert_history_is_grouped_and_does_not_claim_resolution():
    now = 2_000_000_000
    analysis = analyze_alerts({"results": [
        {"timestamp": now - 2 * DAY, "name": "CHG_test", "description": "Charge issue", "customer_facing_messages": ["Unable to charge", "Try a different station"]},
        {"timestamp": now - 20 * DAY, "name": "CHG_test", "description": "Charge issue"},
        {"timestamp": now - 50 * DAY, "name": "CHG_test", "description": "Charge issue"},
        {"timestamp": now - 200 * DAY, "name": "MCU_old", "description": "Old event"},
        {"timestamp": now - 400 * DAY, "name": "TPMS_historical", "description": "Archived event"},
    ]}, now=now)

    assert analysis["records"] == 5
    assert analysis["unique_codes"] == 3
    assert analysis["last_30_days"] == 2
    charge = next(item for item in analysis["groups"] if item["code"] == "CHG_test")
    assert charge["status"] == "recent_recurrent"
    assert charge["resolution"]["confirmed"] is False
    assert "otro punto de carga" in charge["recommendation"]
    old = next(item for item in analysis["groups"] if item["code"] == "MCU_old")
    assert old["status"] == "quiet"
    assert "No se repite" in old["resolution"]["explanation"]
    historical = next(item for item in analysis["groups"] if item["code"] == "TPMS_historical")
    assert historical["status"] == "historical"
    assert "Histórica" in historical["status_label"]
    assert historical["resolution"]["confirmed"] is False
    assert analysis["historical_codes"] == 1
    assert analysis["historical_records"] == 1


def test_millisecond_timestamps_are_normalized():
    now = 2_000_000_000
    analysis = analyze_alerts({"results": [{"timestamp": (now - DAY) * 1000, "name": "BMS_test"}]}, now=now)
    assert analysis["last_30_days"] == 1
    assert analysis["groups"][0]["days_since_last"] == 1


def test_user_resolution_is_reopened_by_a_later_occurrence():
    now = 2_000_000_000
    payload = {"results": [{"timestamp": now - 20 * DAY, "name": "BMS_test"}]}
    resolved = analyze_alerts(payload, now=now, resolutions={"BMS_test": {"resolved_at": now - 10 * DAY, "note": "Taller"}})
    assert resolved["groups"][0]["resolution"]["confirmed"] is True
    assert resolved["groups"][0]["resolution"]["note"] == "Taller"

    reappeared_payload = {"results": payload["results"] + [{"timestamp": now - DAY, "name": "BMS_test"}]}
    reappeared = analyze_alerts(reappeared_payload, now=now, resolutions={"BMS_test": {"resolved_at": now - 10 * DAY, "note": "Taller"}})
    assert reappeared["groups"][0]["resolution"]["confirmed"] is False
    assert reappeared["groups"][0]["resolution"]["reappeared"] is True


def test_driver_notices_are_listed_but_never_raise_a_level():
    """«press the brake to shift» put brakes and steering in «revisión recomendada»."""
    import time
    from tessie_mcp.alerts import analyze_alerts, is_driver_notice
    from tessie_mcp.subsystems import build_subsystems
    assert is_driver_notice("DI_u001_brakeShiftReq") and is_driver_notice("MCU_w056_BrakeShiftRequired")
    assert is_driver_notice("THC_u0005_cabinHVACLimited_PT") and not is_driver_notice("THC_w0105_coolantBottleLowLevel")
    assert not is_driver_notice("BMS_w010_SW_Neg_Contactor_Drive") and not is_driver_notice("CHG_f035_pilotRationality")
    now = int(time.time())
    rows = [{"name": "DI_u001_brakeShiftReq", "timestamp": now - k * 3600} for k in range(1, 6)]
    rows += [{"name": "MCU_w056_BrakeShiftRequired", "timestamp": now - 7200,
              "impact": "The vehicle is unable to be shifted from the Park gear."}]
    analysis = analyze_alerts({"results": rows})
    assert analysis["recent_with_impact"] == 0 and analysis["last_24_hours_technical"] == 0
    assert all(g["driver_notice"] for g in analysis["groups"])
    systems = {r["id"]: r for r in build_subsystems({}, {}, analysis, [])["systems"]}
    assert all(r["level"] != "ámbar" for r in systems.values())
