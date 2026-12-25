"""«Mirada» de PrexPilot: por qué se ha soltado la dirección.

Cuando NAP se suelta sin que el conductor lo pida, PrexPilot (P30) guarda la foto exacta que vio el modelo y su
estado, y la app KnightCorp OS la sube aquí (POST /api/mirada). El modelo de visión (LM Studio) dice en una frase la
causa y qué hacer, y PREX lo dice SOLO si el conductor lo pregunta («¿por qué se ha soltado?»). Solo palabras:
nunca toca la dirección ni la velocidad. Se guarda todo en server-data/miradas/ para revisar después si acertó.
"""
import base64
import json
import logging
import re
import threading
import time
from pathlib import Path
from app.prex_casa import casa

DIR = Path(__file__).resolve().parents[2] / "server-data" / "miradas"
MAX_FOTO = 400_000      # bytes del JPEG; la foto de PrexPilot ronda 60–150 KB
ESPERA_S = 10           # el P30 ya limita (30 s; una suelta inesperada pasa tras un fin con la palanca)
_ultima = 0.0
# «no hace falta que comente a menos que se lo pida». La última frase espera a que pregunte.
_reciente = {"t": 0.0, "frase": None, "pendiente": False}
RECIENTE_S = 15 * 60
_lock = threading.Lock()
log = logging.getLogger("app.main")

PROMPT = (
    casa("Eres PREX, el copiloto del Tesla de %CONDUCTOR%. La conducción asistida (PrexPilot) se acaba de soltar (el estado dice si "
    "se soltó sola o si %CONDUCTOR% frenó o giró el volante porque algo no le gustó). Esta es la foto de la cámara delantera en ese momento.\n"
    "1) Mira la foto: qué hay en la vía que pueda confundir a un sistema que sigue las líneas del carril "
    "(cruce, giro, líneas borradas o que desaparecen, obras, coche o vehículo cerca, curva cerrada, reflejos...).\n"
    "2) Responde en español con UNA sola frase de menos de 25 palabras, para decirla en voz alta conduciendo: lo que "
    "se ve que lo ha causado y qué hacer.\n"
    "Básate SOLO en lo que se ve claramente; no menciones nada que no esté en la foto. El estado trae un «diagnostico» ya "
    "explicado (centro del volante de paramsd, giroscopio, calibración, temperatura) y a veces «lineas»: si la foto no "
    "explica nada, di eso; si dice «ningún problema interno», no lo menciones. Sin saludos ni explicaciones.\n\nEstado de PrexPilot:\n")
)


def _frase(estado, jpeg, completar):
    contenido = [
        {"type": "text", "text": PROMPT + json.dumps(estado, ensure_ascii=False)[:3000]},
        {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + base64.b64encode(jpeg).decode()}},
    ]
    message, _modelo = completar([{"role": "user", "content": contenido}], max_tokens=300, temperature=0.2)
    texto = (message or {}).get("content") or ""
    return " ".join(texto.split()).strip().strip('"«»')


def procesar(estado, jpeg, completar=None, decir=None, ahora=time.time):
    """Mira y lo dice. Devuelve la frase (o None). completar/decir se cambian en las pruebas."""
    if completar is None:
        from app.prex_realtime import _lmstudio_completion as completar
    if decir is None:
        from app.prex_avisos_ruta import announce as decir
    t = ahora()
    nombre = time.strftime("%Y-%m-%d_%H-%M-%S", time.localtime(t))
    DIR.mkdir(parents=True, exist_ok=True)
    (DIR / f"{nombre}.jpg").write_bytes(jpeg)
    frase, error = None, None
    try:
        frase = _frase(estado, jpeg, completar)
    except Exception as e:   # sin LM Studio o sin modelo de visión: queda guardada, no se dice nada
        error = str(e)[:300]
    with _lock:
        _reciente.update(t=t, frase=frase, pendiente=False, quien=estado.get("quien"))
    (DIR / f"{nombre}.json").write_text(json.dumps(
        {"estado": estado, "frase": frase, "error": error, "segundos": round(ahora() - t, 1)}, ensure_ascii=False, indent=1))
    log.info("Mirada de PrexPilot (%.1f s): %s", ahora() - t, frase or f"sin frase ({error})")
    return frase


def recibir(body, lanzar=True, ahora=time.time):
    global _ultima
    if not isinstance(body, dict) or not isinstance(body.get("estado"), dict) or not isinstance(body.get("foto"), str):
        return {"ok": False, "error": "Faltan estado y foto"}, 400
    try:
        jpeg = base64.b64decode(body["foto"], validate=True)
    except Exception:
        return {"ok": False, "error": "Foto no válida"}, 400
    if not jpeg.startswith(b"\xff\xd8") or len(jpeg) > MAX_FOTO:
        return {"ok": False, "error": "La foto debe ser un JPEG de menos de 400 KB"}, 400
    with _lock:
        if ahora() - _ultima < ESPERA_S:
            return {"ok": False, "error": "Demasiado seguido"}, 429
        _ultima = ahora()
    with _lock:
        _reciente.update(t=ahora(), frase=None, pendiente=True)
    if lanzar:
        threading.Thread(target=procesar, args=(body["estado"], jpeg), name="prex-mirada", daemon=True).start()
    return {"ok": True}, 202


_PREGUNTA = re.compile(r"\b(?:por que|porque)\b.*\b(?:se ha soltado|ha soltado|se solto|solto|se suelta|suelta el volante|"
                       r"desenganch\w*|deja\w* de conducir|prexpilot|nap|piloto automatico)\b")


def es_pregunta(palabras):
    """«¿Por qué se ha soltado?», «¿por qué ha soltado PrexPilot?», «¿qué ha pasado?» (esta solo con una mirada de hace poco)."""
    t = " ".join(palabras)
    if _PREGUNTA.search(t):
        return True
    return bool(re.search(r"\bque (?:ha )?pas(?:ado|o)\b", t)) and time.time() - _reciente["t"] < 120


def respuesta(ahora=time.time):
    with _lock:
        r = dict(_reciente)
    if r["t"] == 0 or ahora() - r["t"] > RECIENTE_S:
        return "No tengo ninguna mirada reciente de PrexPilot."
    if r["pendiente"]:
        return "Lo estoy mirando. Pregúntamelo otra vez en un momento."
    if not r["frase"]:
        return "Guardé la foto, pero no he podido analizarla."
    minutos = int((ahora() - r["t"]) // 60)
    return (f"Hace {minutos} minutos: " if minutos >= 2 else "") + r["frase"]


def register_mirada_routes(app):
    from flask import jsonify, request

    @app.post("/api/mirada")
    def mirada():
        reply, status = recibir(request.get_json(silent=True))
        return jsonify(reply), status
