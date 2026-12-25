"""WhatsApp por voz.

La app KnightCorp OS lee las notificaciones de WhatsApp del móvil (NotificationListenerService) y la página del
voicebox, que corre dentro de la app, las pasa aquí (POST /api/whatsapp/nuevos). PREX pregunta «¿te lo leo?» con la
cola de avisos (una oferta, como el asiento) y con un sí lo lee. Después pregunta «¿quieres contestar?» y «¿qué le digo?»
(o «contéstale que…» de una vez), repite el texto y solo se envía con otro sí: la página llama a la app, que contesta con el botón «Responder» de la propia notificación.

Solo responder, no escribir a quien no ha escrito. Todo en memoria; el texto de los mensajes no va al log.
"""
import difflib
import json
import logging
import os
import re
import sys
import threading
import time
import unicodedata
from app.prex_casa import casa

logger = logging.getLogger("app.main")

AGRUPAR_S = 60            # otro mensaje del mismo chat en este tiempo no se vuelve a anunciar: se lee junto
DILE_S = 10 * 60          # «dile que…» (que sirve para más cosas) solo es WhatsApp poco después de un mensaje
RESPONDER_S = 2 * 3600    # «contéstale», «responde a Marta»: cualquier chat de las últimas dos horas
DIALOGO_S = 90            # «¿quieres contestar?» y «¿qué le digo?» esperan respuesta este tiempo
MAX_TEXTO = 600

_lock = threading.Lock()
_chats = {}               # key -> {"nombre", "grupo", "sin_leer": [(nombre, texto)], "anunciado": t}
_vistos = []              # ids ya recibidos (los últimos 500)
_estado = {"texto": "", "t": 0.0}   # lo que dice la app: permiso, conectado y contadores
_ultimo = {}              # {"key", "t"}: el chat al que se refiere «contéstale» (es del móvil: vale en los tres perfiles)
_dialogo = {}             # perfil -> {"paso": "contestar" | "dictado", "key", "t"}
_fichero = None           # claves y nombres (sin texto) para poder contestar tras reiniciar PREX; lo pone register_routes


def _plano(s):
    s = unicodedata.normalize("NFD", str(s or "").lower())
    return "".join(c for c in s if unicodedata.category(c) != "Mn").strip()


def _limpio(s, n=80):
    return re.sub(r"\s+", " ", str(s or "")).strip()[:n]


def _nombre(s):
    """El nombre como se dice: «MARTA .....» → «Marta»."""
    s = re.sub(r"[\s.·_*~-]+$", "", _limpio(s))
    return s.title() if s.isupper() and len(s) > 3 else s


def recibir(mensajes, now=None):
    """Mensajes nuevos de la app: [{"id", "key", "nombre", "grupo", "texto"}]. Devuelve las keys a anunciar."""
    now = time.time() if now is None else now
    anunciar = []
    with _lock:
        for m in mensajes or []:
            if not isinstance(m, dict):
                continue
            # The key goes back to the app as it came: WhatsApp's has a line break inside, and cleaning it
            # would make the reply miss its notification.
            mid, key = str(m.get("id") or "")[:500], str(m.get("key") or "")[:500]
            texto = _limpio(m.get("texto"), MAX_TEXTO)
            nombre = _nombre(m.get("nombre")) or "alguien"
            if not mid or not key or not texto or mid in _vistos:
                continue
            _vistos.append(mid)
            del _vistos[:-500]
            c = _chats.setdefault(key, {"nombre": nombre, "grupo": "", "sin_leer": [], "anunciado": 0.0})
            c["grupo"] = _nombre(m.get("grupo"))
            if not c["grupo"]:
                c["nombre"] = nombre
            c["sin_leer"].append((nombre, texto))
            del c["sin_leer"][:-10]
            if now - c["anunciado"] > AGRUPAR_S and key not in anunciar:
                c["anunciado"] = now
                anunciar.append(key)
    return anunciar


def pregunta(key):
    """{"prex", "kitt", "karr"}: el aviso que pregunta si se lee."""
    with _lock:
        c = _chats.get(key)
        if not c:
            return None
        n = len(c["sin_leer"])
        quien = c["sin_leer"][-1][0] if c["grupo"] else c["nombre"]
        grupo = c["grupo"]
    de = f"de {quien}" + (f" en el grupo {grupo}" if grupo else "")
    uno = n == 1
    if uno:
        return {"prex": f"Tienes un mensaje {de}. ¿Te lo leo?",
                "kitt": casa(f"%CONDUCTOR%, ha llegado un mensaje {de}. ¿Quieres que te lo lea?"),
                "karr": f"Mensaje {de}. ¿Lo leo o lo ignoras?"}
    return {"prex": f"Tienes {n} mensajes {de}. ¿Te los leo?",
            "kitt": casa(f"%CONDUCTOR%, han llegado {n} mensajes {de}. ¿Quieres que te los lea?"),
            "karr": f"{n} mensajes {de}. ¿Los leo o los ignoras?"}


