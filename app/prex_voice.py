"""Voice enrolment and calibration for driver identification (page /voz).

Records the phrases of the calibration script, keeps the audio only on this PC
(server-data/voice-samples), enrols the driver's profile in the verifier and scores the held-out
samples against that profile. Nothing here starts a session: the verifier has no threshold until
the calibration shows the driver and other people apart, and even then a recording could be
replayed.
"""
import base64
import json
import os
import shutil
import subprocess
import tempfile
import threading
from pathlib import Path

import requests
from app.prex_casa import casa

VOICE_URL = os.getenv("PREX_VOICE_URL", "http://127.0.0.1:17498").rstrip("/")
SAMPLES = Path(__file__).resolve().parents[2] / "server-data" / "voice-samples"
PROFILE = casa("%conductor%")
# Group -> (label for calibrate.py, number of recordings). "registro" is never scored.
GROUPS = {"registro": (None, 8), casa("%conductor%"): ("genuine", 10), "otra": ("impostor", 10), "replay": ("replay", 5)}
CALIBRATE = Path.home() / "Documents/KnightOS/verificador-voz/codigo/calibrate.py"


def _token():
    return os.getenv("PREX_VOICE_TOKEN", "")


def _to_wav(raw):
    """Browser recording (webm/opus or similar) -> WAV mono PCM16 16 kHz, as the verifier expects."""
    with tempfile.TemporaryDirectory() as tmp:
        src, dst = Path(tmp) / "in", Path(tmp) / "out.wav"
        src.write_bytes(raw)
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(src), "-ac", "1", "-ar", "16000",
                        "-c:a", "pcm_s16le", str(dst)], check=True, timeout=30)
        return dst.read_bytes()


def _duration(wav):
    return max(0.0, (len(wav) - 44) / 32000)


def _call(path, body, timeout=60):
    r = requests.post(f"{VOICE_URL}{path}", json=body, headers={"X-Prex-Token": _token()}, timeout=timeout)
    r.raise_for_status()
    return r.json()


def _b64(wav):
    return base64.b64encode(wav).decode()


# One lock for every campaign operation (sample, enrol, delete): a /verify started against the
# previous profile could finish after enroll() and overwrite the new scores with an old similarity.
# The driver records one clip at a time, so serialising costs nothing.
_campaign_lock = threading.Lock()


def _write_scores(scores):
    _scores_file().parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = _scores_file().with_suffix(".tmp")
    tmp.write_text(json.dumps(scores))
    tmp.replace(_scores_file())


def _scores_file():
    return SAMPLES / "puntuaciones.json"


def _load_scores():
    try:
        return json.loads(_scores_file().read_text())
    except (OSError, ValueError):
        return []


def status():
    counts = {g: len(list((SAMPLES / g).glob("*.wav"))) if (SAMPLES / g).is_dir() else 0 for g in GROUPS}
    try:
        health = requests.get(f"{VOICE_URL}/health", timeout=2).json()
    except (requests.RequestException, ValueError):
        health = {"ok": False}
    return {"counts": counts, "needed": {g: n for g, (_, n) in GROUPS.items()}, "verifier": health,
            "scored": len(_load_scores())}


def save_sample(group, index, raw):
    with _campaign_lock:
        return _save_sample(group, index, raw)


def _save_sample(group, index, raw):
    if group not in GROUPS or not 1 <= index <= GROUPS[group][1]:
        raise ValueError("grupo o número no válido")
    wav = _to_wav(raw)
    seconds = _duration(wav)
    if seconds < 2:
        raise ValueError("La grabación es demasiado corta (menos de 2 s). Repítela.")
    result = {"ok": True, "seconds": round(seconds, 1)}
    label = GROUPS[group][0]
    similarity = None
    if label:
        # Score against the driver's profile only (never "whichever profile came first"), held out from enrolment.
        reply = _call("/verify", {"audio": _b64(wav)})
        mine = [s for s in reply.get("scores", []) if s.get("profile") == PROFILE]
        if not mine:
            raise ValueError(casa("Primero hay que completar el registro de voz de %CONDUCTOR%."))
        similarity = mine[0]["similarity"]
    folder = SAMPLES / group
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    (folder / f"{index:02d}.wav").write_bytes(wav)
    if label:
        scores = [s for s in _load_scores() if not (s.get("group") == group and s.get("index") == index)]
        scores.append({"group": group, "index": index, "label": label,
                       "similarity": similarity, "used_for_enrollment": False})
        _write_scores(scores)
    return result


