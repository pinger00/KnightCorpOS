"""The evidence rules on the two contactor events of the reference car (shapes as Tessie gives them)."""
from tessie_mcp.alert_evidence import gather

DAY = 86_400
T = 1_787_497_242            # BMS_w010 alone
NOW = T + 80 * DAY


def test_the_2026_contactor_warning_is_isolated_with_no_effect():
    alerts = {"results": [{"name": "BMS_w010_SW_Neg_Contactor_Drive", "timestamp": T},
                          {"name": "MCU_u006_DriverDoorOpen", "timestamp": T + 600}]}       # a notice is not company
    charges = {"results": [{"started_at": T + 1680, "energy_added": 31.7}]}
    drives = {"results": [{"started_at": T + 6 * 3600, "odometer_distance": 32.0}]}
    ev = gather("BMS_w010_SW_Neg_Contactor_Drive", alerts, drives, charges, NOW)
    assert ev["company_3h"] == [] and ev["after_24h"] == {"drives": 1, "km": 32.0, "charges": 1, "kwh": 31.7}
    assert ev["isolated_no_effect"] is True


def test_the_2025_contactor_event_came_with_hv_faults_and_is_not_isolated():
    t = T - 361 * DAY + 3 * 3600
    alerts = {"results": [{"name": "BMS_w009_SW_Pos_Contactor_Drive", "timestamp": t},
                          {"name": "BMS_f036_SW_HVIL", "timestamp": t},
                          {"name": "GTW_w019_bmsMia", "timestamp": t - 360}]}
    ev = gather("BMS_w009_SW_Pos_Contactor_Drive", alerts, {"results": []}, {"results": []}, t + 40 * DAY)
    assert ev["company_3h"] == ["BMS_f036_SW_HVIL", "GTW_w019_bmsMia"] and ev["isolated_no_effect"] is False


def test_not_isolated_when_recent_repeated_or_the_car_did_nothing_after():
    one = {"results": [{"name": "X_w001_a", "timestamp": T}]}
    moved = {"results": [{"started_at": T + 3600, "odometer_distance": 5}]}
    assert gather("X_w001_a", one, moved, None, T + 10 * DAY)["isolated_no_effect"] is False          # too recent
    two = {"results": [{"name": "X_w001_a", "timestamp": T - 20 * DAY}, {"name": "X_w001_a", "timestamp": T}]}
    assert gather("X_w001_a", two, moved, None, NOW)["isolated_no_effect"] is False                     # repeated
    assert gather("X_w001_a", one, {"results": []}, {"results": []}, NOW)["isolated_no_effect"] is False  # car idle
    assert gather("X_w001_a", one, None, None, NOW)["isolated_no_effect"] is False                      # unknown
