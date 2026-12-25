"""Authentication guard for PREX pages and APIs.

Two ways in, both safe to expose through a public tunnel:

- Browser: password at /login -> signed session cookie with idle and absolute
  expiry, revocable by bumping a generation counter (/logout, revoke-all).
- Paired device (PREX app): a 256-bit token obtained once at /api/pair. The app
  sends it as ``Authorization: Bearer`` for native calls, or exchanges it at
  /auth/device for a session cookie (WebView). Tokens are stored hashed and can
  be revoked individually.

Password attempts are throttled per client and globally. Behind cloudflared
every connection comes from loopback, so the client key is CF-Connecting-IP,
trusted only when the TCP peer is loopback.
"""

import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import threading
import time
from collections import deque
from datetime import timedelta
from pathlib import Path
from urllib.parse import urlsplit

from flask import g, jsonify, redirect, render_template, request, session, url_for
from flask.sessions import SecureCookieSessionInterface
from werkzeug.security import check_password_hash

from .debug import logger

SESSION_IDLE_SECONDS = 12 * 3600
SESSION_MAX_SECONDS = 7 * 24 * 3600
SESSION_TOUCH_SECONDS = 60
MAX_DEVICES = 10

PUBLIC_API_ENDPOINTS = {"auth_pair"}
STATIC_ENDPOINTS = {"static", "serve_static"}
PUBLIC_STATIC_FILES = {"login_styles.css", "favicon.ico", "plano.jpg",   # fondo de la página de entrada
                       # La copia ligera del Tesla pide sin sesión los estilos y el fondo (sin ellos, voicebox en blanco)
                       "style.css", "wallpaper-ligero.webp", "salpicadero/salpicadero.css"}
PUBLIC_STATIC_PREFIXES = ("salpicadero/fonts/",)   # la copia ligera del Tesla (sale del móvil) las pide sin sesión


def _static_publico(nombre):
    return nombre in PUBLIC_STATIC_FILES or (nombre.startswith(PUBLIC_STATIC_PREFIXES) and ".." not in nombre)

PUBLIC_ENDPOINTS = {
    "login",
    "logout",
    "auth_device",
    "favicon",
    "health",
    *PUBLIC_API_ENDPOINTS,
}

# Endpoints that authenticate with credentials in the request body. They may
# arrive without Origin (native HTTP client, WebView.postUrl); a foreign Origin
# is still rejected.
CREDENTIAL_ENDPOINTS = {"login", "auth_device", "auth_pair"}

UNSAFE_METHODS = {"POST", "PUT", "DELETE", "PATCH"}
LOOPBACK = {"127.0.0.1", "::1"}


# --------------------------------------------------------------------------
# Throttling
# --------------------------------------------------------------------------

class LoginThrottle:
    """Sliding-window limiter for failed credential attempts.

    Per client: after ``per_client`` failures in ``window`` seconds the client
    waits until the oldest failure leaves the window. Globally: once
    ``global_limit`` failures accumulate, failed attempts are spaced at least
    ``global_interval`` seconds apart, which caps distributed guessing without
    ever locking the owner out completely.
    """

    def __init__(self, per_client=5, window=900, global_limit=30, global_interval=10):
        self.per_client = per_client
        self.window = window
        self.global_limit = global_limit
        self.global_interval = global_interval
        self._lock = threading.Lock()
        self.reset()

    def reset(self):
        with self._lock:
            self._clients = {}
            self._global = deque()

    def _prune(self, q, now):
        while q and now - q[0] >= self.window:
            q.popleft()

    def retry_after(self, key, now=None):
        """Seconds the caller must wait, or 0 if an attempt is allowed."""
        now = time.monotonic() if now is None else now
        with self._lock:
            q = self._clients.get(key)
            wait = 0.0
            if q is not None:
                self._prune(q, now)
                if len(q) >= self.per_client:
                    wait = self.window - (now - q[0])
                if not q:
                    self._clients.pop(key, None)
            self._prune(self._global, now)
            if len(self._global) >= self.global_limit:
                wait = max(wait, self.global_interval - (now - self._global[-1]))
            return max(0, int(wait + 0.999))

    def failure(self, key, now=None):
        now = time.monotonic() if now is None else now
        with self._lock:
            self._clients.setdefault(key, deque()).append(now)
            self._global.append(now)
            if len(self._clients) > 10000:
                # Bound memory under address-rotation floods; the global limit
                # still applies.
                self._clients.clear()

    def success(self, key):
        with self._lock:
            self._clients.pop(key, None)


