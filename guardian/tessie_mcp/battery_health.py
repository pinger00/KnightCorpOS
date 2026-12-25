from __future__ import annotations

import math
from datetime import datetime, timezone
from statistics import median
from typing import Any


# Fields currently documented by Tessie's battery-health endpoints. Keeping a
# strict allow-list prevents an unexpected upstream value from silently becoming
# a diagnostic fact in the UI, PDF or MCP response.
VERIFIED_FIELDS: tuple[tuple[str, str, str], ...] = (
    ("health_percent", "Salud calculada por Tessie", " %"),
    ("degradation_percent", "Degradación calculada por Tessie", " %"),
    ("capacity", "Capacidad estimada por el BMS", " kWh"),
    ("original_capacity", "Capacidad original usada por Tessie", " kWh"),
    ("max_range", "Autonomía máxima calculada", " km"),
    ("max_ideal_range", "Autonomía ideal máxima", " km"),
    ("odometer", "Kilometraje de la estimación", " km"),
)


def _number(value: Any) -> int | float | None:
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        return None
    number = float(value)
    if not math.isfinite(number):
        return None
    return int(number) if number.is_integer() else number


def normalize_battery_health(payload: Any, vin: str | None = None) -> dict[str, Any]:
    """Return only documented battery-health facts with an explicit caveat.

    Tessie uses ``result`` for a current per-vehicle measurement and ``results``
    for list responses. No missing health percentage is calculated locally: an
    absent field remains absent instead of being inferred from pack labels.
    """

    if not isinstance(payload, dict):
        payload = {}
    candidates: list[dict[str, Any]] = []
    if isinstance(payload.get("result"), dict):
        candidates.append(payload["result"])
    if isinstance(payload.get("results"), list):
        candidates.extend(item for item in payload["results"] if isinstance(item, dict))

    selected: dict[str, Any] = {}
    if vin:
        selected = next((item for item in candidates if str(item.get("vin") or "").upper() == vin.upper()), {})
    if not selected and len(candidates) == 1:
        selected = candidates[0]

    latest: dict[str, int | float] = {}
    facts: list[dict[str, Any]] = []
    for field, label, unit in VERIFIED_FIELDS:
        value = _number(selected.get(field))
        if value is None:
            continue
        latest[field] = value
        facts.append({"field": field, "label": label, "value": value, "unit": unit, "source": "Tessie battery_health"})

    available = bool(latest)
    return {
        "available": available,
        "latest": latest,
        "facts": facts,
        "source": "Tessie API /battery_health",
        "method": (
            "Estimaciones del sistema de gestión de batería registradas por Tessie. "
            "Tessie indica que pueden fluctuar con calibración, temperatura, firmware e historial de carga."
        ),
        "limitations": [
            "No es una medición física independiente de celdas o módulos.",
            "Un valor ausente significa no disponible; Guardián no calcula un sustituto.",
            "Cambios aislados no demuestran degradación ni reparación.",
        ],
    }


def build_local_health_trend(history: list[dict[str, Any]]) -> dict[str, Any]:
    """Summarize Guardián's own daily battery-health snapshots.

    Multiple page refreshes on one day collapse into the latest daily point.
    The function reports exact change only; it does not assign a degradation
    severity or claim causality.
    """

    daily: dict[str, dict[str, Any]] = {}
    for row in history:
        if row.get("source") != "battery_health" or not isinstance(row.get("payload"), dict):
            continue
        captured_at = _number(row.get("captured_at"))
        latest = row["payload"].get("latest")
        if captured_at is None or not isinstance(latest, dict):
            continue
        date = datetime.fromtimestamp(float(captured_at), timezone.utc).date().isoformat()
        clean = {field: value for field, value in ((_field, _number(latest.get(_field))) for _field, _, _ in VERIFIED_FIELDS) if value is not None}
        if clean:
            daily[date] = {"timestamp": int(captured_at), "date": date, **clean}

    series = sorted(daily.values(), key=lambda item: item["timestamp"])
    changes: dict[str, dict[str, Any]] = {}
    for field in ("health_percent", "degradation_percent", "capacity", "max_range"):
        points = [item for item in series if item.get(field) is not None]
        if len(points) < 2:
            continue
        first, last = points[0], points[-1]
        # One day against another moved with temperature and calibration (84.8 -> 82.9 % in 40 days); the median
        # of the first and the last week (odd count, up to 7 days) is what is compared.
        k = max(1, min(7, len(points) // 3)) | 1
        if 2 * k > len(points):
            k = 1
        start = median(float(p[field]) for p in points[:k])
        end = median(float(p[field]) for p in points[-k:])
        delta = round(end - start, 3)
        relative = round(delta / start * 100, 3) if start else None
        changes[field] = {
            "first": round(start, 3),
            "latest": round(end, 3),
            "days_per_end": k,
            "delta": delta,
            "relative_percent": relative,
            "first_at": first["timestamp"],
            "latest_at": last["timestamp"],
        }

    span_days = 0
    if len(series) >= 2:
        span_days = max(0, (series[-1]["timestamp"] - series[0]["timestamp"]) // 86400)
    ready = len(series) >= 3 and span_days >= 30
    return {
        "status": "comparable" if ready else "collecting",
        "daily_samples": len(series),
        "span_days": span_days,
        "series": series,
        "changes": changes,
        "interpretation": (
            "Cambio observado entre muestras diarias locales; requiere contexto de temperatura, calibración, firmware y cargas."
            if ready
            else "Guardián está reuniendo muestras diarias; hacen falta al menos 3 días de lectura repartidos en 30 días para comparar."
        ),
        "caveat": "Una tendencia BMS no equivale a una medición física independiente de la batería.",
    }
