import io
import time

from pypdf import PdfReader
import pytest
from starlette.requests import Request
from starlette.testclient import TestClient

from tessie_mcp.client import TessieError
from tessie_mcp.storage import HistoryStore
from tessie_mcp import webapp
from tessie_mcp.reports import _current_range_km_text, _odometer_km_text
from tessie_mcp.webapp import VIN_DEMO, app, _diagnostic_evolution


client = TestClient(app)


def test_report_odometer_is_always_miles_in_the_state_api():
    """The state API gives miles even when the car shows km (the reference car: 181,568.78 here and
    292,205.9 km in Tessie's km drives). The screen unit must not be read as the data unit."""
    for gui in ("mi/hr", "km/hr", None):
        state = {"vehicle_state": {"odometer": 181568.784287}, "gui_settings": {"gui_distance_units": gui}}
        assert _odometer_km_text(state) == "292.207 km"


def test_report_current_range_is_always_miles_in_the_state_api():
    for gui in ("mi/hr", "km/hr", None):
        state = {"charge_state": {"battery_range": 210.72}, "gui_settings": {"gui_distance_units": gui}}
        assert _current_range_km_text(state) == "339,1 km"     # 79 % of 429 km


def _shutdown_request(client_host: str) -> Request:
    return Request({
        "type": "http",
        "method": "POST",
        "path": "/api/shutdown",
        "headers": [],
        "client": (client_host, 0),
        "app": app,
    })


@pytest.mark.asyncio
async def test_shutdown_is_local_only_and_stops_the_running_server():
    class Server:
        should_exit = False

    server = Server()
    app.state.uvicorn_server = server
    try:
        refused = await webapp.shutdown(_shutdown_request("100.64.0.10"))
        assert refused.status_code == 403
        accepted = await webapp.shutdown(_shutdown_request("127.0.0.1"))
        assert accepted.status_code == 200
        assert server.should_exit is True
    finally:
        del app.state.uvicorn_server


def test_webapp_health_and_catalog():
    health = client.get("/api/health")
    assert health.status_code == 200
    assert health.json()["mode"] == "demo"
    capabilities = client.get("/api/capabilities").json()
    assert capabilities["counts"]["controls"] == 58


def test_diagnostic_evolution_exposes_worsening_and_new_rules():
    history = [{
        "captured_at": 100,
        "source": "diagnostic",
        "payload": {"nivel_global": "verde", "hallazgos": [{"regla": "firmware_alerts"}]},
    }]
    current = {"nivel_global": "ámbar", "hallazgos": [
        {"regla": "firmware_alerts"}, {"regla": "range_trend"},
    ]}
    result = _diagnostic_evolution(history, current)
    assert result["worsened"] is True
    assert result["new_rules"] == ["range_trend"]
    assert result["cleared_rules"] == []


def test_webapp_demo_overview_uses_shared_diagnostics():
    response = client.get(f"/api/vehicle/{VIN_DEMO}/overview")
    assert response.status_code == 200
    body = response.json()
    assert body["ok"] is True
    assert isinstance(body["observed_at"], int)
    assert "worsened" in body["diagnostic_evolution"]
    assert "alert_analysis" in body
    assert body["alert_history"]["deduplicated"] is True
    assert body["alert_history"]["stored_records"] == len(body["alerts"]["results"])
    assert body["alert_history"]["stored_records"] > 0
    assert body["battery_health"]["latest"]["health_percent"] == 81.8
    assert body["charge_analysis"]["sessions"] == 6
    assert body["subsystems"]["summary"]["total"] >= 10
    subsystem_ids = {item["id"] for item in body["subsystems"]["systems"]}
    assert {"hv_battery", "charging", "low_voltage", "brakes_steering"} <= subsystem_ids
    assert body["diagnostic"]["nivel_global"] in {"verde", "ámbar", "rojo"}
    assert "recomendación" in body["safe_to_drive"]


def test_overview_uses_durable_local_alert_history_when_tessie_alerts_fail(monkeypatch, tmp_path):
    fallback_store = HistoryStore(str(tmp_path / "fallback.sqlite3"))
    fallback_store.save_alert_events(VIN_DEMO, {"results": [{
        "timestamp": int(time.time()) - 60,
        "name": "BMS_local_fallback",
        "description": "Evento conservado localmente",
    }]})

    async def alerts_unavailable(_vin):
        raise TessieError("Alertas temporalmente no disponibles")

    monkeypatch.setattr(webapp, "store", fallback_store)
    monkeypatch.setattr(webapp.connections.client, "alerts", alerts_unavailable)
    body = client.get(f"/api/vehicle/{VIN_DEMO}/overview").json()
    assert body["alert_history"]["remote_available"] is False
    assert body["alert_history"]["source"] == "local_history"
    assert body["alert_analysis"]["records"] == 1
    assert body["alert_analysis"]["groups"][0]["code"] == "BMS_local_fallback"


def test_webapp_controls_are_blocked_when_setting_is_off(monkeypatch, tmp_path):
    audit_store = HistoryStore(str(tmp_path / "audit.sqlite3"))
    monkeypatch.setattr(webapp, "store", audit_store)
    monkeypatch.setattr(webapp.settings, "control_enabled", False)
    response = client.post(
        "/api/control",
        json={
            "vin": VIN_DEMO,
            "action": "lock",
            "confirmation": f"CONFIRMO lock {VIN_DEMO}",
        },
    )
    assert response.status_code == 403
    audit = audit_store.load_control_audit(VIN_DEMO)
    assert audit[0]["outcome"] == "blocked"
    assert "confirmation" not in audit[0]["params"]