def marcar(perfil, key, now=None):
    """El chat al que se referirá «contéstale» (anunciado o leído)."""
    now = time.time() if now is None else now
    with _lock:
        if key not in _chats:
            return
        _chats[key]["t"] = now
        _ultimo.update(key=key, t=now)
        datos = [{"key": k, "nombre": c["nombre"], "grupo": c["grupo"], "t": c.get("t", 0)}
                 for k, c in _chats.items() if now - c.get("t", 0) <= RESPONDER_S]
    if _fichero:
        # Kept across a restart of PREX, so «envíale…» still has somebody to go to.
        try:
            tmp = f"{_fichero}.tmp"
            with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as fh:
                json.dump(datos, fh, ensure_ascii=False)
            os.replace(tmp, _fichero)
        except OSError:
            logger.exception("WhatsApp: no se pudo guardar la lista de chats")


def _recuperar(now=None):
    now = time.time() if now is None else now
    try:
        with open(_fichero) as fh:
            datos = json.load(fh)
    except (OSError, ValueError):
        return
    with _lock:
        for d in datos:
            if now - d.get("t", 0) <= RESPONDER_S and d["key"] not in _chats:
                _chats[d["key"]] = {"nombre": d["nombre"], "grupo": d["grupo"], "sin_leer": [], "anunciado": 0.0, "t": d["t"]}
                if d["t"] >= _ultimo.get("t", 0):
                    _ultimo.update(key=d["key"], t=d["t"])


def _quien(key):
    c = _chats.get(key) or {}
    return c.get("grupo") or c.get("nombre") or ""


def _a_quien(key):
    c = _chats.get(key) or {}
    return f"en el grupo {c['grupo']}" if c.get("grupo") else f"a {c.get('nombre', '')}"


def leer(perfil, key, now=None, preguntar=True):
    """«Laura dice: … ¿Quieres contestar a Laura?». Vacía lo pendiente de ese chat."""
    now = time.time() if now is None else now
    with _lock:
        c = _chats.get(key)
        if not c or not c["sin_leer"]:
            return "Ya no tengo ese mensaje."
        partes, previo = [], None
        for nombre, texto in c["sin_leer"]:
            texto = texto if re.search(r"[.!?…]$", texto) else texto + "."
            partes.append(texto if nombre == previo else f"{nombre} dice: {texto}")
            previo = nombre
        c["sin_leer"] = []
        grupo = c["grupo"]
    marcar(perfil, key, now)
    dicho = (f"En el grupo {grupo}. " if grupo else "") + " ".join(partes)
    if preguntar:
        # PREX leads, no phrase to remember.
        _dialogo[perfil] = {"paso": "contestar", "key": key, "t": now}
        dicho += f" ¿Quieres contestar {_a_quien(key)}?"
    return dicho


_SI = re.compile(r"^(si|vale|venga|claro|ok|okay|dale|adelante|leelo|leemelo|lee|leelos|leemelos|a ver|por favor|porfa)"
                 r"(\s+(si|vale|venga|claro|leelo|leemelo|lee|leelos|leemelos|por favor|porfa|gracias|ya))*$")
_NO = re.compile(r"^(no|nop|ahora no|luego|despues|mas tarde|dejalo|ignoralo|ignoralos|paso|mejor no)\b")


def resolver_oferta(perfil, oferta, texto, now=None):
    """Respuesta a «¿te lo leo?»: lo que hay que decir, o None si no era una respuesta."""
    t = re.sub(r"[^\w\s]", " ", _plano(texto))
    t = re.sub(r"\s+", " ", t).strip()
    if _NO.match(t) and len(t.split()) <= 5:
        return {"prex": "Vale, luego.", "kitt": casa("De acuerdo, %CONDUCTOR%. Queda guardado."),
                "karr": "Como quieras. Que espere."}.get(perfil, "Vale.")
    if _SI.match(t):
        return leer(perfil, oferta.get("key"), now)
    if len(t) <= 2 and not oferta.get("repetida"):
        # A clipped «sí» can arrive as «T». Asked once more.
        from app import prex_ofertas
        prex_ofertas.ofrecer(perfil, dict(oferta, repetida=True), now)
        return "No te he entendido. ¿Te lo leo?"
    return None


