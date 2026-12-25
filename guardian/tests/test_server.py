import pytest

from tessie_mcp import server
from tessie_mcp.webapp import VIN_DEMO
from tessie_mcp.storage import HistoryStore


@pytest.mark.anyio
async def test_mcp_diagnostic_exposes_same_subsystem_model():
    result = await server.diagnostic(VIN_DEMO)
    assert result["nivel_global"] == "verde"          # One odd night in the demo is noted, not a warning
    assert result["alertas"]["unique_codes"] == 3
    assert result["historial_alertas"]["deduplicated"] is True
    assert result["reposo"]["comparable_sessions"] == 6
    assert result["carga"]["comparable_sessions"] == 6
    assert {"standby", "charging", "temperature", "cells"} <= {item["id"] for item in result["comprobaciones"]}


@pytest.mark.anyio
async def test_mcp_safe_to_drive_uses_evaluator_instead_of_recursing():
    result = await server.safe_to_drive(VIN_DEMO)
    # Demo warnings concern standby/charging, not a direct driving obstruction.
    findings = result["diagnóstico"]["hallazgos"]
    assert findings
    assert all(f.get("relevancia_conducción") == "no_directa" for f in findings if f["nivel"] == "ámbar")
    assert result["evaluación"]["recomendación"] == "SIN BLOQUEOS OBSERVADOS"
    assert "subsistemas" in result["diagnóstico"]


@pytest.mark.anyio
async def test_mcp_blocked_control_is_audited_without_confirmation(monkeypatch, tmp_path):
    audit_store = HistoryStore(str(tmp_path / "audit.sqlite3"))
    monkeypatch.setattr(server, "store", audit_store)
    monkeypatch.setattr(server.settings, "control_enabled", False)
    result = await server.vehicle_control(VIN_DEMO, "honk", "CONFIRMO honk secreto")
    assert result["executed"] is False
    row = audit_store.load_control_audit(VIN_DEMO)[0]
    assert row["outcome"] == "blocked"
    assert "secreto" not in str(row)