def enroll():
    with _campaign_lock:
        return _enroll()


def _enroll():
    files = sorted((SAMPLES / "registro").glob("*.wav"))
    if len(files) != GROUPS["registro"][1]:
        raise ValueError("Faltan grabaciones de registro.")
    # Invalidate the campaign BEFORE the profile changes, and write the new scores atomically only
    # once they are all computed (a failed re-score leaves none, never old ones).
    _scores_file().unlink(missing_ok=True)
    _call("/enroll", {"profile": PROFILE, "audio": [_b64(f.read_bytes()) for f in files]}, timeout=180)
    # Scores taken against an earlier enrolment must not mix with the new one: re-score every
    # stored evaluation clip against the profile just enrolled.
    scores = []
    for group, (label, _) in GROUPS.items():
        if not label or not (SAMPLES / group).is_dir():
            continue
        for wav in sorted((SAMPLES / group).glob("*.wav")):
            reply = _call("/verify", {"audio": _b64(wav.read_bytes())})
            mine = [x for x in reply.get("scores", []) if x.get("profile") == PROFILE]
            if mine:
                scores.append({"group": group, "index": int(wav.stem), "label": label,
                               "similarity": mine[0]["similarity"], "used_for_enrollment": False})
    _write_scores(scores)
    return {"ok": True, "rescored": len(scores)}


def calibrate():
    with _campaign_lock:
        scores = _load_scores()
    rows = [{k: s[k] for k in ("label", "similarity", "used_for_enrollment")} for s in scores]
    with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as tmp:
        json.dump(rows, tmp)
    try:
        python = os.getenv("PREX_VOICE_PYTHON", str(Path.home() / "Documents/KnightOS/verificador-voz/entorno/bin/python"))
        out = subprocess.run([python, str(CALIBRATE), tmp.name], capture_output=True, text=True, timeout=60)
        if out.returncode:
            raise ValueError(out.stderr.strip().splitlines()[-1] if out.stderr else "calibración fallida")
        return json.loads(out.stdout)
    finally:
        os.unlink(tmp.name)


def delete_audio():
    """Starts the calibration afresh: removes the recordings and their scores (the enrolled
    profile stays; it is deleted from the verifier with /delete)."""
    with _campaign_lock:
        return _delete_audio()


def _delete_audio():
    for group in GROUPS:
        shutil.rmtree(SAMPLES / group, ignore_errors=True)
    _scores_file().unlink(missing_ok=True)
    return {"ok": True}


def register_voice_routes(app):
    from flask import jsonify, render_template, request, send_file

    @app.get("/voz")
    def voice_page():
        return render_template("voz.html", conductor=casa("%CONDUCTOR%"), conductor_id=PROFILE)

    @app.get("/api/voz/estado")
    def voice_status():
        return jsonify(status())

    @app.post("/api/voz/muestra")
    def voice_sample():
        audio = request.files.get("file")
        try:
            return jsonify(save_sample(str(request.form.get("grupo")), int(request.form.get("indice") or 0),
                                       audio.read() if audio else b""))
        except (ValueError, subprocess.SubprocessError) as exc:
            return jsonify({"ok": False, "error": str(exc)}), 400
        except requests.RequestException:
            return jsonify({"ok": False, "error": "El verificador de voz no responde."}), 503

    @app.get(casa("/api/voz/muestra/%conductor%/<int:index>"))
    def voice_play(index):
        # Only the driver's evaluation clips, for the physical replay test from another device.
        path = SAMPLES / casa("%conductor%") / f"{index:02d}.wav"
        if not 1 <= index <= 10 or not path.is_file():
            return jsonify({"ok": False}), 404
        return send_file(path, mimetype="audio/wav", max_age=0)

    @app.post("/api/voz/<action>")
    def voice_action(action):
        try:
            if action == "registrar":
                return jsonify(enroll())
            if action == "calibrar":
                return jsonify({"ok": True, "resultado": calibrate()})
            if action == "borrar-audios":
                return jsonify(delete_audio())
        except ValueError as exc:
            return jsonify({"ok": False, "error": str(exc)}), 400
        except OSError:   # apagado, o sin instalar (los fallos de requests también son OSError)
            return jsonify({"ok": False, "error": "El verificador de voz no responde."}), 503
        return jsonify({"ok": False, "error": "Acción desconocida"}), 404
