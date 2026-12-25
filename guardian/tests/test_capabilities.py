from pathlib import Path

from tessie_mcp.capabilities import COMMANDS, inventory, vehicle_capability_profile


def test_command_catalog_matches_saved_official_openapi():
    saved = Path(__file__).parent / "fixtures" / "tessie-command-paths.txt"
    official = set(saved.read_text(encoding="utf-8").splitlines())
    catalogued = {item.endpoint for item in COMMANDS.values() if item.route_kind == "command"}
    assert catalogued == official


def test_inventory_is_explicit_about_legacy_limits():
    data = inventory()
    assert data["counts"] == {"read_only": 10, "controls": 58}
    assert data["fleet_telemetry"] == "detectar_por_vehiculo"
    assert COMMANDS["set_temperatures"].required == ("temperature",)
    assert COMMANDS["share"].required == ("value",)
    assert COMMANDS["schedule_software_update"].required == ("in_seconds",)


def test_vehicle_profile_hides_explicitly_unsupported_features():
    profile = vehicle_capability_profile({
        "vin": "5YJSA1CN0DFP00001",
        "charge_state": {"battery_level": 70},
        "climate_state": {"inside_temp": 21},
        "vehicle_state": {"locked": True, "sentry_mode_available": False},
        "vehicle_config": {"car_type": "models", "has_seat_cooling": False, "pws": False},
    })
    features = {item["id"]: item for item in profile["features"]}
    assert profile["model_year"] == 2013
    assert features["battery"]["visible"] is True
    assert features["sentry"]["status"] == "unsupported"
    assert features["sentry"]["visible"] is False
    assert all(item["action"] != "remote_boombox" for item in profile["visible_controls"])
    assert all(item["action"] != "remote_boombox" for item in profile["unconfirmed_controls"])


def test_vehicle_profile_separates_unconfirmed_manual_tests():
    profile = vehicle_capability_profile({
        "vin": "5YJSA1CN0DFP00001",
        "charge_state": {"battery_level": 70},
        "climate_state": {"inside_temp": 21},
        "vehicle_state": {"locked": True},
        "vehicle_config": {"car_type": "models", "pws": False},
    })
    unconfirmed = {item["action"] for item in profile["unconfirmed_controls"]}
    assert "set_cop_temp" in unconfirmed
    assert "remote_boombox" not in unconfirmed
