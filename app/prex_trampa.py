"""Trampa (honeypot) para escáneres.

Nadie legítimo pide /.env, /.git/config, /wp-login.php… en PREX: quien lo hace está barriendo el
servidor.
- Se le sirve un .env falso (valores inventados, que no abren nada) o un 404, sin caché en Cloudflare.
- Su IP queda bloqueada BLOQUEO_S: todo lo que pida después recibe 403, salvo si trae sesión o token
  válidos (las IPs de móvil se comparten por CGNAT; así un bloqueo nunca deja fuera al conductor).
- Nunca se bloquea este PC ni la tailnet (100.64.0.0/10).
- Cada intento queda en server-data/seguridad/trampa.jsonl; las IPs bloqueadas, en bloqueadas.json.
Revisar o desbloquear: tools/trampa.py.
"""
import ipaddress
import json
import logging
import os
import threading
import time
from pathlib import Path

from flask import Response, request

logger = logging.getLogger("app.debug")

DIR = Path(os.getenv("PREX_SEGURIDAD_DIR",
                     str(Path(__file__).resolve().parents[2] / "server-data" / "seguridad")))
BLOQUEO_S = 7 * 24 * 3600

# Prefijos de ruta (en minúsculas) que solo pide un escáner. Ninguna ruta real de PREX empieza así.
TRAMPAS = (
    "/.env", "/.git/", "/.git", "/.svn/", "/.hg/", "/.aws/", "/.ssh/", "/.docker", "/.vscode/", "/.idea/",
    "/wp-login.php", "/wp-admin", "/wp-content", "/wp-includes", "/wp-config", "/xmlrpc.php",
    "/phpmyadmin", "/pma/", "/myadmin", "/adminer", "/phpinfo", "/info.php", "/config.php", "/config.json",
    "/configuration.php", "/server-status", "/actuator", "/.ds_store", "/backup", "/dump.sql", "/database.sql",
    "/db.sql", "/vendor/phpunit", "/cgi-bin/", "/boaform", "/hnap1", "/console", "/owa/", "/autodiscover",
    "/.well-known/security.txt.bak", "/id_rsa", "/credentials", "/secrets",
)

# Valores inventados: ninguno existe ni abre nada. Parecen reales para que el escáner no sospeche.
ENV_FALSO = """APP_ENV=production
APP_DEBUG=false
APP_KEY=base64:Zm9vYmFyYmF6cXV4cXV1eGNvcmdlZ3JhdWx0Z2FycGx5d2Fs
DB_CONNECTION=mysql
DB_HOST=10.0.3.17
DB_PORT=3306
DB_DATABASE=kc_prod
DB_USERNAME=kc_app
DB_PASSWORD=Tr4ckM3-1f-y0u-c4n
REDIS_HOST=10.0.3.21
AWS_ACCESS_KEY_ID=AKIAQX3NNOTREAL7KC2F
AWS_SECRET_ACCESS_KEY=k8Jd0NotRealAtAll/x9QpLw2VbS7mHcRe4TyUoIaZ
STRIPE_SECRET=sk_live_51NotARealKeyKnightCorpHoneypot00000000
"""

_lock = threading.Lock()
_bloqueadas = None   # ip -> hasta (epoch)


def _ruta_bloqueadas():
    return DIR / "bloqueadas.json"


def _cargar():
    global _bloqueadas
    if _bloqueadas is None:
        try:
            _bloqueadas = {k: float(v) for k, v in json.loads(_ruta_bloqueadas().read_text()).items()}
        except (OSError, ValueError, AttributeError):
            _bloqueadas = {}
    return _bloqueadas


def _guardar():
    DIR.mkdir(parents=True, exist_ok=True)
    tmp = _ruta_bloqueadas().with_suffix(".tmp")
    tmp.write_text(json.dumps(_bloqueadas, indent=1, sort_keys=True))
    os.replace(tmp, _ruta_bloqueadas())


def es_trampa(path):
    p = (path or "").lower()
    return any(p == t.rstrip("/") or p.startswith(t if t.endswith("/") else t) for t in TRAMPAS)


def bloqueable(ip):
    """Nunca este PC, la red de casa ni la tailnet."""
    try:
        red = ipaddress.ip_network(ip, strict=False)
    except ValueError:
        return False
    a = red.network_address
    if a.is_loopback or a.is_link_local or a.is_unspecified:
        return False
    if a.version == 4 and (a.is_private or a in ipaddress.ip_network("100.64.0.0/10")):
        return False
    if a.version == 6 and (a.is_private or a in ipaddress.ip_network("fd7a:115c:a1e0::/48")):
        return False
    return True


def bloqueada(ip):
    with _lock:
        hasta = _cargar().get(ip)
        if hasta is None:
            return False
        if hasta < time.time():
            _bloqueadas.pop(ip, None)
            _guardar()
            return False
        return True


def bloquear(ip, segundos=BLOQUEO_S):
    with _lock:
        _cargar()[ip] = time.time() + segundos
        _guardar()


def desbloquear(ip):
    with _lock:
        quitada = _cargar().pop(ip, None) is not None
        if quitada:
            _guardar()
        return quitada


def _anotar(ip, nueva):
    DIR.mkdir(parents=True, exist_ok=True)
    fila = {
        "t": round(time.time(), 1), "ip": ip, "metodo": request.method, "ruta": request.path[:200],
        "pais": request.headers.get("CF-IPCountry", "")[:4], "ua": request.headers.get("User-Agent", "")[:200],
        "bloqueo_nuevo": nueva,
    }
    with _lock, open(DIR / "trampa.jsonl", "a") as f:
        f.write(json.dumps(fila, ensure_ascii=False) + "\n")


def _sin_cache(resp):
    resp.headers["Cache-Control"] = "no-store, private"   # que Cloudflare no la guarde: cada intento llega aquí
    return resp


def comprobar(client_key, from_internet, autenticado):
    """Llamar al principio de cada petición. Devuelve una respuesta si hay que cortar aquí; si no, None."""
    if es_trampa(request.path):
        ip = client_key()
        externo = from_internet()
        nueva = False
        if externo and bloqueable(ip):
            nueva = not bloqueada(ip)
            bloquear(ip)
        _anotar(ip, nueva)
        logger.warning("TRAMPA: %s %s desde %s%s%s", request.method, request.path[:80], ip,
                       " (internet)" if externo else "", " → bloqueada 7 días" if nueva else "")
        if request.path.lower().rstrip("/") in ("/.env", "/.env.production", "/.env.local", "/.env.bak"):
            return _sin_cache(Response(ENV_FALSO, 200, {"Content-Type": "text/plain; charset=utf-8"}))
        return _sin_cache(Response("Not Found", 404, {"Content-Type": "text/plain"}))
    if from_internet():
        ip = client_key()
        if bloqueada(ip) and not autenticado():
            return _sin_cache(Response("Forbidden", 403, {"Content-Type": "text/plain"}))
    return None
