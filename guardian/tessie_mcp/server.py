from __future__ import annotations
import asyncio
import time
from typing import Any
from mcp.server.fastmcp import FastMCP
from .alerts import analyze_alerts
from .alert_dictionary import enrich_alert_groups
from .battery_health import build_local_health_trend, normalize_battery_health
from .charging import build_charging_analysis
from .capabilities import COMMANDS, inventory as capability_inventory
from .client import TessieClient, TessieError
from .config import Settings
from .diagnostics import diagnose, safe_to_drive as evaluate_safe_to_drive
from .storage import HistoryStore
from .standby import build_standby_analysis
from .subsystems import build_subsystems

settings = Settings()
mcp = FastMCP("Tessie Model S 2013 Diagnostics", host=settings.mcp_host, port=settings.mcp_port)
client = TessieClient(settings.tessie_base_url, settings.require_token(), settings.tessie_mock)
store = HistoryStore(settings.tessie_db_path)


async def _optional_battery_health(vin: str) -> dict[str, Any]:
    try:
        payload = await client.battery_health_summary()
    except TessieError:
        payload = {}
    return normalize_battery_health(payload, vin)


async def _optional_standby(vin: str, days: int = 90) -> dict[str, Any]:
    end = int(time.time())
    try:
        payload = await client.idles(vin, end - days * 86400, end, 200)
    except TessieError:
        payload = {}
    return build_standby_analysis(payload)


async def _optional_charging(vin: str, days: int = 90) -> dict[str, Any]:
    end = int(time.time())
    try:
        payload = await client.charges(vin, end - days * 86400, end, 200)
    except TessieError:
        payload = {}
    return build_charging_analysis(payload)


async def _alerts_with_history(vin: str) -> tuple[dict[str, Any], dict[str, Any]]:
    remote_available = True
    try:
        remote = await client.alerts(vin)
    except TessieError:
        remote_available = False
        remote = {"results": []}
    if remote_available:
        store.save_alert_events(vin, remote)
    stored = store.load_alert_events(vin)
    payload = stored if stored["results"] else remote
    return payload, {
        "stored_records": len(stored["results"]),
        "remote_records": len(remote.get("results", [])),
        "remote_available": remote_available,
        "source": "local_history" if stored["results"] else "remote_response",
        "deduplicated": True,
    }


@mcp.tool()
def inventory() -> dict:
    """Inventario documentado, separación de lectura/control y límites del vehículo legado."""
    result = capability_inventory()
    result["mcp_tools"] = ["vehicles", "vehicle_state", "battery", "trips", "charges", "idles", "remote_history", "firmware_alerts", "battery_health", "consumption", "diagnostic", "safe_to_drive", "vehicle_control"]
    return result


@mcp.tool()
async def vehicles() -> dict:
    """Lista los vehículos y su último estado conocido."""
    return await client.vehicles()


@mcp.tool()
async def vehicle_state(vin: str, live: bool = False, save_snapshot: bool = True) -> dict:
    """Estado completo. live=true solicita lectura en tiempo real para Model S/X legado y puede despertar el coche."""
    data = await client.state(vin, live)
    if save_snapshot: store.save(vin, "state", data)
    return data


@mcp.tool()
async def battery(vin: str, save_snapshot: bool = True) -> dict:
    """Estado de batería documentado por Tessie; no presupone señales de 12 V."""
    data = await client.battery(vin)
    if save_snapshot: store.save(vin, "battery", data)
    return data


@mcp.tool()
async def trips(vin: str, from_timestamp: int | None = None, to_timestamp: int | None = None, limit: int = 50) -> dict:
    """Viajes registrados; timestamps Unix. Máximo local prudente: 200."""
    return await client.drives(vin, from_timestamp, to_timestamp, min(max(limit,1),200))


@mcp.tool()
async def charges(vin: str, from_timestamp: int | None = None, to_timestamp: int | None = None, limit: int = 50) -> dict:
    """Sesiones de carga registradas; timestamps Unix."""
    return await client.charges(vin, from_timestamp, to_timestamp, min(max(limit,1),200))


@mcp.tool()
async def idles(vin: str, from_timestamp: int | None = None, to_timestamp: int | None = None, limit: int = 100) -> dict:
    """Periodos de inactividad registrados por Tessie para analizar consumo en reposo."""
    return await client.idles(vin, from_timestamp, to_timestamp, min(max(limit, 1), 200))


@mcp.tool()
async def remote_history(vin: str, from_timestamp: int | None = None, to_timestamp: int | None = None, interval_seconds: int | None = None) -> dict:
    """Estados históricos remotos de Tessie, sin condensar."""
    return await client.history(vin, from_timestamp, to_timestamp, interval_seconds)


@mcp.tool()
async def firmware_alerts(vin: str) -> dict:
    """Alertas generadas por firmware; un código aislado no constituye diagnóstico."""
    return await client.alerts(vin)


@mcp.tool()
async def battery_health(vin: str, from_timestamp: int | None = None, to_timestamp: int | None = None) -> dict:
    """Mediciones de salud/capacidad calculadas por Tessie."""
    return await client.battery_health(vin, from_timestamp, to_timestamp)