throttle = LoginThrottle()


def client_key():
    peer = request.remote_addr or ""
    candidate = peer
    if peer in LOOPBACK:
        forwarded = request.headers.get("CF-Connecting-IP", "").strip()
        if forwarded:
            candidate = forwarded
    try:
        ip = ipaddress.ip_address(candidate)
    except ValueError:
        return peer or "unknown"
    if ip.version == 6:
        # One end user usually controls a whole /64.
        return str(ipaddress.ip_network(f"{ip}/64", strict=False))
    return str(ip)


def from_internet():
    """True unless the request comes from this PC itself (no password to guess from the internet). PREX listens on
    loopback only; everything from outside arrives through cloudflared, which always carries Cloudflare's headers
    (the edge sets them; a client cannot remove them). Any other peer counts as outside too."""
    if (request.remote_addr or "") not in LOOPBACK:
        return True
    return any(request.headers.get(h) for h in ("CF-Connecting-IP", "CF-Ray", "CF-Visitor", "X-Forwarded-For"))


# --------------------------------------------------------------------------
# One-use pairing codes: made on this PC with tools/codigo_emparejar.py, valid PAIR_CODE_SECONDS, good for
# one pairing or one browser login from anywhere. Only their SHA-256 is stored.
# --------------------------------------------------------------------------

PAIR_CODE_SECONDS = 600
PAIR_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"   # no 0/O, 1/I/L
_codes_lock = threading.Lock()


def _codes_path():
    root = Path(os.getenv("PREX_DATA_DIR", str(Path(__file__).resolve().parents[1] / "data")))
    return root / "codigos-emparejar.json"


def _normal_code(code):
    return "".join(c for c in str(code or "").upper() if c in PAIR_CODE_ALPHABET)


def _code_digest(code):
    return hashlib.sha256(("prex-pair:" + _normal_code(code)).encode()).hexdigest()


def _write_codes(codes):
    path = _codes_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    fd = os.open(tmp, os.O_CREAT | os.O_TRUNC | os.O_WRONLY, 0o600)
    with os.fdopen(fd, "w") as out:
        json.dump(codes, out)
    os.replace(tmp, path)


def new_pair_code(now=None):
    """A fresh one-use code (shown once to whoever runs the tool on this PC)."""
    now = time.time() if now is None else now
    code = "".join(secrets.choice(PAIR_CODE_ALPHABET) for _ in range(10))
    with _codes_lock:
        try:
            codes = json.loads(_codes_path().read_text())
        except (OSError, ValueError):
            codes = []
        codes = [c for c in codes if c.get("exp", 0) > now and not c.get("used")]
        codes.append({"hash": _code_digest(code), "exp": now + PAIR_CODE_SECONDS})
        _write_codes(codes[-5:])
    return code[:5] + "-" + code[5:]


def use_pair_code(code, now=None):
    """True (and the code is spent) if `code` is a live one-use code."""
    if len(_normal_code(code)) != 10:
        return False
    now = time.time() if now is None else now
    digest = _code_digest(code)
    with _codes_lock:
        try:
            codes = json.loads(_codes_path().read_text())
        except (OSError, ValueError):
            return False
        hit = None
        for c in codes:
            if hmac.compare_digest(c.get("hash", ""), digest) and c.get("exp", 0) > now and not c.get("used"):
                hit = c
        if hit is None:
            return False
        hit["used"] = now
        _write_codes([c for c in codes if c.get("exp", 0) > now])
    return True


def give_back_pair_code(code):
    """The pairing could not be finished: the code just spent works again until it expires."""
    digest = _code_digest(code)
    with _codes_lock:
        try:
            codes = json.loads(_codes_path().read_text())
        except (OSError, ValueError):
            return
        for c in codes:
            if hmac.compare_digest(c.get("hash", ""), digest):
                c.pop("used", None)
        _write_codes(codes)


def check_credential(secret):
    """A one-use code from anywhere, or the password only from this PC. Returns True if accepted."""
    if use_pair_code(secret):
        return True
    if from_internet():
        return False
    return verify_password(secret)


# --------------------------------------------------------------------------
# Credentials and persistent auth state
# --------------------------------------------------------------------------

