from __future__ import annotations

import asyncio
import hmac
import os
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

import uvicorn
from starlette.applications import Starlette
from starlette.requests import Request
from starlette.responses import FileResponse, JSONResponse, Response
from starlette.routing import Route

from .capabilities import COMMANDS, inventory, vehicle_capability_profile
from .alert_evidence import attach as attach_evidence
from .alerts import analyze_alerts
from .alert_dictionary import enrich_alert_groups
from .battery_health import build_local_health_trend, normalize_battery_health
from .capture import CaptureScheduler
from .idioma import ingles
from .charging import build_charging_analysis
from .client import TessieError
from .config import Settings
from .connection import ConnectionManager
from .diagnostics import diagnose, safe_to_drive
from .reports import build_vehicle_report
from .storage import HistoryStore
from .standby import build_standby_analysis
from .subsystems import build_subsystems
from .trends import build_trends

settings = Settings()
connections = ConnectionManager(settings)
store = HistoryStore(settings.tessie_db_path)
scheduler = CaptureScheduler(connections, store, settings.capture_interval_minutes)

ROOT = Path(__file__).resolve().parents[1]
STATIC = Path(__file__).resolve().parent / "static"
PID_FILE = ROOT / "work" / "guardian-web.pid"
VIN_DEMO = "5YJSA1CN0DFP00001"
DIAGNOSTIC_RANK = {"verde": 0, "ámbar": 1, "rojo": 2}


def error(
    message: str,
    status: int = 400,
    *,
    code: str | None = None,
    retryable: bool = False,
) -> JSONResponse:
    payload: dict[str, Any] = {"ok": False, "error": message}
    if code:
        payload["error_code"] = code
    if retryable:
        payload["retryable"] = True
    return JSONResponse(payload, status_code=status, headers={"Cache-Control": "no-store"})


def _public_vehicle(item: dict[str, Any]) -> dict[str, Any]:
    last = item.get("last_state") if isinstance(item.get("last_state"), dict) else item
    return {
        "vin": item.get("vin") or last.get("vin"),
        "display_name": last.get("display_name") or item.get("display_name") or "Tesla",
        "state": last.get("state"),
        "is_active": item.get("is_active", True),
        "car_type": (last.get("vehicle_config") or {}).get("car_type"),
        "trim": (last.get("vehicle_config") or {}).get("trim_badging"),
    }


def _public_vehicles(payload: Any) -> dict[str, Any]:
    rows = payload.get("results", []) if isinstance(payload, dict) else []
    return {"results": [_public_vehicle(row) for row in rows if isinstance(row, dict)]}


def _diagnostic_evolution(history: list[dict[str, Any]], current: dict[str, Any]) -> dict[str, Any]:
    prior_rows = [
        row for row in history
        if row.get("source") == "diagnostic" and isinstance(row.get("payload"), dict)
    ]
    current_level = str(current.get("nivel_global") or "verde")
    current_rules = {str(item.get("regla")) for item in current.get("hallazgos", []) if item.get("regla")}
    if not prior_rows:
        return {
            "available": False,
            "current_level": current_level,
            "previous_level": None,
            "worsened": False,
            "improved": False,
            "new_rules": sorted(current_rules),
            "cleared_rules": [],
        }
    previous_row = prior_rows[-1]
    previous = previous_row["payload"]
    previous_level = str(previous.get("nivel_global") or "verde")
    previous_rules = {str(item.get("regla")) for item in previous.get("hallazgos", []) if item.get("regla")}
    return {
        "available": True,
        "previous_at": previous_row.get("captured_at"),
        "current_level": current_level,
        "previous_level": previous_level,
        "worsened": DIAGNOSTIC_RANK.get(current_level, 0) > DIAGNOSTIC_RANK.get(previous_level, 0),
        "improved": DIAGNOSTIC_RANK.get(current_level, 0) < DIAGNOSTIC_RANK.get(previous_level, 0),
        "new_rules": sorted(current_rules - previous_rules),
        "cleared_rules": sorted(previous_rules - current_rules),
    }


async def homepage(_: Request) -> Response:
    if ingles():   # la misma página, con la tabla de static/idioma-en.js
        pagina = (STATIC / "index.html").read_text(encoding="utf-8")
        pagina = pagina.replace('<html lang="es">', '<html lang="en">', 1).replace("</title>", '</title>\n  <script src="/static/idioma-en.js"></script>', 1)
        return Response(pagina, media_type="text/html", headers={"Cache-Control": "no-store"})
    return FileResponse(STATIC / "index.html", media_type="text/html", headers={"Cache-Control": "no-store"})


