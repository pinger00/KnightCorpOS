from __future__ import annotations

import math
from statistics import median, quantiles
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


MIN_KWH = 3   # Under this, rounding and the car's own use decide the ratio (0.11 of 0.17 kWh read as «64 %»)


def build_charging_analysis(payload: Any) -> dict[str, Any]:
    """Analyse documented Tessie charge fields against the vehicle's own history.

    The calculation deliberately avoids manufacturer thresholds. Energy added is
    compared with energy used only when both values are complete and plausible.
    Sessions are grouped by Tessie's documented ``is_supercharger`` flag so AC
    and Supercharger behaviour are not mixed.
    """

    raw = payload.get("results") if isinstance(payload, dict) else None
    rows = [item for item in raw if isinstance(item, dict)] if isinstance(raw, list) else []
    series: list[dict[str, Any]] = []
    for row in sorted(rows, key=lambda item: _timestamp(item.get("started_at")) or 0):
        started = _timestamp(row.get("started_at"))
        ended = _timestamp(row.get("ended_at"))
        if started is None:
            continue
        duration_seconds = ended - started if ended is not None and ended > started else None
        energy_added = _number(row.get("energy_added"))
        energy_used = _number(row.get("energy_used"))
        efficiency = (
            energy_added / energy_used * 100
            if energy_added is not None and energy_used is not None and energy_used > 0 and energy_added >= 0
            else None
        )
        loss = energy_used - energy_added if energy_added is not None and energy_used is not None else None
        is_supercharger = row.get("is_supercharger") if isinstance(row.get("is_supercharger"), bool) else None
        comparison_group = "supercharger" if is_supercharger is True else "other" if is_supercharger is False else None
        comparable = (
            comparison_group is not None
            and duration_seconds is not None
            and efficiency is not None
            and 0 <= efficiency <= 105
            and loss is not None
            and loss >= -0.05 * energy_used
            and energy_added >= MIN_KWH
        )
        reasons = []
        if comparison_group is None:
            reasons.append("tipo de punto no publicado")
        if duration_seconds is None:
            reasons.append("duración incompleta")
        if efficiency is None:
            reasons.append("energía incompleta")
        elif efficiency > 105 or efficiency < 0:
            reasons.append("balance energético no comparable")
        elif energy_added < MIN_KWH:
            reasons.append(f"menos de {MIN_KWH} kWh")
        series.append({
            "id": row.get("id"),
            "started_at": started,
            "ended_at": ended,
            "duration_seconds": duration_seconds,
            "start_soc": _number(row.get("starting_battery")),
            "end_soc": _number(row.get("ending_battery")),
            "energy_added_kwh": energy_added,
            "energy_used_kwh": energy_used,
            "loss_kwh": round(loss, 2) if loss is not None else None,
            "transfer_efficiency_percent": round(efficiency, 2) if efficiency is not None else None,
            "average_input_kw": round(energy_used / (duration_seconds / 3600), 2) if energy_used is not None and duration_seconds else None,
            "is_supercharger": is_supercharger,
            "comparison_group": comparison_group,
            "comparable": comparable,
            "comparison_reason": (
                "Comparable con sesiones del mismo tipo"
                if comparable
                else f"Solo contexto: {', '.join(reasons) or 'datos insuficientes'}"
            ),
            "outlier": False,
        })

    thresholds: dict[str, float] = {}
    comparable_by_group: dict[str, list[dict[str, Any]]] = {"supercharger": [], "other": []}
    for item in series:
        if item["comparable"]:
            comparable_by_group[item["comparison_group"]].append(item)
    for group, items in comparable_by_group.items():
        values = [float(item["transfer_efficiency_percent"]) for item in items]
        if len(values) < 5:
            continue
        q1, _, q3 = quantiles(values, n=4, method="inclusive")
        threshold = q1 - 1.5 * (q3 - q1)
        thresholds[group] = round(threshold, 2)
        for item in items:
            item["outlier"] = float(item["transfer_efficiency_percent"]) < threshold

    comparable = [item for item in series if item["comparable"]]
    efficiencies = [float(item["transfer_efficiency_percent"]) for item in comparable]
    anomalies = [item for item in comparable if item["outlier"]]
    energy_added_values = [float(item["energy_added_kwh"]) for item in series if item["energy_added_kwh"] is not None]
    energy_used_values = [float(item["energy_used_kwh"]) for item in series if item["energy_used_kwh"] is not None]
    loss_values = [float(item["loss_kwh"]) for item in series if item["loss_kwh"] is not None]
    return {
        "available": isinstance(raw, list),
        "series": series,
        "sessions": len(series),
        "comparable_sessions": len(comparable),
        "supercharger_sessions": sum(item["is_supercharger"] is True for item in series),
        "other_sessions": sum(item["is_supercharger"] is False for item in series),
        "total_energy_added_kwh": round(sum(energy_added_values), 2),
        "total_energy_used_kwh": round(sum(energy_used_values), 2),
        "total_loss_kwh": round(sum(loss_values), 2),
        "median_transfer_efficiency_percent": round(median(efficiencies), 2) if efficiencies else None,
        "outlier_thresholds_percent": thresholds,
        "anomalies": anomalies,
        "method": (
            "Compara energía añadida con energía usada y separa Supercharger de otros puntos. "
            "Con 5 o más sesiones comparables del mismo grupo detecta valores bajos mediante Q1 - 1,5×IQR."
        ),
        "interpretation": (
            f"{len(anomalies)} {'sesión atípica' if len(anomalies) == 1 else 'sesiones atípicas'} por transferencia energética frente al historial del mismo tipo; no demuestra una avería del coche."
            if anomalies
            else "No se detecta una transferencia energética atípica con la base comparable disponible."
            if thresholds
            else "Aún no hay cinco sesiones comparables del mismo tipo; los valores permanecen descriptivos."
        ),
        "limitations": [
            "Tessie no publica en esta ruta el motivo de finalización ni confirma una interrupción.",
            "Temperatura, acondicionamiento del pack, potencia del punto y pérdidas eléctricas pueden cambiar el balance.",
            "El umbral es estadístico e individual, no un límite oficial de Tesla.",
        ],
    }