def verify_password(password):
    if not isinstance(password, str) or not password:
        return False
    hashed = os.getenv("ADMIN_PASSWORD_HASH")
    if hashed:
        try:
            return check_password_hash(hashed, password)
        except ValueError:
            logger.error("ADMIN_PASSWORD_HASH no tiene un formato válido")
            return False
    expected = os.getenv("ADMIN_PASSWORD")
    if not expected:
        return False
    return hmac.compare_digest(password.encode(), expected.encode())


def _token_digest(token):
    return hashlib.sha256(token.encode()).hexdigest()


class AuthStore:
    """Session generation and paired devices, in ``$PREX_DATA_DIR/auth.json``."""

    def __init__(self):
        self._lock = threading.Lock()

    @staticmethod
    def path():
        root = Path(os.getenv("PREX_DATA_DIR", str(Path(__file__).resolve().parents[1] / "data")))
        return root / "auth.json"

    def _read(self):
        try:
            data = json.loads(self.path().read_text())
        except FileNotFoundError:
            data = {}
        except (OSError, ValueError):
            logger.error("auth.json ilegible; se rechazan sesiones y dispositivos")
            data = {"generation": -1, "devices": {}, "corrupt": True}
        data.setdefault("generation", 0)
        data.setdefault("devices", {})
        return data

    def _write(self, data):
        if data.get("corrupt"):
            raise RuntimeError("auth.json está dañado; revísalo antes de continuar")
        path = self.path()
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        fd = os.open(tmp, os.O_CREAT | os.O_TRUNC | os.O_WRONLY, 0o600)
        with os.fdopen(fd, "w") as output:
            json.dump(data, output, indent=1)
        os.replace(tmp, path)

    def generation(self):
        return self._read()["generation"]

    def bump_generation(self):
        with self._lock:
            data = self._read()
            data["generation"] += 1
            self._write(data)
            return data["generation"]

    def add_device(self, name):
        with self._lock:
            data = self._read()
            if len(data["devices"]) >= MAX_DEVICES:
                return None, None
            device_id = secrets.token_hex(8)
            token = secrets.token_urlsafe(32)
            data["devices"][device_id] = {
                "name": name,
                "token_sha256": _token_digest(token),
                "created": int(time.time()),
                "last_used": None,
            }
            self._write(data)
            return device_id, token

    def device_for_token(self, token):
        if not isinstance(token, str) or not token or len(token) > 200:
            return None
        digest = _token_digest(token)
        with self._lock:
            data = self._read()
            for device_id, device in data["devices"].items():
                if hmac.compare_digest(device["token_sha256"], digest):
                    now = int(time.time())
                    if not device.get("last_used") or now - device["last_used"] > 300:
                        device["last_used"] = now
                        self._write(data)
                    return device_id
        return None

    def has_device(self, device_id):
        return device_id in self._read()["devices"]

    def devices(self):
        return [
            {"id": device_id, "name": d["name"], "created": d["created"], "last_used": d.get("last_used")}
            for device_id, d in self._read()["devices"].items()
        ]

    def remove_device(self, device_id):
        with self._lock:
            data = self._read()
            if data["devices"].pop(device_id, None) is None:
                return False
            self._write(data)
            return True


store = AuthStore()


# --------------------------------------------------------------------------
# Sessions
# --------------------------------------------------------------------------

class PrexSessionInterface(SecureCookieSessionInterface):
    """Mark the cookie Secure whenever the request arrived over HTTPS.

    Behind cloudflared the scheme comes from X-Forwarded-Proto, which waitress
    only honours from loopback (see app/serve.py). PREX_COOKIE_SECURE=true
    forces it for every request.
    """

    def get_cookie_secure(self, app):
        if app.config.get("SESSION_COOKIE_SECURE"):
            return True
        try:
            return request.is_secure
        except RuntimeError:
            return False


def start_session(device_id=None):
    now = int(time.time())
    session.clear()
    session.permanent = True
    session.update(logged_in=True, iat=now, seen=now, gen=store.generation(), dev=device_id)


def session_payload(device_id=None, now=None):
    """Fields of a valid session; used by tests to build one directly."""
    now = int(time.time()) if now is None else now
    return {"logged_in": True, "iat": now, "seen": now, "gen": store.generation(), "dev": device_id,
            "_permanent": True}


def session_is_valid():
    if not session.get("logged_in"):
        return False
    now = int(time.time())
    iat, seen = session.get("iat"), session.get("seen")
    if not isinstance(iat, int) or not isinstance(seen, int):
        return False
    if now - iat > SESSION_MAX_SECONDS or now - seen > SESSION_IDLE_SECONDS:
        return False
    if session.get("gen") != store.generation():
        return False
    device_id = session.get("dev")
    if device_id is not None and not store.has_device(device_id):
        return False
    if now - seen > SESSION_TOUCH_SECONDS:
        session["seen"] = now
    return True