async def asset(request: Request) -> Response:
    name = request.path_params["name"]
    allowed = {
        "guardian.css": "text/css; charset=utf-8",
        "guardian-additions.css": "text/css; charset=utf-8",
        "guardian.js": "text/javascript; charset=utf-8",
        "idioma-en.js": "text/javascript; charset=utf-8",
        "manifest.webmanifest": "application/manifest+json",
    }
    if name not in allowed:
        return error("Recurso no encontrado", 404)
    return FileResponse(STATIC / name, media_type=allowed[name], headers={"Cache-Control": "no-store"})


async def health(_: Request) -> JSONResponse:
    return JSONResponse({
        "ok": True,
        "app": "Guardián",
        **connections.status.public(),
        "controls": settings.control_enabled,
        "allow_unconfirmed_controls": settings.allow_unconfirmed_controls,
        "capture": {**scheduler.status(), "enabled": settings.capture_enabled},
        "token_storage": "memory" if connections.status.source == "session" else connections.status.source,
        "persistent_connection_supported": connections.credentials.supported,
    }, headers={"Cache-Control": "no-store"})


async def shutdown(request: Request) -> JSONResponse:
    """Allow the local launcher to stop this exact web server gracefully."""
    client_host = request.client.host if request.client else None
    if client_host not in {"127.0.0.1", "::1"}:
        return error("El cierre solo se permite desde este mismo PC.", 403)
    server = getattr(request.app.state, "uvicorn_server", None)
    if server is None:
        return error("El servidor no está listo para cerrarse.", 503)
    server.should_exit = True
    return JSONResponse({"ok": True, "message": "Guardián se está cerrando."}, headers={"Cache-Control": "no-store"})


async def connection(request: Request) -> JSONResponse:
    if request.method == "GET":
        return await health(request)
    if request.method == "DELETE":
        connections.disconnect()
        return JSONResponse({"ok": True, **connections.status.public()}, headers={"Cache-Control": "no-store"})
    try:
        body = await request.json()
    except Exception:
        return error("La solicitud de conexión no es válida.")
    token = str(body.get("token") or "")
    try:
        vehicles_payload = await connections.connect(token, remember=bool(body.get("remember", False)))
    except TessieError as exc:
        return error(
            str(exc),
            exc.status_code,
            code=exc.code,
            retryable=exc.retryable,
        )
    except Exception:
        return error(
            "Guardián encontró un error interno al validar la conexión. El token no se ha guardado.",
            500,
            code="connection_internal",
        )
    return JSONResponse({
        "ok": True,
        **connections.status.public(),
        "vehicles": _public_vehicles(vehicles_payload)["results"],
        "token_storage": "windows_encrypted_file" if connections.status.source == "windows_encrypted_file" else "memory",
    }, headers={"Cache-Control": "no-store"})


async def capabilities(_: Request) -> JSONResponse:
    return JSONResponse({"ok": True, **inventory()})


async def vehicles(_: Request) -> JSONResponse:
    try:
        return JSONResponse(_public_vehicles(await connections.client.vehicles()), headers={"Cache-Control": "no-store"})
    except TessieError as exc:
        return error(str(exc), 502)