@mcp.tool()
async def consumption(vin: str) -> dict:
    """Consumo desde la última carga según Tessie."""
    return await client.consumption(vin)


@mcp.tool()
async def diagnostic(vin: str, live: bool = False) -> dict:
    """Reglas y tendencias explicables: separa hechos, inferencias y datos ausentes."""
    state, bat, alerts_bundle, health, standby, charging = await asyncio.gather(
        client.state(vin, live), client.battery(vin), _alerts_with_history(vin), _optional_battery_health(vin), _optional_standby(vin), _optional_charging(vin)
    )
    alerts, alert_history = alerts_bundle
    store.save(vin,"state",state); store.save(vin,"battery",bat)
    if health["available"]: store.save(vin, "battery_health", health)
    history = store.load(vin)
    health["trend"] = build_local_health_trend(history)
    alert_analysis = analyze_alerts(
        alerts,
        resolutions=store.load_alert_resolutions(vin),
        context_samples=history,
    )
    enrich_alert_groups(alert_analysis.get("groups", []))
    report = diagnose(state, bat, alerts, history, alert_analysis, standby, charging)
    return {
        **report,
        "alertas": alert_analysis,
        "historial_alertas": alert_history,
        "salud_bateria": health,
        "reposo": standby,
        "carga": charging,
        "subsistemas": build_subsystems(state, bat, alert_analysis, report["hallazgos"], health),
    }


@mcp.tool()
async def safe_to_drive(vin: str, live: bool = False) -> dict:
    """Cribado remoto conservador; jamás equivale a una certificación de seguridad."""
    state, bat, alerts_bundle, health, standby, charging = await asyncio.gather(
        client.state(vin, live), client.battery(vin), _alerts_with_history(vin), _optional_battery_health(vin), _optional_standby(vin), _optional_charging(vin)
    )
    alerts, alert_history = alerts_bundle
    store.save(vin, "state", state); store.save(vin, "battery", bat)
    if health["available"]: store.save(vin, "battery_health", health)
    history = store.load(vin)
    health["trend"] = build_local_health_trend(history)
    alert_analysis = analyze_alerts(
        alerts,
        resolutions=store.load_alert_resolutions(vin),
        context_samples=history,
    )
    enrich_alert_groups(alert_analysis.get("groups", []))
    report = diagnose(state, bat, alerts, history, alert_analysis, standby, charging)
    report["alertas"] = alert_analysis
    report["historial_alertas"] = alert_history
    report["salud_bateria"] = health
    report["reposo"] = standby
    report["carga"] = charging
    report["subsistemas"] = build_subsystems(state, bat, alert_analysis, report["hallazgos"], health)
    return {"evaluación": evaluate_safe_to_drive(report, state), "diagnóstico": report}


@mcp.tool()
async def vehicle_control(vin: str, action: str, confirmation: str, params: dict[str, Any] | None = None) -> dict:
    """Control oficial separado. Las funciones no confirmadas requieren ASUMO EL RIESGO <acción> <VIN>. Consulta inventory antes de usarlo."""
    supplied = params or {}
    audit_interface = "mcp_demo" if settings.tessie_mock else "mcp"

    def blocked(reason: str, outcome: str = "blocked") -> dict[str, Any]:
        store.save_control_audit(vin, action, supplied, audit_interface, outcome, reason)
        return {"executed": False, "reason": reason}

    if not settings.control_enabled: return blocked("Controles desactivados. Configure CONTROL_ENABLED=true en el servidor.")
    if action not in COMMANDS: return blocked("Acción no incluida en el inventario oficial verificado.")
    spec = COMMANDS[action]
    if spec.legacy_2013 == "no_aplicable": return blocked("Acción documentada por Tessie, pero no aplicable a un Model S 2013.")
    unconfirmed = spec.legacy_2013 == "verificar"
    if unconfirmed and not settings.allow_unconfirmed_controls: return blocked("Pruebas de compatibilidad no confirmada desactivadas.")
    expected = f"{'ASUMO EL RIESGO' if unconfirmed else 'CONFIRMO'} {action} {vin}"
    if confirmation != expected:
        result = blocked("Confirmación no válida.", "rejected")
        result["required_confirmation"] = expected
        return result
    clean = {key: value for key, value in supplied.items() if key in spec.allowed}
    missing = [key for key in spec.required if key not in clean]
    if missing: return blocked(f"Faltan parámetros obligatorios: {', '.join(missing)}", "rejected")
    try:
        result = await (client.wake(vin) if spec.route_kind == "wake" else client.command(vin, spec.endpoint, clean))
    except TessieError:
        store.save_control_audit(vin, action, clean, audit_interface, "upstream_error", "Tessie no aceptó o no pudo procesar la orden")
        raise
    success_detail = "Orden ejecutada solo en el simulador" if audit_interface == "mcp_demo" else "Orden aceptada por Tessie"
    store.save_control_audit(vin, action, clean, audit_interface, "executed", success_detail)
    return {"executed":True,"action":action,"result":result}


def main():
    transport = settings.mcp_transport
    mcp.run(transport="streamable-http" if transport in {"http","streamable-http"} else "stdio")


if __name__ == "__main__": main()
