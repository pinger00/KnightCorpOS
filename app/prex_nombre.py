"""El asistente se llama como el coche.

Dentro del programa su nombre es siempre «PREX»: reglas, memoria y perfiles no cambian. Aquí se traduce en los bordes:
entra() pasa lo que se oye o escribe («Halcón, sube la música») a «PREX», y sale() pone el nombre del coche en lo que se
dice, se enseña o se le cuenta al modelo. El nombre sale de casa.json (coche.nombre: lo que se escribe en el asistente
de instalación o el que tenga el coche en Tessie) y se afina en /nombre: cómo suena y cómo lo oye el reconocimiento de voz. Sin él, o si es KITT o KARR, que ya son otros perfiles, queda PREX.
"""
import json
import os
import re
import unicodedata
from difflib import SequenceMatcher

import requests

from app.prex_casa import CASA

_VALIDO = re.compile(r"[^\W_](?:[^\W_]|[ '\-](?=[^\W_])){1,23}")
_PREX = re.compile(r"\bPREX\b")
_VOCATIVO = r"(?:oye|hola|hey|eh|vale|gracias|buenos días|buenas tardes|buenas noches|con|eres|soy|llamas)"
_PRIMERO = re.compile(rf"^(\W*(?:{_VOCATIVO},? )?)([^\W\d_][\w' \-]{{2,24}}?),", re.IGNORECASE)
_CORRIENTES = set("""oye hola hey vale gracias bueno bien pues mira dime que como cuando donde quien porque pero para por favor esto eso
este esta ese esa una uno los las del con sin mas muy hoy ayer ahora luego aqui alli todo nada si no the and you for what kitt kit karr prex""".split())


def _plano(texto):
    return "".join(c for c in unicodedata.normalize("NFD", texto) if not unicodedata.combining(c))


def _elegir(nombre):
    nombre = str(nombre or "").strip()
    corto = _plano(nombre).lower()
    if not _VALIDO.fullmatch(nombre) or not re.search(r"[^\W\d_]", nombre) or corto in ("prex", "kitt", "kit", "karr", "car"):
        return "PREX"
    return nombre


def _limpio(texto):
    return re.sub(r"[^\w]+", " ", _plano(str(texto or "")).lower()).strip()


def _flojo(texto):
    """El nombre con o sin acentos."""
    letra = {"a": "[aáà]", "e": "[eéè]", "i": "[iíï]", "o": "[oóò]", "u": "[uúü]", "n": "[nñ]"}
    return "".join(letra.get(c, letra.get(c.lower(), "").upper() if c.isupper() and c.lower() in letra else re.escape(c))
                   for c in _plano(texto))


def _patron(nombre, oido=()):
    """El nombre con mayúscula vale en cualquier sitio. En minúscula, y las otras formas en que se oye, solo cuando se
    le está llamando (al empezar la frase o tras «oye», «hola»…): pueden ser palabras corrientes («Rayo», «al con»)."""
    bien = _flojo(nombre)
    formas = "|".join(sorted({r"\W+".join(_flojo(x) for x in _limpio(f).split()) for f in (nombre, *oido) if _limpio(f)}, key=len, reverse=True))
    return re.compile(rf"\b(?:{bien}|{bien.upper()})\b|(?:^|(?<=[.!?¡¿] )|(?<=[¡¿]))(?i:{formas})\b(?=\s*,|\s*$)"
                      + (rf"|^(?i:{'|'.join(r'\W+'.join(_flojo(x) for x in _limpio(f).split()) for f in oido if _limpio(f))})\b" if any(map(_limpio, oido)) else "")
                      + rf"|\b(?i:({_VOCATIVO}),? (?:{formas}))\b")


NOMBRE, OIDO, DICHO, _OIDO = "PREX", [], "", None


def _cargar(coche):
    global NOMBRE, OIDO, DICHO, _OIDO
    NOMBRE = _elegir(coche.get("nombre"))
    OIDO = [x for x in coche.get("oido") or [] if vale_oido(x)] if NOMBRE != "PREX" else []
    DICHO = coche.get("dicho") or ""
    _OIDO = _patron(NOMBRE, OIDO)


def vale_oido(texto):
    """Una forma oída sirve si no es una palabra con la que se empieza cualquier frase."""
    limpio = _limpio(texto)
    return 3 <= len(limpio) <= 30 and limpio not in _CORRIENTES and len(limpio.split()) <= 4