_PREFIJO = r"^(?:(?:pues|vale|venga|ok|y|si|no|eh|oye|prex|kitt|karr|por favor)[\s,.]+)*"
# «envíale», «contéstale»: se lo dice a alguien; nunca es un destino ni otra cosa. Sin chat, se dice que no hay.
_SIN_CHAT = "Ahora no tengo ningún WhatsApp al que contestar. Cuando llegue uno te aviso, y entonces sí puedo."
_FUERTE = re.compile(_PREFIJO + r"(?:(?:quiero|quisiera|puedes|podrias|me gustaria)\s+)?(?:contestale|contestarle|respondele|responderle|"
                     r"enviale|enviarle|mandale|mandarle|escribele|escribirle|"
                     r"(?:(?:envi|mand|escrib|pon)\w*)\s+(?:(?:un|otro|el|este)\s+)?(?:mensaje|whatsapp|wasap|guasap)(?:\s+(?:de|por)\s+(?:whatsapp|wasap|guasap))?|"
                     r"(?:contesta|contestar|responde|responder)\s+(?:a[l]?\s+|el\s+|la\s+)*(?:ultimo\s+)?(?:mensaje|whatsapp|wasap|guasap))\b[\s:,.]*")
_DEBIL = re.compile(_PREFIJO + r"(?:quiero\s+)?(?:contesta|contestar|responde|responder|dile|decirle|ponle)\b[\s:,.]*")
# «Responde Marta», «responder no»: sin ningún chat tampoco va al modelo (contestó que no puede usar WhatsApp).
_SUELTO = re.compile(_PREFIJO + r"(?:quiero\s+)?(?:contesta|contestar|responde|responder)\s+(?!a?\s*(?:mi|mis|la|las|el|los|esta|esto|eso|bien|"
                     r"si|con|en|por|cuando|como|solo|me|rapido|ya)\b)\w+")
# Parakeet escribe «Contéstale» en inglés: «Contest that ya voy».
_MAL_OIDO = re.compile(r"^((?:\w+[\s,.]+){0,2}?)(?:contest(?:ed)?\s+(?:that|the|a\s+la|ale|alle|le|lay)|contesta\s+le|contestela)\b", re.I)
_NO_ES = re.compile(r"\b(coche|navegador|tesla|gps|ubicacion|destino|forja|prexpilot|guardian|kitt|karr|prex)\b")
# Lo que dice el modelo local sobre mensajes es siempre inventado: nunca los ve. «El mensaje de Marta es que te ha
# mandado un par de fotos del nuevo circuito de pruebas».
_INVENTA = re.compile(
    r"\b(?:el|los|un|otro) (?:ultimos? |nuevos? )?mensajes? de (?!(?:error|avisos?|alertas?|guardian|texto|despedida|diagnostico|control|software|estado|red|bus|can|la|las|los|un|una|que)\b)\w+"
    r"|\b(?:te|os) (?:ha|han) (?:enviado|mandado|escrito|llegado|dejado)\b[^.]{0,30}\b(?:mensajes?|whatsapps?)\b"
    r"|\b(?:hay|tienes|veo) (?:un|algun|unos|varios|dos|tres|\d+) (?:nuevos? )?(?:mensajes?|whatsapps?)\b(?! (?:de (?:error|aviso|alerta|guardian)))"
    r"|\bmensaje (?:ha sido |esta |fue )?enviado\b|\bel mensaje (?:es|dice|pone)\b|\bhe (?:enviado|mandado) (?:el|tu|un) (?:mensaje|whatsapp)\b"
    r"|\bno (?:puedo|tengo|soy)\b[^.]{0,60}\bwhatsapp\b")


def inventa_mensaje(respuesta):
    return bool(_INVENTA.search(re.sub(r"\s+", " ", re.sub(r"[^\w\s.]", " ", _plano(respuesta)))))


def respuesta_honesta(language="es"):
    if str(language).startswith("en"):
        return "I have no message to read you. When a WhatsApp comes in I'll tell you, and then I can read it or reply."
    return "No tengo ningún mensaje que leerte. Cuando entre un WhatsApp te aviso, y entonces puedo leértelo o contestar."


_CANCELA = re.compile(r"^(?:(?:no|vale|pues|mejor)\s+)*(?:nada|cancela|cancelalo|dejalo|olvidalo|dejalo estar|no envies nada)$")


def _parecido(a, b):
    return a == b or (len(a) >= 4 and difflib.SequenceMatcher(None, a, b).ratio() >= 0.6)


