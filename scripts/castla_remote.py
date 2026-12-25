#!/usr/bin/env python3
"""Optional Castla launcher status; never publishes or changes Tailscale routes."""
import argparse
import http.client
import json
import os
import subprocess

PUBLIC_HOST = os.getenv("CASTLA_PUBLIC_HOST", "")   # maquina.env: pc.tu-red.ts.net:10000
PUBLIC_URL = f"https://{PUBLIC_HOST}/?profile=tesla-mcu2"
RELAY_URL = "http://127.0.0.1:19090"
UNIT = "castla-relay.service"


def command(*args):
    try:
        result = subprocess.run(args, capture_output=True, text=True, timeout=0.8)
        return result.stdout.strip() if result.returncode == 0 else None
    except (OSError, subprocess.TimeoutExpired):
        return None


def funnel_configured(config):
    """Only our exact public port and loopback target count as configured."""
    try:
        return (
            config["AllowFunnel"].get(PUBLIC_HOST) is True
            and config["TCP"]["10000"].get("HTTPS") is True
            and config["Web"][PUBLIC_HOST]["Handlers"]["/"].get("Proxy") == RELAY_URL
        )
    except (KeyError, TypeError, AttributeError):
        return False


def protected_phone_ready():
    connection = http.client.HTTPConnection("127.0.0.1", 19090, timeout=0.8)
    try:
        connection.request("GET", "/api/auth/status", headers={"Host": PUBLIC_HOST})
        response = connection.getresponse()
        data = response.read(4097)
        if response.status != 200 or len(data) > 4096:
            return False
        payload = json.loads(data)
        return (isinstance(payload, dict)
                and payload.get("required") is True
                and payload.get("authenticated") is False
                and isinstance(payload.get("authVersion"), int)
                and payload["authVersion"] >= 2)
    except (OSError, ValueError, http.client.HTTPException):
        return False
    finally:
        connection.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--start", action="store_true", help="Start the installed relay service")
    args = parser.parse_args()
    if not PUBLIC_HOST:
        print("Castla / Tesla MCU2: sin configurar (CASTLA_PUBLIC_HOST)")
        return
    print(f"Castla / Tesla MCU2 — URL para guardar: {PUBLIC_URL}", flush=True)
    if args.start:
        command("systemctl", "--user", "start", "--no-block", UNIT)
    state = command("systemctl", "--user", "is-active", UNIT)
    print("  Relay: " + ("activo" if state == "active" else "no confirmado; PREX continúa"))
    raw = command("tailscale", "funnel", "status", "--json")
    try:
        config = json.loads(raw) if raw is not None else None
    except ValueError:
        config = None
    if config is None:
        print("  URL pública: estado de Funnel no comprobado")
    elif not funnel_configured(config):
        print("  URL pública PENDIENTE: Funnel no está configurado para Castla")
    else:
        print("  Funnel configurado; acceso exterior aún requiere comprobación")
    if protected_phone_ready():
        print("  Teléfono: Castla disponible con autenticación obligatoria")
    else:
        print("  Teléfono: Castla protegido no disponible; inicia la versión actual y configura la frase")


if __name__ == "__main__":
    main()