def propio():
    return NOMBRE != "PREX"


def _parecido(m):
    """«Falcón, …» por «Halcón, …»: lo primero de la frase, antes de una coma y casi igual que el nombre."""
    dicho, nombre = _limpio(m[2]), _limpio(NOMBRE)
    if len(nombre) < 4 or dicho in _CORRIENTES or SequenceMatcher(None, dicho, nombre).ratio() < 0.75:
        return m[0]
    return f"{m[1] or ''}PREX,"


def entra(texto):
    if not propio() or not isinstance(texto, str):
        return texto
    nuevo = _OIDO.sub(lambda m: f"{m[1]} PREX" if m[1] else "PREX", texto)
    return _PRIMERO.sub(_parecido, nuevo) if nuevo == texto else nuevo


def sale(texto):
    if not propio() or not isinstance(texto, str):
        return texto
    texto = texto.replace("PREX, Proyecto Robótico Eléctrico X:", "PREX:")   # las siglas solo son de PREX
    return _PREX.sub(lambda m: NOMBRE, texto)


def habla(texto):
    """Como sale(), pero para la voz: el nombre escrito como suena, si así se ha dicho en /nombre."""
    return _PREX.sub(lambda m: DICHO, texto) if propio() and DICHO and isinstance(texto, str) else sale(texto)


def _leer_casa(prex_casa):
    try:
        datos = json.loads(prex_casa.FICHERO.read_text(encoding="utf-8"))
        return datos if isinstance(datos, dict) else {}
    except FileNotFoundError:
        return {}