def _destinatario(resto, now):
    """(key o None, texto sin el destinatario, nombre dicho que no se conoce o None)."""
    plano = _plano(resto)
    m = re.match(r"(?:(?:al?|el|la|de)\s+)*(?:ultimo\s+)?(?:mensaje|whatsapp|wasap|guasap)\b[\s:,.]*", plano)
    if m:
        resto, plano = resto[m.end():], plano[m.end():]
    with _lock:
        vivos = sorted(((c.get("t", 0), k) for k, c in _chats.items() if now - c.get("t", 0) <= RESPONDER_S), reverse=True)
        nombres = [(k, (_plano(_quien(k)).split() or [""])[0]) for _, k in vivos]
    m = re.match(r"(?P<a>(?:a|de)\s+)?(?P<n>\w+)(?P<sep>[\s.,:;]+|$)", plano)
    if m:
        for k, n in nombres:
            # «a Marca» is Marta misheard; without «a» only the exact name, or a word of the message would match.
            if n and (_parecido(m.group("n"), n) if m.group("a") else m.group("n") == n):
                return k, resto[m.end():], None
        dicho = resto[m.start("n"):m.end("n")]
        if m.group("a") and dicho[:1].isupper() and re.match(r"(?:que\b|diciendo\b|$)", plano[m.end():]):
            return None, resto[m.end():], dicho
    return (_ultimo.get("key") if _ultimo.get("key") in [k for k, _ in nombres] else None), resto, None


def _cuerpo(resto):
    m = re.match(r"(?:(?:que|diciendo que|diciendole que|esto|lo siguiente)\b[\s:,.]*)", _plano(resto))
    t = (resto[m.end():] if m else resto).strip(" .,:;")
    return (t[0].upper() + t[1:])[:MAX_TEXTO] if t else ""


def _recortado(texto):
    """El texto sin tildes de _plano mide lo mismo que este: se puede cortar uno con los índices del otro."""
    return unicodedata.normalize("NFC", re.sub(r"[¡¿«»\"]", "", str(texto or ""))).strip()


def atender(perfil, texto, now=None):
    """Todo lo que es contestar un WhatsApp. None si la frase no va de eso; {"decir": …} o {"confirmar": {…}}."""
    now = time.time() if now is None else now
    original = _MAL_OIDO.sub(r"\1Contéstale", _recortado(texto))
    plano = _plano(original)
    solo = re.sub(r"\s+", " ", re.sub(r"[^\w\s]", " ", plano)).strip()
    d = _dialogo.pop(perfil, None)
    if d and now - d["t"] > DIALOGO_S:
        d = None

    def dictar(key):
        _dialogo[perfil] = {"paso": "dictado", "key": key, "t": now}
        marcar(perfil, key, now)
        return {"decir": f"¿Qué le digo {_a_quien(key)}?"}

    def confirmar(key, cuerpo):
        marcar(perfil, key, now)
        return {"confirmar": {"key": key, "nombre": _quien(key), "texto": cuerpo}}

    if re.search(r"\b(?:revis|mir|le|busc|ver|abr|comprueb)\w*\s+(?:(?:si|hay|el|los|algun|ultimos?|un)\s+)*mensajes?\s+de\s+\w+", plano) \
            and not _NO_ES.search(plano):
        # «Revisa los mensajes de Marta»: never to the model, which would make one up.
        return {"decir": consultar(perfil, "lee los mensajes", now)}
    m, fuerte = _FUERTE.match(plano), True
    if not m:
        m, fuerte = _DEBIL.match(plano), bool(_SUELTO.match(plano))
    if d and d["paso"] == "dictado":
        if _CANCELA.match(solo):
            return {"decir": "Vale, no envío nada."}
        if len(solo) <= 1:
            return dictar(d["key"])
        # What he dictates is the message, whatever it says; only «dile que…» and the name are taken off.
        resto = original[m.end():] if m else original
        key, sin_nombre, otro = _destinatario(resto, now) if m else (None, resto, None)
        cuerpo = _cuerpo(sin_nombre if key and not otro else resto)
        return confirmar(d["key"], cuerpo) if cuerpo else dictar(d["key"])
    if m and not _NO_ES.search(plano):
        reciente = d or (_ultimo and now - _ultimo["t"] <= DILE_S)
        if fuerte or reciente:
            key, resto, otro = _destinatario(original[m.end():], now)
            if otro:
                ultimo = _quien(_ultimo.get("key"))
                return {"decir": f"No tengo ningún mensaje reciente de {otro}, y solo puedo contestar a quien me ha escrito."
                                 + (f" El último es de {ultimo}." if ultimo else "")}
            if key is None:
                return {"decir": _SIN_CHAT}
            cuerpo = _cuerpo(resto)
            return confirmar(key, cuerpo) if cuerpo else dictar(key)
    if d:   # «¿Quieres contestar?»
        if _SI.match(solo) or re.match(r"^(si\s+)?(quiero|contesta|responde)\w*$", solo):
            return dictar(d["key"])
        if _NO.match(solo) and len(solo.split()) <= 5:
            return {"decir": "Vale."}
        if len(solo) <= 1 and not d.get("repetida"):
            _dialogo[perfil] = dict(d, repetida=True, t=now)
            return {"decir": f"No te he entendido. ¿Quieres contestar {_a_quien(d['key'])}?"}
    if re.match(r"^((si|vale|venga|pues|por favor) )*(leelo|leemelo|leelos|leemelos|lee|leeme)( otra vez| por favor)?$", solo):
        return {"decir": consultar(perfil, "lee los mensajes", now)}
    r = consultar(perfil, texto, now)
    if not r and re.search(r"\b(whats?app?|wasap|guasap)\b", solo) and len(solo.split()) <= 9 and not _NO_ES.search(plano):
        # «No, es un mensaje de WhatsApp»: se ofrece el chat que haya en vez de dejar que el modelo diga que no puede.
        key = _ultimo.get("key") if now - _ultimo.get("t", 0) <= RESPONDER_S else None
        if key not in _chats:
            return {"decir": _SIN_CHAT}
        _dialogo[perfil] = {"paso": "contestar", "key": key, "t": now}
        return {"decir": f"El último WhatsApp es de {_quien(key)}. ¿Quieres contestar {_a_quien(key)}?"}
    return {"decir": r} if r else None


