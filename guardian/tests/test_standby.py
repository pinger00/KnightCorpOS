from tessie_mcp.standby import build_standby_analysis


def test_standby_uses_vehicle_history_and_marks_statistical_outlier():
    start = 1_700_000_000
    drops = [1, 1, 1, 1, 1, 4]
    rows = []
    for index, drop in enumerate(drops):
        begun = start + index * 86400
        rows.append({
            "started_at": begun,
            "ended_at": begun + 8 * 3600,
            "starting_battery": 80,
            "ending_battery": 80 - drop,
            "climate_fraction": 0,
            "sentry_fraction": 0,
            "energy_used": drop * 0.7,
        })

    report = build_standby_analysis({"results": rows})

    assert report["available"] is True
    assert report["comparable_sessions"] == 6
    assert len(report["anomalies"]) == 1
    assert report["anomalies"][0]["battery_drop_percent"] == 4
    assert "no demuestra" in report["interpretation"]


def test_standby_keeps_auxiliary_consumption_as_context_only():
    report = build_standby_analysis({"results": [{
        "started_at": 1_700_000_000,
        "ended_at": 1_700_028_800,
        "starting_battery": 80,
        "ending_battery": 77,
        "climate_fraction": 0.5,
        "sentry_fraction": 0,
    }]})

    assert report["sessions"] == 1
    assert report["comparable_sessions"] == 0
    assert report["series"][0]["comparable"] is False
    assert report["anomalies"] == []


def test_standby_distinguishes_unavailable_route_from_empty_history():
    assert build_standby_analysis({})["available"] is False
    assert build_standby_analysis({"results": []})["available"] is True


def test_a_rounding_sized_drop_is_not_atypical():
    """70→68 in 7 h reads 6.9 %/day, but with whole-percent SOC it may be a 1-point drop (3.4 %/day)."""
    start = 1_700_000_000
    rows = []
    for index, (hours, drop) in enumerate([(8, 1), (8, 1), (8, 1), (8, 1), (8, 0), (7, 2), (8, 4)]):
        begun = start + index * 86400
        rows.append({"started_at": begun, "ended_at": begun + hours * 3600, "starting_battery": 70,
                     "ending_battery": 70 - drop, "climate_fraction": 0, "sentry_fraction": 0})
    report = build_standby_analysis({"results": rows})
    assert [a["battery_drop_percent"] for a in report["anomalies"]] == [4]