def _escribir_casa(prex_casa, datos):
    nuevo = prex_casa.FICHERO.with_suffix(".nuevo")
    prex_casa.FICHERO.parent.mkdir(parents=True, exist_ok=True)
    with open(os.open(nuevo, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w", encoding="utf-8") as f:
        json.dump(datos, f, ensure_ascii=False)
    os.replace(nuevo, prex_casa.FICHERO)


def guardar_voz_kitt(voz):
    """La voz de KITT en castellano, «a» o «b»: a casa.json, y vale desde este momento."""
    from app import prex_casa
    if voz not in ("a", "b"):
        raise ValueError("La voz de KITT es la A o la B.")
    _escribir_casa(prex_casa, {**_leer_casa(prex_casa), "voz_kitt": voz})
    prex_casa.CASA["voz_kitt"] = voz


def guardar(nombre, oido=(), dicho=""):
    """Desde la página /nombre: a casa.json, y vale desde este momento."""
    from app import prex_casa
    nombre = re.sub(r"\s+", " ", str(nombre or "")).strip()
    if nombre and _elegir(nombre) == "PREX" and _plano(nombre).lower() != "prex":
        raise ValueError("Ese nombre no vale: de 2 a 24 letras o números, y que no sea KITT ni KARR, que ya son otros.")
    datos = _leer_casa(prex_casa)
    coche = datos["coche"] if isinstance(datos.get("coche"), dict) else {}
    coche.update(nombre=nombre, oido=list(dict.fromkeys(_limpio(x) for x in oido if vale_oido(x)))[:20], dicho=prex_casa._corto(dicho, 60))
    datos["coche"] = coche
    _escribir_casa(prex_casa, datos)
    _cargar(prex_casa._coche(coche))


def _escuchar(audio, idioma):
    """Lo que entiende cada oído cuando se dice el nombre, sin arreglarlo."""
    formas = []
    from app import prex_parakeet
    if prex_parakeet.enabled() and idioma in prex_parakeet.LANGUAGES:
        formas.append(prex_parakeet.transcribe_checked(audio, idioma)[0])
    try:
        from app.prex_realtime import FASTER_WHISPER_URL
        r = requests.post(f"{FASTER_WHISPER_URL}/transcribe", files={"file": ("nombre.webm", audio, "audio/webm")}, data={"language": idioma}, timeout=60)
        formas.append(str(r.json().get("text") or "") if r.ok else "")
    except (requests.RequestException, ValueError):
        pass   # sin el segundo oído, vale con el primero
    return [f for f in dict.fromkeys(_limpio(x) for x in formas) if f]


def al_modelo(messages, tools=None):
    """Copia de los mensajes y las herramientas con el nombre del coche."""
    if not propio():
        return messages, tools

    def cambia(x):
        if isinstance(x, str):
            return sale(x)
        if isinstance(x, list):
            return [cambia(y) for y in x]
        if isinstance(x, dict):   # las imágenes van como están
            return {k: v if k in ("image_url", "role", "id", "name") else cambia(v) for k, v in x.items()}
        return x
    return cambia(messages), cambia(tools)


def del_modelo(trozos):
    """Lo que dicta el modelo, con el nombre de dentro. Se guarda lo que aún puede ser medio nombre."""
    if not propio():
        yield from trozos
        return
    resto, corte = "", len(NOMBRE) + 1
    for trozo in trozos:
        resto += trozo
        listo = resto[:-corte]
        i = max(listo.rfind(" "), listo.rfind("\n"))
        if i > 0 and not (" " in NOMBRE and NOMBRE[0] in resto[max(0, i - corte):i]):
            yield entra(resto[:i + 1])
            resto = resto[i + 1:]
    if resto:
        yield entra(resto)


def _cambiar(datos, clave, f):
    if isinstance(datos, dict) and isinstance(datos.get(clave), str):
        datos[clave] = f(datos[clave])


_cargar(CASA["coche"])


def registrar(app):
    """Se registra antes que nadie: sus cambios en la respuesta son los últimos."""
    from flask import jsonify, render_template, request

    @app.context_processor
    def nombre_en_las_paginas():
        return {"nombre_asistente": NOMBRE}

    @app.get("/nombre")
    def pagina_del_nombre():
        return render_template("nombre.html", nombre="" if not propio() else NOMBRE, oido=OIDO, dicho=DICHO, voz_kitt=CASA["voz_kitt"])

    @app.post("/api/voz-kitt")
    def elegir_voz_de_kitt():
        try:
            guardar_voz_kitt((request.get_json(silent=True) or {}).get("voz"))
        except (ValueError, OSError) as exc:
            return jsonify({"ok": False, "error": str(exc)}), 400
        return jsonify({"ok": True, "voz": CASA["voz_kitt"]})

    @app.post("/api/nombre")
    def guardar_nombre():
        d = request.get_json(silent=True) or {}
        try:
            guardar(d.get("nombre"), d.get("oido") if isinstance(d.get("oido"), list) else [], d.get("dicho"))
        except (ValueError, OSError) as exc:
            return jsonify({"ok": False, "error": str(exc)}), 400
        return jsonify({"ok": True, "nombre": NOMBRE, "oido": OIDO})

    @app.post("/api/nombre/oir")
    def oir_nombre():
        audio = request.files.get("file")
        audio = audio.read(4_000_000) if audio else b""
        if len(audio) < 500:
            return jsonify({"ok": False, "error": "No ha llegado sonido."}), 400
        from app.prex_idiomas import codigo
        try:
            formas = _escuchar(audio, codigo(request.form.get("language")))
        except Exception as exc:   # un audio que no se puede leer
            app.logger.warning("Nombre: no se pudo escuchar (%s)", type(exc).__name__)
            return jsonify({"ok": False, "error": "No se ha podido escuchar la grabación."}), 422
        return jsonify({"ok": True, "formas": [{"texto": f, "vale": vale_oido(f)} for f in formas]})

    @app.before_request
    def oir_su_nombre():
        if not propio():
            return
        if request.path == "/api/lmstudio/chat":
            datos = request.get_json(silent=True)   # Flask guarda este mismo objeto para los demás
            _cambiar(datos, "text", entra)
            for turno in (datos.get("history") or []) if isinstance(datos, dict) and isinstance(datos.get("history"), list) else []:
                _cambiar(turno, "content", entra)
                _cambiar(turno, "text", entra)

    @app.after_request
    def decir_su_nombre(response):
        if not propio():
            return response
        if response.mimetype == "text/html" and not response.is_streamed and not request.path.startswith("/api/"):
            response.set_data(sale(response.get_data(as_text=True)))
        elif request.path in ("/api/lmstudio/chat", "/api/avisos", "/api/idiomas", "/api/realtime/tool") or request.path.startswith("/api/memoria"):
            if response.is_streamed and response.mimetype == "application/x-ndjson":
                dentro = response.response
                response.response = (sale(t.decode("utf-8") if isinstance(t, bytes) else t) for t in dentro)
            elif not response.is_streamed and response.is_json:
                texto = json.dumps(response.get_json(silent=True), ensure_ascii=False)
                response.set_data(sale(texto))
        return response
