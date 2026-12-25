import httpx
import pytest

from tessie_mcp.client import TessieClient, TessieError
from tessie_mcp.config import Settings
from tessie_mcp.connection import ConnectionManager


@pytest.mark.asyncio
async def test_network_failure_does_not_blame_the_token(monkeypatch):
    async def offline(*args, **kwargs):
        request = httpx.Request("GET", "https://api.tessie.com/vehicles")
        raise httpx.ConnectError("offline", request=request)

    monkeypatch.setattr(httpx.AsyncClient, "request", offline)
    client = TessieClient("https://api.tessie.com", "x" * 32)

    with pytest.raises(TessieError) as caught:
        await client.vehicles()

    assert caught.value.code == "tessie_network"
    assert caught.value.status_code == 503
    assert caught.value.retryable is True
    assert "no ha sido rechazado" in str(caught.value)
    assert "x" * 32 not in str(caught.value)


@pytest.mark.asyncio
async def test_authorization_failure_is_reported_precisely(monkeypatch):
    async def unauthorized(*args, **kwargs):
        return httpx.Response(
            401,
            request=httpx.Request("GET", "https://api.tessie.com/vehicles"),
            json={"error": "unauthorized"},
        )

    monkeypatch.setattr(httpx.AsyncClient, "request", unauthorized)
    client = TessieClient("https://api.tessie.com", "x" * 32)

    with pytest.raises(TessieError) as caught:
        await client.vehicles()

    assert caught.value.code == "tessie_auth"
    assert caught.value.status_code == 401
    assert "icono de Tessie" in str(caught.value)


@pytest.mark.asyncio
async def test_connection_does_not_invent_a_minimum_token_length(monkeypatch):
    seen = {}

    async def vehicles(candidate):
        seen["authorization"] = candidate._headers["Authorization"]
        return {"results": []}

    monkeypatch.setattr(TessieClient, "vehicles", vehicles)
    manager = ConnectionManager(Settings(tessie_mock=True))

    await manager.connect("  short-token\n")

    assert seen["authorization"] == "Bearer short-token"


@pytest.mark.asyncio
async def test_connection_can_be_remembered_and_explicit_disconnect_forgets_it(monkeypatch):
    class FakeCredentials:
        supported = True

        def __init__(self):
            self.token = None

        def load(self):
            return self.token

        def save(self, token):
            self.token = token
            return True

        def delete(self):
            self.token = None

    async def vehicles(candidate):
        return {"results": []}

    monkeypatch.setattr(TessieClient, "vehicles", vehicles)
    credentials = FakeCredentials()
    manager = ConnectionManager(Settings(tessie_mock=True), credentials)
    await manager.connect("persistent-token", remember=True)
    assert credentials.token == "persistent-token"
    assert manager.status.source == "windows_encrypted_file"
    manager.disconnect()
    assert credentials.token is None
    assert manager.status.mode == "demo"


def test_stored_credential_takes_precedence_over_demo_after_restart():
    class FakeCredentials:
        supported = True

        def load(self):
            return "stored-token"

        def delete(self):
            pass

    manager = ConnectionManager(Settings(tessie_mock=True), FakeCredentials())
    assert manager.status.mode == "real"
    assert manager.status.source == "windows_encrypted_file"
    assert manager.client._headers["Authorization"] == "Bearer stored-token"
