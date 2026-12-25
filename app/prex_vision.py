"""Kinect vision support for PREX/KITT.

The Xbox 360 Kinect is not a normal webcam on this system. We use libfreenect
through a tiny helper binary so PREX can detect and sample RGB/depth without
adding Python camera dependencies.
"""

from __future__ import annotations

import json
import shutil
import subprocess
import time
import base64
from pathlib import Path

from flask import jsonify

PROJECT_ROOT = Path(__file__).resolve().parents[1]
INSTANCE_DIR = PROJECT_ROOT / "instance" / "vision"
HELPER_SRC = PROJECT_ROOT / "tools" / "kinect_snapshot.c"
HELPER_BIN = PROJECT_ROOT / "tools" / "kinect_snapshot"
CONTROL_SRC = PROJECT_ROOT / "tools" / "kinect_control.c"
CONTROL_BIN = PROJECT_ROOT / "tools" / "kinect_control"

_KINECT_USB_IDS = {
    "045e:02ae": "Xbox NUI Camera",
    "045e:02ad": "Xbox NUI Audio",
    "045e:02b0": "Xbox NUI Motor",
}
_last_snapshot = None


def _run(command, timeout=4):
    try:
        completed = subprocess.run(
            command,
            cwd=str(PROJECT_ROOT),
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=timeout,
            check=False,
        )
        return completed.returncode, completed.stdout.strip()
    except subprocess.TimeoutExpired as exc:
        output = exc.stdout if isinstance(exc.stdout, str) else ""
        return 124, (output + "\nTIMEOUT").strip()
    except Exception as exc:
        return 1, str(exc)


def _lsusb_text():
    _, out = _run(["lsusb"], timeout=3)
    return out


def _kinect_parts():
    text = _lsusb_text()
    found = []
    for usb_id, label in _KINECT_USB_IDS.items():
        if usb_id.lower() in text.lower():
            found.append({"id": usb_id, "label": label})
    return found


def _kernel_modules():
    code, out = _run(["bash", "-lc", "lsmod | rg 'gspca|kinect|snd_usb_audio' || true"], timeout=3)
    return out.splitlines() if out else []


def _ensure_helper():
    if HELPER_BIN.exists() and HELPER_BIN.stat().st_mtime >= HELPER_SRC.stat().st_mtime:
        return True, "ok"
    if not HELPER_SRC.exists():
        return False, "Falta tools/kinect_snapshot.c"
    if not shutil.which("gcc"):
        return False, "Falta gcc para compilar el capturador Kinect"
    code, flags = _run(["bash", "-lc", "pkg-config --cflags --libs libfreenect"], timeout=3)
    if code != 0 or not flags:
        return False, "Falta libfreenect-dev o pkg-config no lo encuentra"
    cmd = f"gcc -O2 -Wall -o {shlex_quote(str(HELPER_BIN))} {shlex_quote(str(HELPER_SRC))} {flags} -lfreenect_sync"
    code, out = _run(["bash", "-lc", cmd], timeout=20)
    if code != 0:
        return False, out or "No se pudo compilar el capturador Kinect"
    return True, "ok"


def _ensure_control_helper():
    if CONTROL_BIN.exists() and CONTROL_BIN.stat().st_mtime >= CONTROL_SRC.stat().st_mtime:
        return True, "ok"
    if not CONTROL_SRC.exists():
        return False, "Falta tools/kinect_control.c"
    if not shutil.which("gcc"):
        return False, "Falta gcc para compilar el control Kinect"
    code, flags = _run(["bash", "-lc", "pkg-config --cflags --libs libfreenect"], timeout=3)
    if code != 0 or not flags:
        return False, "Falta libfreenect-dev o pkg-config no lo encuentra"
    cmd = f"gcc -O2 -Wall -o {shlex_quote(str(CONTROL_BIN))} {shlex_quote(str(CONTROL_SRC))} {flags} -lfreenect_sync"
    code, out = _run(["bash", "-lc", cmd], timeout=20)
    if code != 0:
        return False, out or "No se pudo compilar el control Kinect"
    return True, "ok"


def shlex_quote(value):
    return "'" + str(value).replace("'", "'\\''") + "'"


def _status_payload():
    parts = _kinect_parts()
    helper_ok, helper_message = _ensure_helper() if parts else (False, "Kinect no detectado")
    status = {
        "ok": bool(parts),
        "detected": bool(parts),
        "parts": parts,
        "helper": {"ok": helper_ok, "message": helper_message},
        "kernel_modules": _kernel_modules(),
        "last_snapshot": _last_snapshot,
    }
    if parts and not helper_ok:
        status["ok"] = False
    return status


