from __future__ import annotations

import asyncio
import time
from typing import Any

from .battery_health import normalize_battery_health
from .alerts import analyze_alerts
from .client import TessieError
from .diagnostics import diagnose


class CaptureScheduler:
    """Periodic, read-only capture using Tessie's cached vehicle state."""

    def __init__(self, connections: Any, store: Any, interval_minutes: int = 360):
        self.connections = connections
        self.store = store
        self.interval_seconds = max(15, int(interval_minutes)) * 60
        self.last_capture: int | None = None
        self.last_error: str | None = None
        self.captured_vehicles = 0
        self.captured_alert_events = 0
        self.captured_diagnostics = 0
        self._stop = asyncio.Event()

    def status(self) -> dict[str, Any]:
        return {
            "enabled": True,
            "interval_minutes": self.interval_seconds // 60,
            "last_capture": self.last_capture,
            "last_error": self.last_error,
            "captured_vehicles": self.captured_vehicles,
            "captured_alert_events": self.captured_alert_events,
            "captured_diagnostics": self.captured_diagnostics,
            "read_only": True,
            "uses_cache": True,
        }

    async def capture_once(self) -> int:
        if not self.connections.status.connected:
            self.captured_vehicles = 0
            return 0
        vehicles = await self.connections.client.vehicles()
        rows = vehicles.get("results", []) if isinstance(vehicles, dict) else []
        health_payload: dict[str, Any] = {}
        health_reader = getattr(self.connections.client, "battery_health_summary", None)
        if health_reader is not None:
            try:
                raw_health = await health_reader()
                if isinstance(raw_health, dict):
                    health_payload = raw_health
            except (TessieError, OSError, ValueError):
                # Battery-health availability must not prevent the core cached
                # state capture. The overview will expose it as unavailable.
                health_payload = {}
        captured = 0
        alert_events = 0
        diagnostics = 0
        captured_at = int(time.time())
        for row in rows:
            if not isinstance(row, dict):
                continue
            last = row.get("last_state") if isinstance(row.get("last_state"), dict) else row
            vin = row.get("vin") or last.get("vin")
            if not vin:
                continue
            # live=False maps to use_cache=true and must not intentionally wake
            # a sleeping vehicle.
            state = await self.connections.client.state(str(vin), live=False)
            self.store.save(str(vin), "state", state, captured_at)
            charge = state.get("charge_state") if isinstance(state, dict) else None
            if isinstance(charge, dict) and charge:
                self.store.save(str(vin), "battery", charge, captured_at)
            health = normalize_battery_health(health_payload, str(vin))
            if health["available"]:
                self.store.save(str(vin), "battery_health", health, captured_at)
            alert_payload: dict[str, Any] = {"results": []}
            alert_reader = getattr(self.connections.client, "alerts", None)
            if alert_reader is not None:
                try:
                    alert_payload = await alert_reader(str(vin))
                    alert_events += self.store.save_alert_events(
                        str(vin), alert_payload, captured_at
                    )
                except (TessieError, OSError, ValueError):
                    # Alert history is useful but optional: an upstream failure
                    # must not discard the cached state captured above.
                    pass
            stored_alerts = self.store.load_alert_events(str(vin))
            alerts_for_analysis = stored_alerts if stored_alerts["results"] else alert_payload
            history = self.store.load(str(vin))
            alert_analysis = analyze_alerts(
                alerts_for_analysis,
                resolutions=self.store.load_alert_resolutions(str(vin)),
                context_samples=history,
            )
            report = diagnose(state, charge or {}, alerts_for_analysis, history, alert_analysis)
            self.store.save(str(vin), "diagnostic", report, captured_at)
            diagnostics += 1
            captured += 1
        self.last_capture = captured_at
        self.captured_vehicles = captured
        self.captured_alert_events = alert_events
        self.captured_diagnostics = diagnostics
        self.last_error = None
        return captured

    async def run(self) -> None:
        while not self._stop.is_set():
            try:
                await self.capture_once()
            except (TessieError, OSError, ValueError) as exc:
                self.last_error = str(exc)
            try:
                await asyncio.wait_for(self._stop.wait(), timeout=self.interval_seconds)
            except TimeoutError:
                pass

    def stop(self) -> None:
        self._stop.set()
