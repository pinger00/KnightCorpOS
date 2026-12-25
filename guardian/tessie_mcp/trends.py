from __future__ import annotations

import math
from statistics import mean
from typing import Any

from .charging import build_charging_analysis
from .standby import build_standby_analysis


def _results(payload: Any) -> list[dict[str, Any]]:
    if not isinstance(payload, dict):
        return []
    values = payload.get("results")
    return [item for item in values if isinstance(item, dict)] if isinstance(values, list) else []


def _number(value: Any) -> float | None:
    if isinstance(value, bool):
        return None
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def _timestamp(value: Any) -> int | None:
    number = _number(value)
    if number is None:
        return None
    return round(number / 1000 if number > 10_000_000_000 else number)


def _delta(values: list[float]) -> dict[str, float | None]:
    """Change from the start to the end of the period: the median of the first and of the last third (at most 10
    values each), because one trip against another is pure noise."""
    if len(values) < 2:
        return {"absolute": None, "percent": None}
    from statistics import median
    k = max(1, min(10, len(values) // 3)) | 1      # odd, so the median is one real value, not an average of two
    first, last = median(values[:k]), median(values[-k:])
    absolute = last - first
    percent = absolute / first * 100 if first else None
    return {"absolute": round(absolute, 1), "percent": round(percent, 1) if percent is not None else None}


def _pearson(pairs: list[tuple[float, float]]) -> float | None:
    if len(pairs) < 5:
        return None
    xs, ys = [pair[0] for pair in pairs], [pair[1] for pair in pairs]
    mx, my = mean(xs), mean(ys)
    numerator = sum((x - mx) * (y - my) for x, y in pairs)
    denominator = math.sqrt(sum((x - mx) ** 2 for x in xs) * sum((y - my) ** 2 for y in ys))
    return round(numerator / denominator, 2) if denominator else None


def _temperature_adjustment(points: list[dict[str, Any]]) -> dict[str, Any]:
    """Estimate temperature influence while controlling for elapsed time.

    This is a descriptive two-variable linear model, not a causal claim.  Time
    and temperature are centred to keep the calculation stable and make the
    reference temperature the mean of the observed comparable samples.
    """
    usable = [
        point for point in points
        if point.get("comparable") and point.get("outside_temp_c") is not None
    ]
    if len(usable) < 6:
        return {
            "available": False,
            "samples": len(usable),
            "reason": "Se necesitan al menos seis muestras comparables con temperatura.",
        }

    timestamps = [float(point["timestamp"]) for point in usable]
    temperatures = [float(point["outside_temp_c"]) for point in usable]
    ranges = [float(point["range_at_full_km"]) for point in usable]
    mean_timestamp = mean(timestamps)
    reference_temp = mean(temperatures)
    mean_range = mean(ranges)
    times = [(value - mean_timestamp) / 86400 for value in timestamps]
    temps = [value - reference_temp for value in temperatures]
    ys = [value - mean_range for value in ranges]

    sum_tt = sum(value * value for value in times)
    sum_zz = sum(value * value for value in temps)
    sum_tz = sum(t * z for t, z in zip(times, temps))
    sum_ty = sum(t * y for t, y in zip(times, ys))
    sum_zy = sum(z * y for z, y in zip(temps, ys))
    determinant = sum_tt * sum_zz - sum_tz * sum_tz
    if abs(determinant) < 1e-9:
        return {
            "available": False,
            "samples": len(usable),
            "reason": "El tiempo y la temperatura están demasiado alineados para separarlos con fiabilidad.",
        }

    time_slope = (sum_ty * sum_zz - sum_zy * sum_tz) / determinant
    temperature_slope = (sum_zy * sum_tt - sum_ty * sum_tz) / determinant
    residuals = [
        y - (time_slope * t + temperature_slope * z)
        for t, z, y in zip(times, temps, ys)
    ]
    total_variance = sum(y * y for y in ys)
    r_squared = 1 - sum(value * value for value in residuals) / total_variance if total_variance else None

    adjusted_by_timestamp: dict[int, float] = {}
    for point in usable:
        adjusted_by_timestamp[int(point["timestamp"])] = float(point["range_at_full_km"]) - temperature_slope * (float(point["outside_temp_c"]) - reference_temp)

    return {
        "available": True,
        "samples": len(usable),
        "reference_temp_c": round(reference_temp, 1),
        "km_per_c": round(temperature_slope, 3),
        "time_km_per_day": round(time_slope, 3),
        "r_squared": round(r_squared, 2) if r_squared is not None else None,
        "adjusted_by_timestamp": adjusted_by_timestamp,
        "warning": "Modelo descriptivo: separa estadísticamente tiempo y temperatura, pero no demuestra causalidad.",
    }


MIN_EFFICIENCY_KM = 2.0


def _weighted_delta(series: list[dict[str, Any]]) -> dict[str, float | None]:
    """Consumption change: kWh/km of the first third of the trips against the last third. Tessie's energy per
    trip is too rough to compare trips one by one; in blocks it is steady."""
    k = len(series) // 3
    if k < 5:
        return {"absolute": None, "percent": None}
    rate = lambda part: sum(p["energy_kwh"] for p in part) * 1000 / sum(p["distance_km"] for p in part)
    first, last = rate(series[:k]), rate(series[-k:])
    return {"absolute": round(last - first, 1), "percent": round((last - first) / first * 100, 1) if first else None}


def real_range(series: list[dict[str, Any]], soc: Any = None) -> dict[str, Any]:
    """Kilometres really driven per percent of battery over the last trips (the car's rated figure is optimistic). Trips that
    end with more charge than they began (downhill) count too, or it would look worse."""
    trips = [t for t in series if (t.get("distance_km") or 0) >= 10 and t.get("start_soc") is not None and t.get("end_soc") is not None][-20:]
    km, used = sum(t["distance_km"] for t in trips), sum(t["start_soc"] - t["end_soc"] for t in trips)
    if len(trips) < 8 or km < 150 or used < 30:
        return {"available": False, "trips": len(trips)}
    level = _number(soc)
    return {"available": True, "trips": len(trips), "km": round(km), "at_full_km": round(km / used * 100), "now_km": round(km / used * level) if level is not None else None}


def build_trends(states_payload: Any, drives_payload: Any, charges_payload: Any, idles_payload: Any = None) -> dict[str, Any]:
    range_series: list[dict[str, Any]] = []
    for row in sorted(_results(states_payload), key=lambda item: _timestamp(item.get("timestamp")) or 0):
        timestamp = _timestamp(row.get("timestamp"))
        soc = _number(row.get("battery_level"))
        current_range = _number(row.get("battery_range"))
        if timestamp is None or soc is None or soc <= 0 or current_range is None:
            continue
        full_range = current_range * 100 / soc
        power = _number(row.get("power"))
        shift = row.get("shift_state")
        resting = (shift in {None, "P"}) and (power is None or abs(power) <= 2)
        comparable = soc >= 70 and resting
        range_series.append({
            "timestamp": timestamp,
            "range_km": round(current_range, 1),
            "range_at_full_km": round(full_range, 1),
            "soc": round(soc, 1),
            "outside_temp_c": _number(row.get("outside_temp")),
            "inside_temp_c": _number(row.get("inside_temp")),
            "state": row.get("state"),
            "charging_state": row.get("charging_state"),
            "shift_state": shift,
            "power_kw": power,
            "firmware": row.get("version"),
            "comparable": comparable,
            "comparison_reason": "SOC ≥ 70 %, aparcado y sin consumo significativo" if comparable else "Muestra contextual; no se usa para estimar degradación",
        })

    comparable = [point for point in range_series if point["comparable"]]
    adjustment = _temperature_adjustment(range_series)
    adjusted_values: list[float] = []
    if adjustment.get("available"):
        adjusted_by_timestamp = adjustment.pop("adjusted_by_timestamp")
        for point in range_series:
            adjusted = adjusted_by_timestamp.get(int(point["timestamp"]))
            point["range_at_reference_temp_km"] = round(adjusted, 1) if adjusted is not None else None
        adjusted_values = [
            float(point["range_at_reference_temp_km"])
            for point in range_series
            if point.get("range_at_reference_temp_km") is not None
        ]
    else:
        for point in range_series:
            point["range_at_reference_temp_km"] = None
    primary = comparable if len(comparable) >= 2 else range_series
    primary_values = [float(point["range_at_full_km"]) for point in primary]
    temperature_pairs = [
        (float(point["outside_temp_c"]), float(point["range_at_full_km"]))
        for point in comparable
        if point["outside_temp_c"] is not None
    ]

    # Tessie rounds energy_used, so a trip of a few hundred metres gives absurd Wh/km. Those trips are left out of
    # the chart, and the figure is total energy / total km, not a mean of per-trip ratios (which can double it).
    efficiency_series: list[dict[str, Any]] = []
    short_trips = 0
    for row in sorted(_results(drives_payload), key=lambda item: _timestamp(item.get("started_at")) or 0):
        distance = _number(row.get("odometer_distance"))
        energy = _number(row.get("energy_used"))
        timestamp = _timestamp(row.get("started_at"))
        if timestamp is None or distance is None or distance <= 0 or energy is None:
            continue
        if distance < MIN_EFFICIENCY_KM:
            short_trips += 1
            continue
        efficiency_series.append({
            "timestamp": timestamp,
            "wh_per_km": round(energy * 1000 / distance),
            "distance_km": round(distance, 1),
            "energy_kwh": round(energy, 2),
            "outside_temp_c": _number(row.get("average_outside_temperature")),
            "inside_temp_c": _number(row.get("average_inside_temperature")),
            "average_speed_kmh": _number(row.get("average_speed")),
            "start_soc": _number(row.get("starting_battery")),
            "end_soc": _number(row.get("ending_battery")),
        })

    efficiency_values = [float(point["wh_per_km"]) for point in efficiency_series]
    charging = build_charging_analysis(charges_payload)
    standby = build_standby_analysis(idles_payload)
    return {
        "range": {
            "series": range_series,
            "comparable_samples": len(comparable),
            "total_samples": len(range_series),
            "delta": _delta(primary_values),
            "temperature_adjusted_delta": _delta(adjusted_values),
            "temperature_relation": {
                "pearson_r": _pearson(temperature_pairs),
                "samples": len(temperature_pairs),
                "warning": "Una correlación no demuestra causalidad.",
            },
            "temperature_adjustment": adjustment,
        },
        "efficiency": {
            "series": efficiency_series,
            "average_wh_per_km": (round(sum(p["energy_kwh"] for p in efficiency_series) * 1000
                                        / sum(p["distance_km"] for p in efficiency_series))
                                  if efficiency_series else None),
            "short_trips_excluded": short_trips,
            "real_range": real_range(efficiency_series),
            "delta": _weighted_delta(efficiency_series),
        },
        "charging": charging,
        "standby": standby,
        "coverage": {
            "range_samples": len(range_series),
            "comparable_range_samples": len(comparable),
            "drives": len(efficiency_series),
            "charges": charging["sessions"],
            "idles": standby["sessions"],
        },
    }