async def _overview(vin: str) -> dict[str, Any]:
    state = await connections.client.state(vin)
    now = int(time.time())
    battery_result, alerts_result, telemetry_result, battery_health_result, idles_result, charges_result, drives_result = await asyncio.gather(
        connections.client.battery(vin),
        connections.client.alerts(vin),
        connections.client.telemetry_config(vin),
        connections.client.battery_health_summary(),
        connections.client.idles(vin, now - 90 * 86400, now, 200),
        connections.client.charges(vin, now - 90 * 86400, now, 200),
        connections.client.drives(vin, now - 90 * 86400, now, 500),
        return_exceptions=True,
    )
    unavailable: list[str] = []
    if isinstance(battery_result, Exception):
        battery: dict[str, Any] = {}
        unavailable.append("battery")
    else:
        battery = battery_result
    remote_alerts_available = not isinstance(alerts_result, Exception)
    if isinstance(alerts_result, Exception):
        remote_alerts: dict[str, Any] = {"results": []}
        unavailable.append("firmware_alerts")
    else:
        remote_alerts = alerts_result
        store.save_alert_events(vin, remote_alerts, now)
    if isinstance(telemetry_result, Exception):
        telemetry: dict[str, Any] | None = None
        unavailable.append("fleet_telemetry_config")
    else:
        telemetry = telemetry_result
    if isinstance(battery_health_result, Exception):
        battery_health = normalize_battery_health({}, vin)
        unavailable.append("battery_health")
    else:
        battery_health = normalize_battery_health(battery_health_result, vin)
        if not battery_health["available"]:
            unavailable.append("battery_health")
    if isinstance(idles_result, Exception):
        standby = build_standby_analysis({})
        unavailable.append("idles")
    else:
        standby = build_standby_analysis(idles_result)
    if isinstance(charges_result, Exception):
        charge_analysis = build_charging_analysis({})
        unavailable.append("charges")
    else:
        charge_analysis = build_charging_analysis(charges_result)

    store.save(vin, "state", state)
    if battery:
        store.save(vin, "battery", battery)
    if battery_health["available"]:
        store.save(vin, "battery_health", battery_health)
    local_history = store.load(vin)
    stored_alerts = store.load_alert_events(vin)
    alerts = stored_alerts if stored_alerts["results"] else remote_alerts
    battery_health["trend"] = build_local_health_trend(local_history)
    alert_analysis = analyze_alerts(
        alerts,
        resolutions=store.load_alert_resolutions(vin),
        context_samples=local_history,
    )
    enrich_alert_groups(alert_analysis.get("groups", []))
    # The evidence around each technical alert (company, the car afterwards, recurrence).
    attach_evidence(alert_analysis, alerts,
                    None if isinstance(drives_result, Exception) else drives_result,
                    None if isinstance(charges_result, Exception) else charges_result, now)
    report = diagnose(state, battery, alerts, local_history, alert_analysis, standby, charge_analysis, battery_health)
    diagnostic_evolution = _diagnostic_evolution(local_history, report)
    store.save(vin, "diagnostic", report, now)
    subsystem_report = build_subsystems(state, battery, alert_analysis, report["hallazgos"], battery_health)
    return {
        "ok": True,
        "observed_at": now,
        "state": state,
        "battery": battery,
        "battery_health": battery_health,
        "alerts": alerts,
        "alert_history": {
            "stored_records": len(stored_alerts["results"]),
            "remote_records": len(remote_alerts.get("results", [])),
            "remote_available": remote_alerts_available,
            "source": "local_history" if stored_alerts["results"] else "remote_response",
            "deduplicated": True,
        },
        "alert_analysis": alert_analysis,
        "standby": standby,
        "charge_analysis": charge_analysis,
        "diagnostic": report,
        "diagnostic_evolution": diagnostic_evolution,
        "subsystems": subsystem_report,
        "control_audit": store.load_control_audit(vin, 30),
        "safe_to_drive": safe_to_drive(report, state),
        "capability_profile": vehicle_capability_profile(state, telemetry),
        "unavailable": unavailable,
        "connection": connections.status.public(),
    }


async def overview(request: Request) -> JSONResponse:
    try:
        return JSONResponse(await _overview(request.path_params["vin"]), headers={"Cache-Control": "no-store"})
    except TessieError as exc:
        return error(str(exc), 502)


async def vehicle_capabilities(request: Request) -> JSONResponse:
    try:
        vin = request.path_params["vin"]
        state, telemetry_result = await asyncio.gather(
            connections.client.state(vin),
            connections.client.telemetry_config(vin),
            return_exceptions=True,
        )
        if isinstance(state, Exception):
            raise state
        telemetry = None if isinstance(telemetry_result, Exception) else telemetry_result
        return JSONResponse({"ok": True, "profile": vehicle_capability_profile(state, telemetry)}, headers={"Cache-Control": "no-store"})
    except TessieError as exc:
        return error(str(exc), 502)


