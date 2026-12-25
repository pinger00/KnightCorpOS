from tessie_mcp.storage import HistoryStore

def test_round_trip(tmp_path):
    db=HistoryStore(str(tmp_path/"x.sqlite3")); db.save("VIN","battery",{"battery_level":80},1)
    assert db.load("VIN")[0]["payload"]["battery_level"] == 80


def test_alert_resolution_round_trip(tmp_path):
    db = HistoryStore(str(tmp_path / "x.sqlite3"))
    db.resolve_alert("VIN", "BMS_test", "Revisado en taller", 123)
    assert db.load_alert_resolutions("VIN")["BMS_test"] == {"resolved_at": 123, "note": "Revisado en taller"}
    db.reopen_alert("VIN", "BMS_test")
    assert db.load_alert_resolutions("VIN") == {}


def test_alert_events_are_deduplicated_and_latest_payload_is_kept(tmp_path):
    db = HistoryStore(str(tmp_path / "x.sqlite3"))
    first = {"results": [{"timestamp": 1_700_000_000_000, "name": "BMS_test", "message": "Primera lectura"}]}
    updated = {"results": [
        {"timestamp": 1_700_000_000_000, "name": "BMS_test", "message": "Texto actualizado"},
        {"timestamp": 1_700_000_100, "name": "CHG_test", "message": "Segundo evento"},
    ]}
    assert db.save_alert_events("VIN", first, captured_at=1_700_000_200) == 1
    assert db.save_alert_events("VIN", updated, captured_at=1_700_000_300) == 2
    rows = db.load_alert_events("VIN")["results"]
    assert len(rows) == 2
    assert rows[0]["message"] == "Texto actualizado"
    assert rows[1]["name"] == "CHG_test"


def test_control_audit_redacts_sensitive_parameters(tmp_path):
    db = HistoryStore(str(tmp_path / "x.sqlite3"))
    db.save_control_audit(
        "VIN", "enable_speed_limit",
        {"pin": "1234", "mph": 55, "lat": 41.2, "value": "Dirección privada"},
        "web", "blocked", "Confirmación incorrecta", 123,
    )
    row = db.load_control_audit("VIN")[0]
    assert row["attempted_at"] == 123
    assert row["params"] == {"pin": "[oculto]", "mph": 55, "lat": "[oculto]", "value": "[oculto]"}
    assert "1234" not in str(row)