def is_authenticated():
    """True when the current request carries a valid session or device token."""
    if getattr(g, "prex_device", None):
        return True
    return session_is_valid()


def _bearer_token():
    header = request.headers.get("Authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() == "bearer" and token.strip():
        return token.strip()
    return None


def _too_many(wait, api):
    logger.warning("login limitado durante %ss", wait)
    if api:
        body = jsonify({"ok": False, "error": "Demasiados intentos. Espera y vuelve a probar.",
                        "retry_after": wait})
    else:
        body = _login_page(locked=True, retry_after=wait)
    return body, 429, {"Retry-After": str(wait)}


# --------------------------------------------------------------------------
# Routes
# --------------------------------------------------------------------------

def _login_page(**kw):
    return render_template("login.html", language=_language(), **kw)


def _language():
    return "en" if os.getenv("PREX_DEFAULT_LANGUAGE", "es").strip().lower().startswith("en") else "es"


def login():
    if request.method == "POST":
        key = client_key()
        wait = throttle.retry_after(key)
        if wait:
            return _too_many(wait, api=False)
        if check_credential(request.form.get("password")):
            throttle.success(key)
            start_session()
            logger.info("login correcto")
            return redirect(url_for("index"))

        throttle.failure(key)
        # Do not log passwords or other submitted form data.
        logger.warning("intento de login incorrecto%s", " (desde internet)" if from_internet() else "")
        error = ("Desde internet solo vale un código de un solo uso: en el PC, Panel de control → «Enlazar un móvil»."
                 if from_internet() else "Contraseña incorrecta.")
        if _language() == "en":
            error = ("From the internet only a one-use code works: on the computer, Control panel → “Link a phone”."
                     if from_internet() else "Wrong password.")
        return _login_page(error=error), 401

    return _login_page()


def logout():
    session.clear()
    return redirect(url_for("login"))


def auth_pair():
    """Exchange the PREX password for a device token (shown only once)."""
    payload = request.get_json(silent=True) if request.is_json else request.form
    payload = payload or {}
    key = client_key()
    wait = throttle.retry_after(key)
    if wait:
        return _too_many(wait, api=True)
    if not check_credential(payload.get("password")):
        throttle.failure(key)
        logger.warning("emparejamiento rechazado%s", " (desde internet)" if from_internet() else "")
        error = ("Desde internet solo vale un código de un solo uso: en el PC, Panel de control → «Enlazar un móvil»."
                 if from_internet() else "Contraseña incorrecta.")
        return jsonify({"ok": False, "error": error}), 401
    throttle.success(key)
    name = str(payload.get("name") or "Dispositivo").strip()[:60] or "Dispositivo"
    device_id, token = store.add_device(name)
    if device_id is None:
        give_back_pair_code(payload.get("password"))
        return jsonify({"ok": False, "error": f"Máximo {MAX_DEVICES} dispositivos; revoca alguno."}), 409
    logger.info("dispositivo emparejado: %s", device_id)
    return jsonify({"ok": True, "device_id": device_id, "token": token}), 201


def auth_device():
    """Turn a device token into a browser session (used by the app's WebView)."""
    token = request.form.get("token") or _bearer_token()
    key = client_key()
    wait = throttle.retry_after(key)
    if wait:
        return _too_many(wait, api=True)
    device_id = store.device_for_token(token)
    if not device_id:
        throttle.failure(key)
        _log_rechazo("token no válido")
        return jsonify({"ok": False, "error": "Token de dispositivo no válido."}), 401
    throttle.success(key)
    start_session(device_id)
    target = request.form.get("next") or "/"
    if not target.startswith("/") or target.startswith("//") or "\\" in target:
        target = "/"
    return redirect(target)


def auth_status():
    return jsonify({"ok": True, "device": g.get("prex_device") or session.get("dev"),
                    "session": bool(session.get("logged_in"))})


def auth_devices():
    return jsonify({"ok": True, "devices": store.devices()})


def auth_device_revoke(device_id):
    if not store.remove_device(device_id):
        return jsonify({"ok": False, "error": "Dispositivo no encontrado."}), 404
    return jsonify({"ok": True})


def auth_revoke_all():
    """Close every browser and WebView session; paired tokens stay valid."""
    store.bump_generation()
    session.clear()
    return jsonify({"ok": True})


_rechazos_vistos = {}


def _log_rechazo(motivo):
    """Deja rastro de lo rechazado (sin cabeceras ni datos), como mucho una línea por minuto por motivo, cliente y
    ruta, para que un barrido no llene el registro."""
    clave = (motivo, client_key(), request.path[:80])
    ahora = time.monotonic()
    if ahora - _rechazos_vistos.get(clave, -1e9) < 60:
        return
    if len(_rechazos_vistos) > 2000:
        _rechazos_vistos.clear()
    _rechazos_vistos[clave] = ahora
    logger.warning("rechazado (%s): %s %s desde %s%s", motivo, request.method, request.path[:80], clave[1],
                   " (internet)" if from_internet() else "")


def _trae_credencial_valida():
    """Sesión o token de dispositivo válidos: una IP bloqueada por la trampa no deja fuera a quien ya es de casa."""
    token = _bearer_token()
    if token:
        return bool(store.device_for_token(token))
    return is_authenticated()


def before_request():
    """Protect PREX by default instead of maintaining a fragile allow-list."""
    from app import prex_trampa   # Trampa para escáneres y bloqueo de su IP
    corte = prex_trampa.comprobar(client_key, from_internet, _trae_credencial_valida)
    if corte is not None:
        return corte
    endpoint = request.endpoint
    token = _bearer_token()
    if token:
        device_id = store.device_for_token(token)
        if not device_id:
            key = client_key()
            wait = throttle.retry_after(key)
            if not wait:
                throttle.failure(key)
            _log_rechazo("token no válido")
            return jsonify({"ok": False, "error": "Token de dispositivo no válido."}), 401
        g.prex_device = device_id

    origin_missing = False
    if request.method in UNSAFE_METHODS and not getattr(g, "prex_device", None):
        origin = request.headers.get("Origin") or request.headers.get("Referer")
        if origin == "null":
            # Opaque initiator (e.g. Android WebView.postUrl): no origin to compare.
            origin = None
        if origin:
            if urlsplit(origin).netloc != request.host:
                _log_rechazo("origen ajeno")
                return jsonify({"ok": False, "error": "Origen no permitido"}), 403
        else:
            origin_missing = endpoint not in CREDENTIAL_ENDPOINTS
    if request.is_json:
        payload = request.get_json(silent=True)
        if not isinstance(payload, dict):
            return jsonify({"ok": False, "error": "Se requiere un objeto JSON válido"}), 400

    # Flask uses endpoint=None for unmatched routes and handles the 404/405.
    if endpoint is None or endpoint in PUBLIC_ENDPOINTS:
        return None
    # /static era público entero (211 MB de música personal, scripts viejos, voces). Sin sesión, solo lo que
    # necesita la página de entrada; lo demás pide autenticación como el resto.
    if endpoint in STATIC_ENDPOINTS and _static_publico((request.view_args or {}).get("filename") or ""):
        return None

    if is_authenticated():
        if origin_missing:
            # A cookie-authenticated state change must prove it comes from a
            # PREX page; SameSite alone is the only other CSRF barrier.
            return jsonify({"ok": False, "error": "Falta la cabecera Origin"}), 403
        return None

    session.clear()
    _log_rechazo("sin sesión")
    if request.path.startswith("/api/"):
        return jsonify({"ok": False, "error": "Autenticacion requerida"}), 401

    return redirect(url_for("login"))


def register_auth(app):
    app.session_interface = PrexSessionInterface()
    app.permanent_session_lifetime = timedelta(seconds=SESSION_MAX_SECONDS)
    app.route("/login", methods=["GET", "POST"])(login)
    app.add_url_rule("/logout", "logout", logout, methods=["GET", "POST"])
    app.add_url_rule("/api/pair", "auth_pair", auth_pair, methods=["POST"])
    app.add_url_rule("/auth/device", "auth_device", auth_device, methods=["POST"])
    app.add_url_rule("/api/auth/status", "auth_status", auth_status)
    app.add_url_rule("/api/auth/devices", "auth_devices", auth_devices)
    app.add_url_rule("/api/auth/devices/<device_id>", "auth_device_revoke", auth_device_revoke,
                     methods=["DELETE"])
    app.add_url_rule("/api/auth/revoke-all", "auth_revoke_all", auth_revoke_all, methods=["POST"])
    app.before_request(before_request)
