import pytest

from tessie_mcp.credentials import CredentialStore


def test_windows_credential_round_trip(tmp_path):
    store = CredentialStore(str(tmp_path / "token.dpapi"))
    if not store.supported:
        pytest.skip("DPAPI solo está disponible en Windows")
    secret = "token-de-prueba-no-real"
    assert store.save(secret) is True
    assert secret.encode("utf-8") not in (tmp_path / "token.dpapi").read_bytes()
    assert store.load() == secret
    store.delete()
    assert store.load() is None
