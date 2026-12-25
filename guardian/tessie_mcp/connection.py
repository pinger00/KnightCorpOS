from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from .client import TessieClient, TessieError
from .config import Settings
from .credentials import CredentialStore


@dataclass(frozen=True)
class ConnectionStatus:
    connected: bool
    mode: str
    source: str

    def public(self) -> dict[str, Any]:
        return {
            "connected": self.connected,
            "mode": self.mode,
            "source": self.source,
        }


class ConnectionManager:
    """Owns the Tessie client without ever exposing its bearer token.

    A token entered in the web app remains in process memory only. Restarting
    Guardián forgets it unless the operator supplied ``TESSIE_TOKEN`` through
    the server environment.
    """

    def __init__(self, settings: Settings, credential_store: CredentialStore | None = None):
        self.settings = settings
        self.credentials = credential_store or CredentialStore(settings.tessie_credential_path)
        self._client: TessieClient | None = None
        self._mode = "disconnected"
        self._source = "none"
        self.reset()

    @property
    def client(self) -> TessieClient:
        if self._client is None:
            raise TessieError("Guardián no está conectado a Tessie.")
        return self._client

    @property
    def status(self) -> ConnectionStatus:
        return ConnectionStatus(self._client is not None, self._mode, self._source)

    def reset(self) -> None:
        stored_token = self.credentials.load()
        if self.settings.tessie_token:
            self._client = TessieClient(
                self.settings.tessie_base_url,
                self.settings.tessie_token.get_secret_value(),
                False,
            )
            self._mode = "real"
            self._source = "environment"
        elif stored_token:
            self._client = TessieClient(self.settings.tessie_base_url, stored_token, False)
            self._mode = "real"
            self._source = "windows_encrypted_file"
        elif self.settings.tessie_mock:
            self._client = TessieClient(self.settings.tessie_base_url, "mock-token", True)
            self._mode = "demo"
            self._source = "simulator"
        else:
            self._client = None
            self._mode = "disconnected"
            self._source = "none"

    async def connect(self, token: str, remember: bool = False) -> dict[str, Any]:
        clean = token.strip().replace("\u200b", "").replace("\ufeff", "")
        if clean.lower().startswith("bearer "):
            clean = clean[7:].strip()
        if len(clean) >= 2 and clean[0] == clean[-1] and clean[0] in {"'", '"'}:
            clean = clean[1:-1].strip()
        # Tessie does not document a fixed token length. Remove accidental
        # clipboard whitespace and let Tessie perform the authoritative check.
        clean = "".join(clean.split())
        if not clean:
            raise TessieError(
                "Pega primero el token de acceso de Tessie.",
                code="token_format",
                status_code=400,
            )

        candidate = TessieClient(self.settings.tessie_base_url, clean, False)
        vehicles = await candidate.vehicles()
        results = vehicles.get("results") if isinstance(vehicles, dict) else None
        if not isinstance(results, list):
            raise TessieError(
                "Tessie respondió, pero no devolvió una lista de vehículos válida.",
                code="vehicles_invalid_response",
                status_code=502,
                retryable=True,
            )

        persisted = self.credentials.save(clean) if remember else False
        if not remember:
            self.credentials.delete()
        self._client = candidate
        self._mode = "real"
        self._source = "windows_encrypted_file" if persisted else "session"
        return vehicles

    def disconnect(self) -> None:
        # An explicit disconnect must not silently reconnect with an environment
        # token. Demo mode remains useful and cannot touch a real vehicle.
        self.credentials.delete()
        if self.settings.tessie_mock:
            self._client = TessieClient(self.settings.tessie_base_url, "mock-token", True)
            self._mode = "demo"
            self._source = "simulator"
        else:
            self._client = None
            self._mode = "disconnected"
            self._source = "none"
