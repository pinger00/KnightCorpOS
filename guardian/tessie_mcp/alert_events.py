"""Technical alert events (alerts within 3 h of each other) and what a reviewer needs to judge each
one. Shared by the night review (app/prex_guardian_noche.py) and its evaluation
(evals/guardian-alertas): the model sees exactly this shape in both.
"""
from __future__ import annotations

import time
from collections import Counter
from typing import Any

from .alerts import is_driver_notice

DAY = 86_400
GAP_S = 3 * 3600


def _rows(payload: Any) -> list[dict[str, Any]]:
    values = payload.get("results") if isinstance(payload, dict) else None
    return [r for r in values if isinstance(r, dict) and r.get("timestamp" if "name" in r else "started_at")] \
        if isinstance(values, list) else []


def build_events(alerts: Any) -> list[list[dict[str, Any]]]:
    technical = sorted((a for a in _rows(alerts) if not is_driver_notice(a.get("name"), a.get("customer_facing_messages"))), key=lambda a: a["timestamp"])
    out, cur = [], []
    for a in technical:
        if cur and a["timestamp"] - cur[-1]["timestamp"] > GAP_S:
            out.append(cur); cur = []
        cur.append(a)
    return out + ([cur] if cur else [])


def event_key(event: list[dict[str, Any]]) -> str:
    return f"{event[0]['timestamp']}:{','.join(sorted({a['name'] for a in event}))}"


def describe(event: list[dict[str, Any]], alerts: Any, drives: Any, charges: Any, now: int | None = None) -> dict[str, Any]:
    """The event as the reviewer sees it; repeats are counted for the 30 days after it, or until now."""
    now = int(time.time()) if now is None else now
    every = sorted(_rows(alerts), key=lambda a: a["timestamp"])
    technical = [a for a in every if not is_driver_notice(a.get("name"), a.get("customer_facing_messages"))]
    d, c = _rows(drives), _rows(charges)
    t0, t1 = event[0]["timestamp"], event[-1]["timestamp"]
    codes = Counter(a["name"] for a in event)
    info: dict[str, Any] = {}
    for a in event:
        info.setdefault(a["name"], {k: a.get(k) for k in ("description", "user_text", "impact", "audience") if a.get(k)})
    after_d = [x for x in d if t1 < x["started_at"] <= t1 + DAY]
    after_c = [x for x in c if t1 < x["started_at"] <= t1 + DAY]
    before = Counter(a["name"] for a in technical if a["timestamp"] < t0 - GAP_S and a["name"] in codes)
    horizon = min(t1 + 30 * DAY, now)
    reps = Counter(a["name"] for a in technical if t1 + GAP_S < a["timestamp"] <= horizon and a["name"] in codes)
    notices = Counter(a["name"] for a in every if t0 - 3600 <= a["timestamp"] <= t1 + 3600 and is_driver_notice(a.get("name"), a.get("customer_facing_messages")))
    charging = any(x["started_at"] - 1800 <= t0 <= (x.get("ended_at") or x["started_at"]) + 600 for x in c)
    driving = any(x["started_at"] - 600 <= t0 <= (x.get("ended_at") or x["started_at"]) + 600 for x in d)
    return {"inicio": time.strftime("%d/%m/%Y %H:%M", time.localtime(t0)), "duracion_min": round((t1 - t0) / 60),
            "codigos": dict(codes), "detalle_tesla": info, "avisos_conductor_alrededor": dict(notices),
            "durante": "carga" if charging else "conduccion" if driving else "aparcado",
            "despues_24h": {"viajes": len(after_d), "km": round(sum(x.get("odometer_distance") or 0 for x in after_d), 1),
                            "cargas": len(after_c), "kwh": round(sum(x.get("energy_added") or 0 for x in after_c), 1)},
            "antes_mismos_codigos": dict(before), "repeticiones_30_dias_siguientes": dict(reps)}
