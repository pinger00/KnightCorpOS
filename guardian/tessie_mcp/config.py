from pydantic import SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")
    tessie_token: SecretStr | None = None
    tessie_base_url: str = "https://api.tessie.com"
    tessie_mock: bool = False
    tessie_db_path: str = "./data/tessie_history.sqlite3"
    tessie_credential_path: str = "./data/tessie_token.dpapi"
    mcp_transport: str = "stdio"
    mcp_host: str = "0.0.0.0"
    mcp_port: int = 8000
    control_enabled: bool = False
    allow_unconfirmed_controls: bool = False
    capture_enabled: bool = True
    capture_interval_minutes: int = 360
    web_host: str = "0.0.0.0"
    web_port: int = 8787

    def require_token(self) -> str:
        if self.tessie_mock:
            return "mock-token"
        if not self.tessie_token:
            raise RuntimeError("Falta TESSIE_TOKEN. El token solo debe existir en el entorno del servidor.")
        return self.tessie_token.get_secret_value()
