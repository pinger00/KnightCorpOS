from types import SimpleNamespace

import pytest

from tessie_mcp.capture import CaptureScheduler
from tessie_mcp.storage import HistoryStore


class FakeClient:
    async def vehicles(self):
        return {"results": [{"vin": "VIN123"}]}

    async def state(self, vin, live=False):
        assert vin == "VIN123"
        assert live is False
        return {"vin": vin, "charge_state": {"battery_level": 78, "battery_range": 210}}

    async def battery_health_summary(self):
        return {"results": [{"vin": "VIN123", "capacity": 69.5, "health_percent": 81.8}]}

    async def alerts(self, vin):
        return {"results": [{"timestamp": 1_700_000_000, "name": "BMS_test"}]}


@pytest.mark.asyncio
async def test_scheduler_uses_cached_read_only_state(tmp_path):
    store = HistoryStore(str(tmp_path / "capture.sqlite3"))
    connections = SimpleNamespace(status=SimpleNamespace(connected=True), client=FakeClient())
    scheduler = CaptureScheduler(connections, store, interval_minutes=360)

    assert await scheduler.capture_once() == 1

    rows = store.load("VIN123")
    assert {row["source"] for row in rows} == {"state", "battery", "battery_health", "diagnostic"}
    assert next(row for row in rows if row["source"] == "battery")["payload"]["battery_level"] == 78
    assert next(row for row in rows if row["source"] == "battery_health")["payload"]["latest"]["health_percent"] == 81.8
    assert scheduler.status()["uses_cache"] is True
    assert scheduler.status()["captured_alert_events"] == 1
    assert scheduler.status()["captured_diagnostics"] == 1
    assert store.load_alert_events("VIN123")["results"][0]["name"] == "BMS_test"
    assert next(row for row in rows if row["source"] == "diagnostic")["payload"]["nivel_global"] == "verde"


@pytest.mark.asyncio
async def test_scheduler_does_nothing_while_disconnected(tmp_path):
    store = HistoryStore(str(tmp_path / "capture.sqlite3"))
    connections = SimpleNamespace(status=SimpleNamespace(connected=False), client=FakeClient())
    scheduler = CaptureScheduler(connections, store)
    assert await scheduler.capture_once() == 0
