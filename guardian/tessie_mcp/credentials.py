from __future__ import annotations

from pathlib import Path

try:  # Windows installer: DPAPI encrypts the token for this computer.
    import pywintypes
    import win32crypt
except ImportError:  # Linux/Docker can still use TESSIE_TOKEN from the environment.
    pywintypes = None
    win32crypt = None


class CredentialStore:
    """Small OS-protected token store; never writes the Tessie token to SQLite."""

    def __init__(self, path: str):
        self.path = Path(path)

    @property
    def supported(self) -> bool:
        return win32crypt is not None

    def save(self, token: str) -> bool:
        if not self.supported:
            return False
        try:
            protected = win32crypt.CryptProtectData(
                token.encode("utf-8"),
                "Guardian Tessie token",
                None,
                None,
                None,
                0x4,  # CRYPTPROTECT_LOCAL_MACHINE: survives app restarts.
            )
        except pywintypes.error:
            return False
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_suffix(self.path.suffix + ".tmp")
        temporary.write_bytes(protected)
        temporary.replace(self.path)
        return True

    def load(self) -> str | None:
        if not self.supported or not self.path.exists():
            return None
        try:
            _, clear = win32crypt.CryptUnprotectData(
                self.path.read_bytes(), None, None, None, 0
            )
            token = clear.decode("utf-8").strip()
            return token or None
        except (OSError, ValueError, pywintypes.error):
            return None

    def delete(self) -> None:
        try:
            self.path.unlink()
        except FileNotFoundError:
            pass
