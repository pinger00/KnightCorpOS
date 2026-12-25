from tessie_mcp.charging import build_charging_analysis


def test_charging_compares_only_same_documented_point_type():
    start = 1_700_000_000
    efficiencies = [93, 93, 92.8, 93.2, 80]
    rows = []
    for index, efficiency in enumerate(efficiencies):
        rows.append({
            "id": index,
            "started_at": start + index * 86400,
            "ended_at": start + index * 86400 + 4 * 3600,
            "starting_battery": 20,
            "ending_battery": 80,
            "energy_used": 50,
            "energy_added": 50 * efficiency / 100,
            "is_supercharger": False,
        })
    rows.append({
        "id": 99,
        "started_at": start + 6 * 86400,
        "ended_at": start + 6 * 86400 + 3600,
        "energy_used": 50,
        "energy_added": 35,
        "is_supercharger": True,
    })

    report = build_charging_analysis({"results": rows})

    assert report["available"] is True
    assert report["comparable_sessions"] == 6
    assert len(report["anomalies"]) == 1
    assert report["anomalies"][0]["id"] == 4
    assert "other" in report["outlier_thresholds_percent"]
    assert "supercharger" not in report["outlier_thresholds_percent"]


def test_charging_keeps_incomplete_energy_as_context():
    report = build_charging_analysis({"results": [{
        "started_at": 1_700_000_000,
        "ended_at": 1_700_003_600,
        "starting_battery": 30,
        "ending_battery": 60,
        "energy_added": 20,
        "is_supercharger": False,
    }]})

    assert report["series"][0]["comparable"] is False
    assert report["series"][0]["transfer_efficiency_percent"] is None
    assert report["anomalies"] == []


def test_charging_distinguishes_unavailable_route_from_empty_history():
    assert build_charging_analysis({})["available"] is False
    assert build_charging_analysis({"results": []})["available"] is True