async def trends(request: Request) -> JSONResponse:
    vin = request.path_params["vin"]
    try:
        days = max(7, min(int(request.query_params.get("days", "90")), 365))
    except ValueError:
        days = 90
    end = int(time.time())
    start = end - days * 86400
    interval = max(3600, (days * 86400) // 180)
    results = await asyncio.gather(
        connections.client.history(vin, start, end, interval),
        connections.client.drives(vin, start, end, 200),
        connections.client.charges(vin, start, end, 200),
        connections.client.idles(vin, start, end, 200),
        return_exceptions=True,
    )
    names = ("states", "drives", "charges", "idles")
    payloads: list[dict[str, Any]] = []
    unavailable: list[str] = []
    for name, result in zip(names, results):
        if isinstance(result, Exception):
            payloads.append({"results": []})
            unavailable.append(name)
        else:
            payloads.append(result)
    return JSONResponse({
        "ok": True,
        "days": days,
        "trends": build_trends(*payloads),
        "unavailable": unavailable,
    }, headers={"Cache-Control": "no-store"})


async def report_pdf(request: Request) -> Response:
    vin = request.path_params["vin"]
    end = int(time.time())
    # 90 days of states, as the web: a whole year times out at Tessie.
    start = end - 90 * 86400
    interval = max(3600, (90 * 86400) // 180)
    try:
        overview_data = await _overview(vin)
        results = await asyncio.gather(
            connections.client.history(vin, start, end, interval),
            connections.client.drives(vin, start, end, 200),
            connections.client.charges(vin, start, end, 200),
            connections.client.idles(vin, start, end, 200),
            return_exceptions=True,
        )
        payloads = [result if not isinstance(result, Exception) else {"results": []} for result in results]
        report = build_vehicle_report(overview_data, build_trends(*payloads), generated_at=end)
        safe_name = "".join(character for character in str(overview_data.get("state", {}).get("display_name") or "tesla") if character.isalnum() or character in "-_") or "tesla"
        return Response(
            report,
            media_type="application/pdf",
            headers={
                "Cache-Control": "no-store",
                "Content-Disposition": f'attachment; filename="guardian-{safe_name}-{time.strftime("%Y%m%d")}.pdf"',
            },
        )
    except TessieError as exc:
        return error(str(exc), 502)
    except Exception:
        return error("No se pudo construir el informe diagnóstico.", 500)


async def advanced(request: Request) -> JSONResponse:
    vin, kind = request.path_params["vin"], request.path_params["kind"]
    start = request.query_params.get("from")
    end = request.query_params.get("to")
    start_i, end_i = int(start) if start else None, int(end) if end else None
    try:
        calls = {
            "state": lambda: connections.client.state(vin),
            "drives": lambda: connections.client.drives(vin, start_i, end_i),
            "charges": lambda: connections.client.charges(vin, start_i, end_i),
            "idles": lambda: connections.client.idles(vin, start_i, end_i),
            "history": lambda: connections.client.history(vin, start_i, end_i),
            "alerts": lambda: connections.client.alerts(vin),
            "consumption": lambda: connections.client.consumption(vin),
            "battery_health": lambda: connections.client.battery_health(vin, start_i, end_i),
            "local_history": lambda: _local_history(vin),
        }
        if kind not in calls:
            return error("Lectura no admitida", 404)
        result = calls[kind]()
        if asyncio.iscoroutine(result):
            result = await result
        return JSONResponse({"ok": True, "result": result}, headers={"Cache-Control": "no-store"})
    except TessieError as exc:
        return error(str(exc), 502)


async def control(request: Request) -> JSONResponse:
    try:
        body = await request.json()
    except Exception:
        return error("La solicitud de control no es válida.")
    vin = str(body.get("vin", ""))
    action = str(body.get("action", ""))
    confirmation = str(body.get("confirmation", ""))
    supplied = body.get("params") or {}
    audit_interface = "web_demo" if connections.status.mode == "demo" else "web"

    def audit(outcome: str, detail: str) -> None:
        store.save_control_audit(vin, action, supplied, audit_interface, outcome, detail)

    if not settings.control_enabled:
        audit("blocked", "Controles desactivados en el servidor")
        return error("Los controles reales están desactivados en el servidor", 403)
    if action not in COMMANDS:
        audit("blocked", "Acción fuera del inventario verificado")
        return error("Acción no admitida")

    try:
        profile = vehicle_capability_profile(await connections.client.state(vin))
    except TessieError as exc:
        audit("upstream_error", "No se pudo verificar el perfil del vehículo")
        return error(str(exc), 502)
    capability = next((item for item in profile["controls"] if item["action"] == action), None)
    if not capability or capability["compatibility"] == "unsupported":
        audit("blocked", "Función incompatible con el vehículo")
        return error("Esta función está marcada como incompatible con el vehículo y no se ejecutará.", 409)
    unconfirmed = capability["compatibility"] == "indeterminate"
    if unconfirmed and not settings.allow_unconfirmed_controls:
        audit("blocked", "Prueba manual no habilitada")
        return error("Esta función no está confirmada y las pruebas manuales están desactivadas.", 409)
    expected = f"{'ASUMO EL RIESGO' if unconfirmed else 'CONFIRMO'} {action} {vin}"
    if confirmation != expected:
        audit("rejected", "Confirmación literal incorrecta")
        return error(f"Confirmación incorrecta. Escribe exactamente: {expected}", 403)

    spec = COMMANDS[action]
    params = {key: value for key, value in supplied.items() if key in spec.allowed}
    missing = [key for key in spec.required if key not in params]
    if missing:
        audit("rejected", f"Faltan parámetros: {', '.join(missing)}")
        return error(f"Faltan parámetros obligatorios: {', '.join(missing)}")
    try:
        result = await (connections.client.wake(vin) if spec.route_kind == "wake" else connections.client.command(vin, spec.endpoint, params))
        success_detail = "Orden ejecutada solo en el simulador" if audit_interface == "web_demo" else "Orden aceptada por Tessie"
        store.save_control_audit(vin, action, params, audit_interface, "executed", success_detail)
        return JSONResponse({"ok": True, "action": action, "result": result}, headers={"Cache-Control": "no-store"})
    except TessieError as exc:
        store.save_control_audit(vin, action, params, audit_interface, "upstream_error", "Tessie no aceptó o no pudo procesar la orden")
        return error(str(exc), 502)


def _local_history(vin: str) -> dict[str, Any]:
    return {"results": store.load(vin)}


async def alert_resolution(request: Request) -> JSONResponse:
    expected = os.getenv("PREX_GUARDIAN_INTERNAL_TOKEN", "")
    supplied = request.headers.get("X-Prex-Guardian-Key", "")
    if not expected or not hmac.compare_digest(supplied.encode("utf-8"), expected.encode("utf-8")):
        return error("Acceso a resoluciones sólo mediante PREX autenticado.", 403)
    vin = str(request.path_params["vin"])
    code = str(request.path_params["code"])
    if not vin or not code:
        return error("VIN o código de alerta no válido.")
    if request.method == "GET":
        saved = store.load_alert_resolutions(vin).get(code)
        return JSONResponse({"ok": True, "code": code, "resolved": bool(saved), **(saved or {})}, headers={"Cache-Control": "no-store"})
    if request.method == "DELETE":
        store.reopen_alert(vin, code)
        return JSONResponse({"ok": True, "code": code, "resolved": False}, headers={"Cache-Control": "no-store"})
    try:
        body = await request.json()
    except Exception:
        return error("La nota de resolución no es válida.")
    if not isinstance(body, dict):
        return error("La resolución debe ser un objeto JSON.")
    note = str(body.get("note") or "").strip()
    resolved_at = body.get("resolved_at")
    if resolved_at is not None:
        if (isinstance(resolved_at, bool) or not isinstance(resolved_at, (int, float))
                or not 0 < resolved_at <= time.time()):
            return error("La fecha de resolución debe ser pasada y válida.")
        resolved_at = int(resolved_at)
    saved = (store.resolve_alert(vin, code, note, resolved_at=resolved_at) if resolved_at is not None
             else store.resolve_alert(vin, code, note))
    return JSONResponse({"ok": True, "resolved": True, **saved}, headers={"Cache-Control": "no-store"})


routes = [
    Route("/", homepage),
    Route("/static/{name}", asset),
    Route("/api/health", health),
    Route("/api/shutdown", shutdown, methods=["POST"]),
    Route("/api/connection", connection, methods=["GET", "POST", "DELETE"]),
    Route("/api/capabilities", capabilities),
    Route("/api/vehicles", vehicles),
    Route("/api/vehicle/{vin}/overview", overview),
    Route("/api/vehicle/{vin}/capabilities", vehicle_capabilities),
    Route("/api/vehicle/{vin}/trends", trends),
    Route("/api/vehicle/{vin}/report.pdf", report_pdf),
    Route("/api/vehicle/{vin}/alerts/{code}/resolution", alert_resolution, methods=["GET", "POST", "DELETE"]),
    Route("/api/vehicle/{vin}/{kind}", advanced),
    Route("/api/control", control, methods=["POST"]),
]


@asynccontextmanager
async def lifespan(_: Starlette):
    task: asyncio.Task | None = None
    if settings.capture_enabled:
        task = asyncio.create_task(scheduler.run(), name="guardian-read-only-capture")
    try:
        yield
    finally:
        if task:
            scheduler.stop()
            await task


app = Starlette(debug=False, routes=routes, lifespan=lifespan)


def main() -> None:
    PID_FILE.parent.mkdir(parents=True, exist_ok=True)
    PID_FILE.write_text(str(os.getpid()), encoding="ascii")
    try:
        config = uvicorn.Config(app, host=settings.web_host, port=settings.web_port, log_level="info")
        server = uvicorn.Server(config)
        app.state.uvicorn_server = server
        server.run()
    finally:
        PID_FILE.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
