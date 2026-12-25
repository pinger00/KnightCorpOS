from tessie_mcp.trends import build_trends


def test_range_is_normalized_and_context_is_preserved():
    states = {"results": [
        {"timestamp": 1000, "battery_level": 80, "battery_range": 240, "outside_temp": 10, "shift_state": "P", "power": 0},
        {"timestamp": 2000, "battery_level": 90, "battery_range": 261, "outside_temp": 20, "shift_state": "P", "power": 0},
        {"timestamp": 3000, "battery_level": 40, "battery_range": 112, "outside_temp": 15, "shift_state": "D", "power": 20},
    ]}
    result = build_trends(states, {"results": []}, {"results": []})
    series = result["range"]["series"]
    assert series[0]["range_at_full_km"] == 300.0
    assert series[1]["range_at_full_km"] == 290.0
    assert series[2]["comparable"] is False
    assert result["range"]["comparable_samples"] == 2
    assert result["range"]["delta"] == {"absolute": -10.0, "percent": -3.3}


def test_efficiency_keeps_trip_context():
    drives = {"results": [{
        "started_at": 1000,
        "odometer_distance": 50,
        "energy_used": 10,
        "average_outside_temperature": 7,
        "average_speed": 65,
    }]}
    result = build_trends({"results": []}, drives, {"results": []})
    point = result["efficiency"]["series"][0]
    assert point["wh_per_km"] == 200
    assert point["outside_temp_c"] == 7
    assert point["average_speed_kmh"] == 65


def test_temperature_adjustment_separates_time_and_temperature():
    rows = []
    base = 1_700_000_000
    temperatures = [10, 25, 14, 28, 18, 30, 12, 24]
    for day, temperature in enumerate(temperatures):
        # True descriptive pattern: -0.2 km/day and -1.5 km/°C.
        full_range = 310 - 0.2 * day - 1.5 * (temperature - 20)
        rows.append({
            "timestamp": base + day * 86400,
            "battery_level": 80,
            "battery_range": full_range * 0.8,
            "outside_temp": temperature,
            "shift_state": "P",
            "power": 0,
        })
    result = build_trends({"results": rows}, {"results": []}, {"results": []})
    adjustment = result["range"]["temperature_adjustment"]
    assert adjustment["available"] is True
    assert adjustment["km_per_c"] == -1.5
    assert adjustment["time_km_per_day"] == -0.2
    assert all(point["range_at_reference_temp_km"] is not None for point in result["range"]["series"])


def test_efficiency_is_weighted_and_short_trips_are_left_out():
    drives = {"results": [
        {"started_at": 1000, "odometer_distance": 100, "energy_used": 18},
        {"started_at": 2000, "odometer_distance": 10, "energy_used": 3},
        {"started_at": 3000, "odometer_distance": 0.3, "energy_used": 2.6},   # rounding noise: 8667 Wh/km
    ]}
    eff = build_trends({"results": []}, drives, {"results": []})["efficiency"]
    assert [p["wh_per_km"] for p in eff["series"]] == [180, 300]
    assert eff["average_wh_per_km"] == 191          # 21 kWh / 110 km, not the mean of 180 and 300
    assert eff["short_trips_excluded"] == 1


def test_delta_is_not_one_trip_against_another():
    from tessie_mcp.trends import _delta
    values = [200, 180, 210, 190, 205, 195, 400]      # steady, then one odd trip at the end
    assert _delta(values)["absolute"] == 5.0          # median of the first three (200) vs the last three (205)


def test_consumption_change_compares_blocks_weighted_by_km():
    rows = [{"started_at": 1000 + i, "odometer_distance": d, "energy_used": e}
            for i, (d, e) in enumerate([(10, 2.0)] * 5 + [(5, -0.5)] + [(10, 2.0)] * 4 + [(20, 4.2)] * 5)]
    eff = build_trends({"results": []}, {"results": rows}, {"results": []})["efficiency"]
    assert eff["delta"] == {"absolute": 10.0, "percent": 5.0}     # 200 -> 210 Wh/km


def test_real_range_comes_from_the_trips_and_counts_downhill_ones():
    from tessie_mcp.trends import real_range
    trip = lambda km, a, b: {"distance_km": km, "start_soc": a, "end_soc": b}
    trips = [trip(30, 60, 50)] * 9 + [trip(30, 50, 51)]
    assert real_range(trips, 50) == {"available": True, "trips": 10, "km": 300, "at_full_km": 337, "now_km": 169}
    assert not real_range(trips[:5], 50)["available"] and not real_range([trip(5, 60, 50)] * 20, 50)["available"]