def capture_snapshot():
    global _last_snapshot
    parts = _kinect_parts()
    if not parts:
        return False, {"ok": False, "error": "Kinect no detectado"}
    helper_ok, helper_message = _ensure_helper()
    if not helper_ok:
        return False, {"ok": False, "error": helper_message}
    INSTANCE_DIR.mkdir(parents=True, exist_ok=True)
    code, out = _run([str(HELPER_BIN), str(INSTANCE_DIR)], timeout=12)
    if code != 0:
        payload = {
            "ok": False,
            "error": "Kinect ocupado o no accesible" if "LIBUSB_ERROR_BUSY" in out or "error" in out.lower() else "No se pudo capturar Kinect",
            "detail": out[-800:],
            "code": code,
        }
        _last_snapshot = {"ok": False, "at": time.time(), "error": payload["error"]}
        return False, payload
    try:
        payload = json.loads(out.splitlines()[-1])
    except Exception:
        payload = {"ok": False, "error": "Respuesta no válida del capturador", "detail": out[-800:]}
        _last_snapshot = {"ok": False, "at": time.time(), "error": payload["error"]}
        return False, payload
    payload["at"] = time.time()
    # URLs internas para que la UI pueda mostrarlas más adelante si hace falta.
    for key in ("rgb", "depth"):
        path = payload.get(key)
        if path:
            payload[f"{key}_url"] = "/api/vision/file/" + Path(path).name
    _last_snapshot = payload
    return True, payload


def set_tilt(angle):
    parts = _kinect_parts()
    if not parts:
        return False, {"ok": False, "error": "Kinect no detectado"}
    helper_ok, helper_message = _ensure_control_helper()
    if not helper_ok:
        return False, {"ok": False, "error": helper_message}
    angle = max(-30, min(30, int(angle)))
    code, out = _run([str(CONTROL_BIN), "tilt", str(angle)], timeout=8)
    if code != 0:
        return False, {"ok": False, "error": "No se pudo mover la cámara Kinect", "detail": out[-800:], "code": code}
    try:
        return True, json.loads(out.splitlines()[-1])
    except Exception:
        return True, {"ok": True, "tilt": angle}


def set_led(mode):
    parts = _kinect_parts()
    if not parts:
        return False, {"ok": False, "error": "Kinect no detectado"}
    helper_ok, helper_message = _ensure_control_helper()
    if not helper_ok:
        return False, {"ok": False, "error": helper_message}
    allowed = {"off", "green", "red", "yellow", "blink_green", "blink_red_yellow"}
    mode = str(mode or "green").strip().lower()
    if mode not in allowed:
        mode = "green"
    code, out = _run([str(CONTROL_BIN), "led", mode], timeout=8)
    if code != 0:
        return False, {"ok": False, "error": "No se pudo cambiar el LED Kinect", "detail": out[-800:], "code": code}
    try:
        return True, json.loads(out.splitlines()[-1])
    except Exception:
        return True, {"ok": True, "led": mode}


def vision_context():
    """Short factual context for the LLM. Data only, not instructions."""
    status = _status_payload()
    if not status.get("detected"):
        return "Kinect no detectado. No hay visión disponible."
    if _last_snapshot and _last_snapshot.get("ok"):
        near = _last_snapshot.get("near_ratio", 0)
        if near and near > 0.08:
            return "Kinect detectado. Última captura RGB/profundidad disponible; hay presencia cercana delante del coche."
        return "Kinect detectado. Última captura RGB/profundidad disponible."
    helper = status.get("helper", {})
    if helper.get("ok"):
        return "Kinect detectado y preparado; todavía no hay una captura reciente."
    return "Kinect detectado, pero la visión no está lista: " + str(helper.get("message") or "estado desconocido")


def latest_rgb_data_url(max_size=(384, 288), quality=70, as_path=False):
    """Return the latest RGB Kinect frame as a JPEG data URL or path for VLM prompts."""
    rgb_path = INSTANCE_DIR / "kinect_rgb.ppm"
    if not rgb_path.exists():
        ok, payload = capture_snapshot()
        if not ok:
            raise RuntimeError(payload.get("error") or "No hay captura Kinect")
    try:
        from PIL import Image
        image = Image.open(rgb_path)
        image.thumbnail(max_size)
        out_path = INSTANCE_DIR / "kinect_rgb_vlm.jpg"
        image.convert("RGB").save(out_path, "JPEG", quality=quality, optimize=True)
        if as_path:
            return out_path
        encoded = base64.b64encode(out_path.read_bytes()).decode("ascii")
        return "data:image/jpeg;base64," + encoded
    except Exception as exc:
        raise RuntimeError(f"No se pudo preparar la imagen para el modelo: {exc}") from exc


def register_vision_routes(app):
    @app.get("/api/vision/status")
    def vision_status():
        return jsonify(_status_payload())

    @app.post("/api/vision/snapshot")
    def vision_snapshot():
        ok, payload = capture_snapshot()
        return jsonify(payload), 200 if ok else 503

    @app.post("/api/vision/tilt")
    def vision_tilt():
        from flask import request
        payload = request.get_json(silent=True) or {}
        ok, result = set_tilt(payload.get("angle", 0))
        return jsonify(result), 200 if ok else 503

    @app.post("/api/vision/led")
    def vision_led():
        from flask import request
        payload = request.get_json(silent=True) or {}
        mode = payload.get("mode", "green")
        ok, result = set_led(mode)
        if ok or result.get("error") != "Kinect no detectado":
            app.logger.info("Kinect LED: mode=%s ok=%s", mode, ok)
        else:
            app.logger.debug("Kinect LED: mode=%s sin Kinect", mode)
            # No Kinect is the normal state, not a failure: a 503 here would look like a PREX restart to
            # the voicebox's retry logic and keep its warning on screen.
            return jsonify({**result, "available": False}), 200
        return jsonify(result), 200 if ok else 503

    @app.get("/api/vision/file/<path:filename>")
    def vision_file(filename):
        from flask import send_from_directory
        return send_from_directory(INSTANCE_DIR, filename)