_HAY = re.compile(r"\b(hay|tengo|ha llegado|han llegado|me han|lee|leeme|leemelo|leer|mira|revisa|algun|nuevos?)\b.*"
                  r"\b(mensajes?|whatsapps?|wasaps?|guasaps?)\b")


def consultar(perfil, texto, now=None):
    """«¿Hay algún mensaje?», «léeme los mensajes» → lo que se dice, o None si no lo pregunta."""
    from app import prex_ofertas
    t = _plano(texto)
    if not _HAY.search(t) or re.search(r"\b(error|guardian|alertas?|averia|prexpilot|coche|tessie|tesla)\b", t):
        return None
    with _lock:
        keys = [k for k, c in _chats.items() if c["sin_leer"]]
        estado = _estado["texto"]
    if keys:
        prex_ofertas.olvidar(perfil)
        return " ".join(leer(perfil, k, now, preguntar=k == keys[-1]) for k in keys)
    if _ultimo and (time.time() if now is None else now) - _ultimo["t"] <= DILE_S:
        return f"No hay ninguno nuevo. El último era de {_quien(_ultimo['key'])}."
    if not estado:
        return "No me ha llegado ninguno desde que arranqué."
    if "permiso=false" in estado:
        return "No puedo verlos: falta el permiso de acceso a notificaciones en el móvil."
    if "conectado=false" in estado:
        return "No puedo verlos: Android no ha conectado el lector de notificaciones."
    return "No me ha llegado ningún WhatsApp nuevo."


def register_routes(app):
    from pathlib import Path
    from flask import jsonify, request
    global _fichero
    if not app.config.get("TESTING") and "PYTEST_CURRENT_TEST" not in os.environ and "pytest" not in sys.modules:
        _fichero = str(Path(__file__).resolve().parents[2] / "server-data" / "whatsapp_chats.json")
        _recuperar()

    @app.post("/api/whatsapp/nuevos")
    def whatsapp_nuevos():
        data = request.get_json(silent=True) or {}
        estado = _limpio(data.get("estado"), 200)
        if estado and estado != _estado["texto"]:
            logger.info("WhatsApp, estado de la app: %s", estado)
            _estado.update(texto=estado, t=time.time())
        keys = recibir(data.get("mensajes") or [])
        from app import prex_avisos_ruta
        for key in keys:
            texto = pregunta(key)
            if texto:
                with _lock:
                    c = _chats.get(key, {})
                    logger.info("WhatsApp: %d mensaje(s) de %s", len(c.get("sin_leer", [])), c.get("grupo") or c.get("nombre"))
                prex_avisos_ruta.announce(texto, oferta={"tipo": "whatsapp", "key": key})
        return jsonify({"ok": True, "anunciados": len(keys)})
