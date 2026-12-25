from __future__ import annotations

import math
from statistics import mean, median, quantiles
from typing import Any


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


def build_standby_analysis(payload: Any) -> dict[str, Any]:
    """Describe Tessie idle sessions without inventing a manufacturer limit."""

    raw = payload.get("results") if isinstance(payload, dict) else None
    rows = [item for item in raw if isinstance(item, dict)] if isinstance(raw, list) else []
    series: list[dict[str, Any]] = []
    for row in sorted(rows, key=lambda item: _timestamp(item.get("started_at")) or 0):
        started = _timestamp(row.get("started_at"))
        ended = _timestamp(row.get("ended_at"))
        start_soc = _number(row.get("starting_battery"))
        end_soc = _number(row.get("ending_battery"))
        if started is None or ended is None or ended <= started:
            continue
        duration_hours = (ended - started) / 3600
        drop = start_soc - end_soc if start_soc is not None and end_soc is not None else None
        climate_fraction = _number(row.get("climate_fraction"))
        sentry_fraction = _number(row.get("sentry_fraction"))
        no_auxiliary_load = climate_fraction == 0 and sentry_fraction == 0
        comparable = duration_hours >= 6 and no_auxiliary_load and drop is not None and drop >= 0
        comparison_reasons = []
        if duration_hours < 6:
            comparison_reasons.append("menos de 6 h")
        if climate_fraction is None or sentry_fraction is None:
            comparison_reasons.append("cargas auxiliares no publicadas")
        elif climate_fraction > 0 or sentry_fraction > 0:
            comparison_reasons.append("Climatización o Sentry activos")
        if drop is None:
            comparison_reasons.append("SOC incompleto")
        series.append({
            "started_at": started,
            "ended_at": ended,
            "duration_hours": round(duration_hours, 2),
            "start_soc": start_soc,
            "end_soc": end_soc,
            "battery_drop_percent": round(drop, 2) if drop is not None else None,
            "drop_percent_per_day": round(drop / duration_hours * 24, 2) if drop is not None else None,
            "rated_range_used_km": _number(row.get("rated_range_used")),
            "energy_used_kwh": _number(row.get("energy_used")),
            "climate_fraction": climate_fraction,
            "sentry_fraction": sentry_fraction,
            "comparable": comparable,
            "comparison_reason": (
                "Al menos 6 h sin climatización ni Sentry publicados"
                if comparable
                else f"Contextual: {', '.join(comparison_reasons) or 'condiciones no comparables'}"
            ),
            "outlier": False,
        })

    comparable = [item for item in series if item["comparable"] and item["drop_percent_per_day"] is not None]
    rates = [float(item["drop_percent_per_day"]) for item in comparable]
    outlier_threshold: float | None = None
    if len(rates) >= 5:
        q1, _, q3 = quantiles(rates, n=4, method="inclusive")
        outlier_threshold = q3 + 1.5 * (q3 - q1)
        for item in comparable:
            # Tessie's SOC is a whole percent, so the true drop may be up to 1 point less (half a point at each
            # end); 70→68 in 7 h read 6.9 %/day but could be 3.4. Atypical only if it still is at worst.
            lowest = max(0.0, float(item["battery_drop_percent"]) - 1) / float(item["duration_hours"]) * 24
            item["outlier"] = lowest > outlier_threshold

    total_hours = sum(float(item["duration_hours"]) for item in series)
    total_energy = sum(float(item["energy_used_kwh"]) for item in series if item.get("energy_used_kwh") is not None)
    anomalies = [item for item in comparable if item["outlier"]]
    return {
        "available": isinstance(raw, list),
        "series": series,
        "sessions": len(series),
        "comparable_sessions": len(comparable),
        "total_hours": round(total_hours, 1),
        "total_energy_kwh": round(total_energy, 2),
        "average_comparable_drop_per_day": round(mean(rates), 2) if rates else None,
        "median_comparable_drop_per_day": round(median(rates), 2) if rates else None,
        "outlier_threshold_percent_per_day": round(outlier_threshold, 2) if outlier_threshold is not None else None,
        "anomalies": anomalies,
        "method": (
            "Compara solo reposos de al menos 6 horas sin climatización ni Sentry publicados. "
            "Con 5 o más sesiones usa el criterio estadístico Q3 + 1,5×IQR del propio vehículo."
        ),
        "interpretation": (
            f"{len(anomalies)} {'sesión atípica' if len(anomalies) == 1 else 'sesiones atípicas'} frente al historial individual; no demuestra una avería."
            if anomalies
            else "No se detecta una sesión atípica con la base comparable disponible."
            if len(rates) >= 5
            else "Aún no hay cinco reposos comparables; los valores permanecen descriptivos."
        ),
        "limitations": [
            "Tessie agrupa periodos de inactividad; no identifica por sí sola qué componente consumió energía.",
            "Climatización, Sentry, temperatura, despertares y conectividad pueden cambiar el consumo.",
            "El umbral es estadístico e individual, no un límite oficial de Tesla.",
        ],
    }
