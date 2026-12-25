from tessie_mcp.battery_health import build_local_health_trend, normalize_battery_health


def test_battery_health_keeps_only_documented_numeric_facts():
    summary = normalize_battery_health({
        "results": [{
            "vin": "VIN1",
            "health_percent": 81.8,
            "degradation_percent": 18.2,
            "capacity": 69.5,
            "max_range": 302,
            "mystery_cell_score": 99,
        }],
    }, "VIN1")

    assert summary["available"] is True
    assert summary["latest"]["health_percent"] == 81.8
    assert summary["latest"]["capacity"] == 69.5
    assert "mystery_cell_score" not in summary["latest"]
    assert all(item["source"] == "Tessie battery_health" for item in summary["facts"])


def test_battery_health_does_not_invent_health_percentage():
    summary = normalize_battery_health({"result": {"capacity": 69.5, "max_range": 302}}, "VIN1")

    assert summary["available"] is True
    assert "health_percent" not in summary["latest"]
    assert "degradation_percent" not in summary["latest"]


def test_battery_health_requires_matching_vin_in_multi_vehicle_response():
    summary = normalize_battery_health({"results": [
        {"vin": "OTHER1", "health_percent": 90},
        {"vin": "OTHER2", "health_percent": 80},
    ]}, "VIN1")

    assert summary["available"] is False
    assert summary["latest"] == {}


def test_local_health_trend_collapses_refreshes_and_reports_exact_change():
    day = 1_700_000_000
    history = [
        {"captured_at": day, "source": "battery_health", "payload": {"latest": {"capacity": 70.0}}},
        {"captured_at": day + 600, "source": "battery_health", "payload": {"latest": {"capacity": 69.9}}},
        {"captured_at": day + 16 * 86400, "source": "battery_health", "payload": {"latest": {"capacity": 69.7}}},
        {"captured_at": day + 35 * 86400, "source": "battery_health", "payload": {"latest": {"capacity": 69.5}}},
    ]

    trend = build_local_health_trend(history)

    assert trend["daily_samples"] == 3
    assert trend["status"] == "comparable"
    assert trend["changes"]["capacity"]["first"] == 69.9
    assert trend["changes"]["capacity"]["delta"] == -0.4


def test_local_health_trend_refuses_to_compare_short_history():
    trend = build_local_health_trend([
        {"captured_at": 1_700_000_000, "source": "battery_health", "payload": {"latest": {"capacity": 69.5}}},
    ])

    assert trend["status"] == "collecting"
    assert trend["changes"] == {}


def test_health_change_compares_weeks_not_single_days():
    from tessie_mcp.battery_health import build_local_health_trend
    day = 86_400
    values = [85, 85, 85, 85, 85, 85, 85] + [85] * 7 + [83, 85, 85, 85, 85, 85, 85]   # one odd last reading
    rows = [{"captured_at": 1_700_000_000 + i * 2 * day, "source": "battery_health",
             "payload": {"latest": {"health_percent": v}}} for i, v in enumerate(values)]
    change = build_local_health_trend(rows)["changes"]["health_percent"]
    assert change["delta"] == 0.0 and change["days_per_end"] == 7
