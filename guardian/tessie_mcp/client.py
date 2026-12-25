from __future__ import annotations
import json
from pathlib import Path
from typing import Any
import httpx


class TessieError(RuntimeError):
    """A safe, user-facing Tessie failure.

    The original HTTP/network exception is deliberately not exposed because
    request details may contain credentials in future integrations.
    """

    def __init__(
        self,
        message: str,
        *,
        code: str = "tessie_error",
        status_code: int = 502,
        retryable: bool = False,
    ):
        super().__init__(message)
        self.code = code
        self.status_code = status_code
        self.retryable = retryable


class TessieClient:
    def __init__(self, base_url: str, token: str, mock: bool = False):
        self.base_url, self.mock = base_url.rstrip("/"), mock
        self._headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}

    async def request(self, method: str, path: str, params: dict[str, Any] | None = None) -> Any:
        params = {k: v for k, v in (params or {}).items() if v is not None}
        if self.mock:
            return self._mock(path, method)
        try:
            async with httpx.AsyncClient(base_url=self.base_url, headers=self._headers, timeout=30) as client:
                response = await client.request(method, path, params=params)
        except httpx.TimeoutException as exc:
            raise TessieError(
                "Tessie no respondió a tiempo. El token no ha sido rechazado; "
                "comprueba la conexión y vuelve a intentarlo.",
                code="tessie_timeout",
                status_code=504,
                retryable=True,
            ) from exc
        except httpx.RequestError as exc:
            raise TessieError(
                "Este servidor local no puede conectar ahora con api.tessie.com. "
                "El token no ha sido rechazado: revisa Internet, firewall o proxy y vuelve a intentarlo.",
                code="tessie_network",
                status_code=503,
                retryable=True,
            ) from exc
        if response.is_error:
            if response.status_code in {401, 403}:
                raise TessieError(
                    f"Tessie rechazó la autorización (HTTP {response.status_code}). "
                    "Copia el token completo con el icono de Tessie y comprueba que siga activo.",
                    code="tessie_auth",
                    status_code=401,
                )
            if response.status_code == 429:
                raise TessieError(
                    "Tessie ha limitado temporalmente las consultas (HTTP 429). Espera un momento y reintenta.",
                    code="tessie_rate_limit",
                    status_code=429,
                    retryable=True,
                )
            raise TessieError(
                f"Tessie respondió HTTP {response.status_code}; el token no se marcará como incorrecto.",
                code="tessie_upstream",
                status_code=502,
                retryable=response.status_code >= 500,
            )
        try:
            return response.json()
        except ValueError as exc:
            raise TessieError(
                "Tessie respondió, pero el contenido no era JSON válido.",
                code="tessie_invalid_response",
                status_code=502,
                retryable=True,
            ) from exc

    def _mock(self, path: str, method: str) -> Any:
        data = json.loads((Path(__file__).parent / "fixtures" / "demo.json").read_text(encoding="utf-8"))
        if method == "POST": return {"result": True, "simulated": True}
        if path == "/vehicles": return {"results": data["vehicles"]}
        if path == "/battery_health": return data["battery_health_summary"]
        suffix = path.split("/")[-1]
        return data.get(suffix, data.get("state", {}))

    async def vehicles(self): return await self.request("GET", "/vehicles")
    async def state(self, vin: str, live: bool = False): return await self.request("GET", f"/{vin}/state", {"use_cache": not live})
    async def battery(self, vin: str): return await self.request("GET", f"/{vin}/battery")
    async def history(self, vin: str, start: int | None, end: int | None, interval: int | None = None):
        return await self.request("GET", f"/{vin}/states", {"from": start, "to": end, "interval": interval, "condense": False, "distance_format": "km", "temperature_format": "c"})
    async def drives(self, vin: str, start: int | None, end: int | None, limit: int = 50):
        return await self.request("GET", f"/{vin}/drives", {"from": start, "to": end, "limit": limit, "distance_format": "km", "temperature_format": "c"})
    async def charges(self, vin: str, start: int | None, end: int | None, limit: int = 50):
        return await self.request("GET", f"/{vin}/charges", {"from": start, "to": end, "limit": limit})
    async def idles(self, vin: str, start: int | None, end: int | None, limit: int = 100):
        return await self.request("GET", f"/{vin}/idles", {"from": start, "to": end, "limit": limit, "distance_format": "km"})
    async def alerts(self, vin: str): return await self.request("GET", f"/{vin}/firmware_alerts")
    async def consumption(self, vin: str): return await self.request("GET", f"/{vin}/consumption_since_charge")
    async def telemetry_config(self, vin: str): return await self.request("GET", f"/{vin}/fleet_telemetry_config")
    async def battery_health(self, vin: str, start: int | None = None, end: int | None = None):
        return await self.request("GET", f"/{vin}/battery_health", {"from": start, "to": end, "distance_format": "km"})
    async def battery_health_summary(self):
        return await self.request("GET", "/battery_health", {"distance_format": "km", "only_active": False})
    async def wake(self, vin: str): return await self.request("POST", f"/{vin}/wake")
    async def command(self, vin: str, command: str, params=None):
        return await self.request("POST", f"/{vin}/command/{command}", params)
