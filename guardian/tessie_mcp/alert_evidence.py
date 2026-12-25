"""Evidence around each technical alert, gathered by fixed rules.

What was checked by hand for BMS_w010, done for every technical alert of the last 90 days:
1. Company: other technical alerts within 3 h of each occurrence (contactor came with HVIL faults, lost modules and load
   shedding; the 2026 one came alone).
2. The car afterwards: drives and charges started in the 24 h after the last occurrence.
3. Recurrence: occurrences in 90 days and days since the last one.

«Aislada, sin efecto observado» only when all three say so: once in the whole stored history, alone, the car drove or charged
normally afterwards, and nothing for 30 days. Such an alert stays listed but does not raise a level. Anything
else is left as it was. The night model may read this evidence and explain it; it never changes a level.
"""
from __future__ import annotations

from typing import Any

from .alerts import is_driver_notice

DAY = 86_400
COMPANY_S = 3 * 3600
AFTER_S = DAY
QUIET_DAYS = 30


def _ts(value: Any) -> int | None:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return round(number / 1000 if number > 10_000_000_000 else number)


def _rows(payload: Any) -> list[dict[str, Any]]:
    values = payload.get("results") if isinstance(payload, dict) else None
    return [r for r in values if isinstance(r, dict)] if isinstance(values, list) else []


def gather(code: str, alerts: Any, drives: Any, charges: Any, now: int) -> dict[str, Any]:
    """The facts around one code; drives/charges may be None when unavailable (then «después» is unknown)."""
    rows = _rows(alerts)
    name = lambda r: str(r.get("name") or r.get("code") or "")
    times = sorted(t for r in rows if name(r) == code and (t := _ts(r.get("timestamp"))) is not None)
    if not times:
        return {"code": code, "occurrences_90d": 0}
    last = times[-1]
    company = sorted({name(r) for r in rows
                      if name(r) != code and not is_driver_notice(name(r), r.get("customer_facing_messages"))
                      and any(abs((_ts(r.get("timestamp")) or 0) - t) <= COMPANY_S for t in times)})
    after: dict[str, Any] | None = None
    if drives is not None or charges is not None:
        d = [r for r in _rows(drives) if last < (_ts(r.get("started_at")) or 0) <= last + AFTER_S]
        c = [r for r in _rows(charges) if last < (_ts(r.get("started_at")) or 0) <= last + AFTER_S]
        after = {"drives": len(d), "km": round(sum(float(r.get("odometer_distance") or 0) for r in d), 1),
                 "charges": len(c), "kwh": round(sum(float(r.get("energy_added") or 0) for r in c), 1)}
        if after["drives"] == 0 and after["charges"] == 0 and now - last < AFTER_S:
            after = None   # too early to say
    in_90 = [t for t in times if t >= now - 90 * DAY]
    days_quiet = (now - last) // DAY
    isolated = (len(times) == 1 and not company and after is not None
                and (after["drives"] > 0 or after["charges"] > 0) and days_quiet >= QUIET_DAYS)
    return {"code": code, "occurrences_90d": len(in_90), "occurrences_total": len(times), "last_seen": last, "days_since_last": days_quiet,
            "company_3h": company[:20], "after_24h": after, "isolated_no_effect": isolated}


def attach(alert_analysis: dict[str, Any], alerts: Any, drives: Any, charges: Any, now: int) -> None:
    """Adds group["evidence"] to every technical group seen in the last 90 days."""
    for group in alert_analysis.get("groups", []):
        if group.get("driver_notice") or not group.get("last_90_days"):
            continue
        group["evidence"] = gather(str(group.get("code")), alerts, drives, charges, now)