def test_webapp_allows_confirmed_horn_with_literal_confirmation(monkeypatch, tmp_path):
    audit_store = HistoryStore(str(tmp_path / "audit.sqlite3"))
    monkeypatch.setattr(webapp, "store", audit_store)
    monkeypatch.setattr(webapp.settings, "control_enabled", True)
    response = client.post(
        "/api/control",
        json={
            "vin": VIN_DEMO,
            "action": "honk",
            "confirmation": f"CONFIRMO honk {VIN_DEMO}",
        },
    )
    assert response.status_code == 200
    assert audit_store.load_control_audit(VIN_DEMO)[0]["outcome"] == "executed"
    assert response.json()["action"] == "honk"


def test_webapp_requires_stronger_phrase_for_unconfirmed_control(monkeypatch, tmp_path):
    monkeypatch.setattr(webapp, "store", HistoryStore(str(tmp_path / "audit.sqlite3")))
    monkeypatch.setattr(webapp.settings, "control_enabled", True)
    monkeypatch.setattr(webapp.settings, "allow_unconfirmed_controls", True)
    weak = client.post(
        "/api/control",
        json={
            "vin": VIN_DEMO,
            "action": "set_cop_temp",
            "params": {"cop_temp": "high"},
            "confirmation": f"CONFIRMO set_cop_temp {VIN_DEMO}",
        },
    )
    assert weak.status_code == 403
    assert "ASUMO EL RIESGO" in weak.json()["error"]

    accepted = client.post(
        "/api/control",
        json={
            "vin": VIN_DEMO,
            "action": "set_cop_temp",
            "params": {"cop_temp": "high"},
            "confirmation": f"ASUMO EL RIESGO set_cop_temp {VIN_DEMO}",
        },
    )
    assert accepted.status_code == 200


def test_alert_resolution_endpoint_keeps_user_note_local(monkeypatch):
    saved = {}

    def resolve(vin, code, note):
        saved.update({"vin": vin, "code": code, "note": note, "resolved_at": 123})
        return dict(saved)

    monkeypatch.setattr(webapp.store, "resolve_alert", resolve)
    monkeypatch.setenv("PREX_GUARDIAN_INTERNAL_TOKEN", "clave-de-prueba")
    url = f"/api/vehicle/{VIN_DEMO}/alerts/BMS_test/resolution"
    # Only PREX, with the internal key, may resolve alerts (added after this test was written).
    assert client.post(url, json={"note": "x"}).status_code == 403
    assert client.post(url, json={"note": "x"}, headers={"X-Prex-Guardian-Key": "otra"}).status_code == 403
    assert saved == {}
    response = client.post(url, json={"note": "Revisado en taller"}, headers={"X-Prex-Guardian-Key": "clave-de-prueba"})
    assert response.status_code == 200
    assert response.json()["resolved"] is True
    assert saved["note"] == "Revisado en taller"


def test_webapp_assets_are_served():
    assert client.get("/").status_code == 200
    assert "connect-button" in client.get("/").text
    assert client.get("/static/guardian.css").headers["content-type"].startswith("text/css")
    assert client.get("/static/guardian.js").headers["content-type"].startswith("text/javascript")


def test_diagnostic_pdf_contains_all_explainable_sections():
    response = client.get(f"/api/vehicle/{VIN_DEMO}/report.pdf")
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("application/pdf")
    assert "attachment" in response.headers["content-disposition"]
    reader = PdfReader(io.BytesIO(response.content))
    assert 2 <= len(reader.pages) <= 5
    text = " ".join("\n".join(page.extract_text() or "" for page in reader.pages).split())
    for part in ("DATOS DE DEMOSTRACIÓN", "Qué se ha comprobado", "Batería", "Consumo en marcha", "Últimas cargas", "Consumo aparcado",
                 "Avisos del coche en el último año", "Cómo se hace este informe", "Sin datos"):
        assert part in text
    assert VIN_DEMO not in text


def test_webapp_demo_profile_and_contextual_trends():
    overview = client.get(f"/api/vehicle/{VIN_DEMO}/overview").json()
    features = {item["id"]: item for item in overview["capability_profile"]["features"]}
    assert features["battery"]["status"] == "confirmed"
    assert features["sentry"]["status"] == "unsupported"

    response = client.get(f"/api/vehicle/{VIN_DEMO}/trends?days=90")
    assert response.status_code == 200
    trends = response.json()["trends"]
    assert trends["coverage"]["range_samples"] == 14
    assert trends["coverage"]["comparable_range_samples"] == 12
    assert trends["efficiency"]["average_wh_per_km"] is not None
    assert trends["standby"]["sessions"] == 7
    assert len(trends["standby"]["anomalies"]) == 1


def test_connection_rejects_invalid_token_without_echoing_it():
    token = "   "
    response = client.post("/api/connection", json={"token": token})
    assert response.status_code == 400
    assert token not in response.text


def test_connection_reports_network_failure_without_blame(monkeypatch):
    async def offline(_token, remember=False):
        raise TessieError(
            "Este servidor local no puede conectar ahora con api.tessie.com. El token no ha sido rechazado.",
            code="tessie_network",
            status_code=503,
            retryable=True,
        )

    monkeypatch.setattr(webapp.connections, "connect", offline)
    response = client.post("/api/connection", json={"token": "x" * 32})

    assert response.status_code == 503
    assert response.json()["error_code"] == "tessie_network"
    assert response.json()["retryable"] is True
