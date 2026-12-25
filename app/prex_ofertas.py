"""Memoria inmediata de PREX y sus ofertas.

- ahora(campos): una línea con lo que el coche mide en este momento (CAN de la panda vía la app, Tessie), común a los
  tres perfiles porque son datos, no recuerdos.
- Ofertas: una pregunta que PREX hace por su cuenta queda pendiente SOLO para el perfil que la dijo (cada perfil
  es independiente, no se mezclan recuerdos) durante VIGENCIA_S. Una respuesta corta («sí», «al dos», «no») la
  resuelve sin pasar por el modelo; cualquier otra frase la descarta.
- Asiento: al empezar un viaje (vuelve el CAN tras VIAJE_GAP_S), si dentro hace ASIENTO_MAX_C o menos y el asiento
  está apagado, una vez por viaje; con copiloto abrochado (0x201) ofrece los dos.
"""
import re
import threading
import time
import unicodedata
from app.prex_casa import casa

VIGENCIA_S = 90.0
ASIENTO_MAX_C = 10.0
VIAJE_GAP_S = 20 * 60      # sin CAN este rato: el siguiente CAN es otro viaje
OFERTA_PLAZO_S = 10 * 60   # solo se ofrece en los primeros minutos del viaje
TESSIE_MAX_S = 15 * 60     # temperatura de dentro como mucho así de vieja

_lock = threading.Lock()
_pendiente = {}            # perfil -> oferta {"tipo", "asientos", "at"}


def _plano(texto):
    t = unicodedata.normalize("NFD", str(texto or "").lower())
    t = "".join(c for c in t if unicodedata.category(c) != "Mn")
    return " ".join(re.findall(r"[a-z0-9]+", t))


def _fresco(campos, k, max_age):
    x = campos.get(k)
    if isinstance(x, dict) and x.get("v") is not None and x.get("age", 1e9) <= max_age:
        return x["v"]
    return None


# ---------- lo que el coche mide ahora ----------
def ahora(campos):
    """Línea corta con los datos vivos, o "" si no hay nada fresco."""
    p = []
    v = _fresco(campos, "speedShown", 10)
    if v is None:
        v = _fresco(campos, "speed", 10)
    if v is not None:
        p.append(f"velocidad {round(v)} km/h")
    g = _fresco(campos, "gear", 10)
    if g:
        p.append(f"marcha {g}")
    # El modo AUTO del voicebox (EPAS_eacStatus = EAC_ACTIVE por CAN) también para PREX.
    au = _fresco(campos, "steerAuto", 5)
    if au is not None:
        p.append("modo AUTO activo: PrexPilot lleva el volante" if au else casa("modo AUTO apagado: PrexPilot no toca el volante, lo lleva %CONDUCTOR%"))
    bd, bp = _fresco(campos, "beltDriver", 10), _fresco(campos, "beltPassenger", 10)
    if bd is not None:
        p.append(casa("%CONDUCTOR% con cinturón") if bd else casa("%CONDUCTOR% sin cinturón"))
    if bp is not None:
        p.append("copiloto con cinturón (hay alguien al lado)" if bp else "copiloto sin cinturón puesto")
    c, o = _fresco(campos, "cabin", TESSIE_MAX_S), _fresco(campos, "outside", TESSIE_MAX_S)
    if c is not None:
        p.append(f"dentro {round(c)} °C")
    if o is not None:
        p.append(f"fuera {round(o)} °C")
    for k, n in (("seatL", casa("asiento de %CONDUCTOR%")), ("seatR", "asiento del copiloto")):
        s = _fresco(campos, k, TESSIE_MAX_S)
        if s is not None:
            p.append(f"{n} {'apagado' if not s else f'calefacción al {s}'}")
    b = _fresco(campos, "batt", TESSIE_MAX_S)
    if b is not None:
        p.append(f"batería {round(b)} %")
    # Lo demás que el salpicadero ya sabe, corto; los avisos solo si los hay.
    r = _fresco(campos, "range", TESSIE_MAX_S)
    if r is not None:
        p.append(f"autonomía {round(r)} km")
    # Que se sepa si la velocidad la lleva el coche (crucero) o el conductor (pedal).
    st = _fresco(campos, "cruiseState", 10)
    cs = _fresco(campos, "cruiseSet", 10)
    a = f" a {round(cs)} km/h" if isinstance(cs, (int, float)) else ""
    # El «pedal» (DI_pedalPos, 0x108/0x106) NO sirve para saber si el conductor pisa: con el crucero activo marca
    # ~20 %, que es lo que pide el crucero. Tampoco sale el estado 4 (OVERRIDE): acelerando por encima del crucero
    # sigue en 2. Por eso se mira si va > 3 km/h por encima de la fijada (el crucero de Tesla frena con la
    # regeneración: cuesta abajo no se pasa tanto).
    vm = _fresco(campos, "speedShown", 10)
    if vm is None:
        vm = _fresco(campos, "speed", 10)
    if st == 2 and isinstance(cs, (int, float)) and isinstance(vm, (int, float)) and vm > cs + 3:
        st = 4
    if st == 2:
        p.append(casa(f"velocidad: la lleva el coche con el crucero{a}, no %CONDUCTOR%"))
    elif st == 3:
        p.append(casa(f"velocidad: la lleva el coche con el crucero{a}, no %CONDUCTOR% (parado detrás de otro)"))
    elif st == 4:
        p.append(casa(f"velocidad: la lleva %CONDUCTOR% con el acelerador; el crucero sigue puesto{a} y vuelve cuando suelte"))
    elif st in (0, 1):
        p.append(casa("velocidad: la lleva %CONDUCTOR% (crucero apagado") + (f", último fijado{a}" if a else "") + ")")
    elif st is not None:
        p.append(casa("velocidad: la lleva %CONDUCTOR% (crucero con fallo o cancelándose)"))
    if _fresco(campos, "visionFrozen", 10):
        p.append("AVISO: cámara de PrexPilot congelada")
    if (_fresco(campos, "planValid", 10) is False and _fresco(campos, "calStatus", 10) == 1
            and (_fresco(campos, "calPct", 10) or 0) >= 100):
        p.append("AVISO: PrexPilot sin plan")
    if _fresco(campos, "charging", TESSIE_MAX_S):
        kw = _fresco(campos, "chargeKw", TESSIE_MAX_S)
        p.append(f"cargando a {kw} kW" if kw is not None else "cargando")
    lk = _fresco(campos, "locked", TESSIE_MAX_S)
    if lk is not None:
        p.append("coche cerrado" if lk else "coche abierto")
    if _fresco(campos, "sentry", TESSIE_MAX_S):
        p.append("modo centinela puesto")
    if _fresco(campos, "door", TESSIE_MAX_S):
        p.append("AVISO: puerta o maletero abierto")
    tp = _fresco(campos, "tpmsMin", 120)
    if isinstance(tp, (int, float)):
        p.append(f"presión mínima de rueda {tp:.1f} bar" + (" (BAJA)" if tp < 2.6 else ""))
    if _fresco(campos, "low12v", 10):
        p.append("AVISO: batería de 12 V baja")
    return ", ".join(p)


# ---------- ofertas pendientes, una por perfil ----------
def ofrecer(perfil, oferta, now=None):
    now = time.time() if now is None else now
    with _lock:
        _pendiente[perfil] = dict(oferta, at=now)


def pendiente(perfil, now=None):
    now = time.time() if now is None else now
    with _lock:
        o = _pendiente.get(perfil)
        if o and now - o["at"] > VIGENCIA_S:
            _pendiente.pop(perfil, None)
            o = None
        return dict(o) if o else None


def alguna_viva(now=None):
    """Any profile still waiting for an answer: a second question would overwrite the first."""
    now = time.time() if now is None else now
    with _lock:
        return any(now - o["at"] <= VIGENCIA_S for o in _pendiente.values())


def olvidar(perfil):
    with _lock:
        _pendiente.pop(perfil, None)


_NUM = {"uno": 1, "una": 1, "1": 1, "dos": 2, "2": 2, "tres": 3, "3": 3}
_NO = re.compile(r"^(no|nop|nah|ahora no|dejalo|deja|tranquil[oa]|no hace falta|no gracias|paso|mejor no)\b")
# Una respuesta solo con estas palabras: «pon música» o «a qué hora llegamos» no son un sí.
_SI_PALABRAS = {"si", "vale", "venga", "claro", "ok", "okay", "dale", "adelante", "hazlo", "perfecto", "genial"}
_VOCAB = _SI_PALABRAS | set(_NUM) | {
    "por", "favor", "porfa", "gracias", "pon", "ponlo", "ponmelo", "ponme", "ponlos", "enciende", "enciendelo",
    "enciendelos", "calienta", "calientalo", "calientame", "calientalos", "al", "a", "en", "nivel", "los", "las", "el",
    "la", "de", "del", "y", "tambien", "ambos", "solo", "mio", "mi", "yo", "conductor", "copiloto", "asiento",
    "asientos", "tope", "maximo", "minimo", "flojo", "suave", "medio", "bajo", "fuerte", casa("%conductor%"), "kitt", "karr", "prex"}

_VOCAB_NO = {"no", "nop", "nah", "ahora", "dejalo", "deja", "tranquilo", "tranquila", "hace", "falta", "gracias", "paso",
             "mejor", "asi", "esta", "bien", casa("%conductor%"), "kitt", "karr", "prex", "apagado", "de", "momento", "por", "ahi"}


def respuesta(texto):
    """Respuesta corta a una oferta del asiento: {"si": bool, "nivel", "quien"} o None si no lo es."""
    t = _plano(texto)
    palabras = t.split()
    if not palabras or len(palabras) > 8:
        return None
    if _NO.match(t) and all(w in _VOCAB_NO for w in palabras):
        return {"si": False}
    if any(w not in _VOCAB for w in palabras):
        return None
    sin_dos = re.sub(r"\blos dos\b", "ambos", t).split()   # «los dos» son los dos asientos, no el nivel 2
    if not (_SI_PALABRAS & set(palabras) or set(_NUM) & set(sin_dos) or re.search(
            r"\b(pon\w*|enciende\w*|calienta\w*|tope|maximo|minimo|flojo|suave|medio|fuerte|ambos|los dos|solo|copiloto)\b", t)):
        return None
    nivel = 3
    for w in sin_dos:
        if w in _NUM:
            nivel = _NUM[w]
    if re.search(r"\b(flojo|suave|bajo|minimo)\b", t):
        nivel = 1
    elif re.search(r"\bmedio\b", t):
        nivel = 2
    quien = None
    if re.search(r"\b(los dos|ambos|tambien|los asientos)\b", t):
        quien = "ambos"
    elif re.search(r"\bcopiloto\b", t) and not re.search(r"\b(mio|yo|conductor)\b", t):
        quien = "copiloto"
    elif re.search(r"\b(solo (el )?mio|solo yo|solo a mi|conductor|el mio)\b", t):
        quien = "conductor"
    return {"si": True, "nivel": nivel, "quien": quien}


_SI_DESTINO = {"si", "vale", "venga", "claro", "ok", "okay", "dale", "exacto", "correcto", "eso", "vamos", "alli",
               "ahi", "efectivamente", "afirmativo", "yes", "yeah", "yep"}
_VOCAB_DESTINO = _SI_DESTINO | {"por", "favor", "gracias", casa("%conductor%"), "kitt", "karr", "prex", "a", "casa", "pon", "ponlo",
                                "llevame", "navega", "es", "ahi", "alli", "como", "siempre", "de", "costumbre", "y"}


def resolver_destino(o, texto, compartir, conocidos=None):
    """«¿Vamos a X?» -> «sí»: the exact coordinates of where he parked go to the car's navigation. «¿A dónde vamos?» or
    «no, a Vic» -> a place he has really been to, read back for a «sí» (returned as {"texto", "confirmar"}).
    Anything else goes to the normal conversation."""
    t = _plano(texto)
    palabras = t.split()
    if _NO.match(t) and all(w in _VOCAB_NO for w in palabras):
        return "Vale. Si me dices a dónde, te lo pongo."
    if not o.get("coords") or not palabras or len(palabras) > 6 or not (_SI_DESTINO & set(palabras)) \
            or any(w not in _VOCAB_DESTINO for w in palabras):
        from app import prex_iniciativas as pi
        if conocidos is None:
            from app.prex_places import saved_places
            guardado = pi._leer("viajes.json", {})
            conocidos = pi.sitios_conocidos(guardado.get("viajes", []), pi._leer("sitios.json", {}).get("sitios", []),
                                            saved_places(), nombres_osm=guardado.get("nombres"))
        c = pi.buscar_conocido(texto, conocidos) if len(palabras) <= 8 else None
        if not c:
            return None
        donde = "casa" if c["nombre"] == "casa" else (
            c["nombre"] + (f", {c['calle']}" if c["calle"] and c["calle"] != c["nombre"] else ""))
        from app.prex_iniciativas import a_lugar
        frase = a_lugar(donde)
        return {"texto": f"¿{frase[0].upper() + frase[1:]}? Di sí y lo pongo en el navegador.",
                "confirmar": {"content": c["coords"], "nombre": c["nombre"]}}
    try:
        compartir(o["coords"])
    except Exception as exc:
        return f"No he podido mandarlo al navegador: {exc}"
    from app.prex_iniciativas import a_lugar
    return "Rumbo a casa." if o["nombre"] == "casa" else f"Rumbo {a_lugar(o['nombre'])}. Te lo pongo en el navegador."


def resolver(perfil, texto, poner, now=None, compartir=None):
    """Si `perfil` tiene una oferta viva y `texto` la contesta, la ejecuta con poner(asiento, nivel) y devuelve lo
    que hay que decir. None si no había oferta o el texto no es una respuesta (entonces la oferta se olvida)."""
    o = pendiente(perfil, now)
    if not o:
        return None
    if o.get("tipo") == "whatsapp":
        # «¿te lo leo?». Anything else is not an answer: dropped, and «contéstale que…» still finds the chat.
        from app import prex_whatsapp
        prex_whatsapp.marcar(perfil, o.get("key"), now)
        olvidar(perfil)
        return prex_whatsapp.resolver_oferta(perfil, o, texto, now)
    if o.get("tipo") == "destino":
        olvidar(perfil)
        if compartir is None:
            from app.prex_places import _share_in_background as compartir
        return resolver_destino(o, texto, compartir)
    r = respuesta(texto)
    olvidar(perfil)
    if r is None:
        return None
    if not r["si"]:
        return {"prex": "De acuerdo, lo dejo apagado.", "kitt": casa("Entendido, %CONDUCTOR%. Lo dejo como está."),
                "karr": "Como quieras. Tú sabrás."}.get(perfil, "De acuerdo.")
    asientos = list(o.get("asientos") or ["conductor"])
    if r["quien"] == "ambos":
        asientos = ["conductor", "copiloto"]
    elif r["quien"] in ("conductor", "copiloto"):
        asientos = [r["quien"]]
    try:
        for a in asientos:
            poner(a, r["nivel"])
    except Exception as exc:   # sin permiso, Tessie caída…: decirlo, no fingir
        return f"No he podido encender el asiento: {exc}"
    cual = "los asientos" if len(asientos) > 1 else ("el asiento del copiloto" if asientos == ["copiloto"] else "tu asiento")
    return f"Hecho: {cual} al {r['nivel']}."


# ---------- el disparador del asiento ----------
class VigiaAsiento:
    """Llamar cada pocos segundos con la foto de la fusión. Devuelve la oferta {"asientos", "textos"} una vez por
    viaje, o None."""

    def __init__(self):
        self.can_visto = None     # última vez que hubo CAN fresco
        self.inicio = None        # inicio del viaje actual
        self.ofrecido = False

    def tick(self, foto, now=None):
        now = time.time() if now is None else now
        campos = foto.get("campos", {})
        can = foto.get("fuentes", {}).get("can") or {}
        if can.get("ok"):
            if self.can_visto is None or now - self.can_visto > VIAJE_GAP_S:
                self.inicio, self.ofrecido = now, False
            self.can_visto = now
        if self.inicio is None or self.ofrecido or now - self.inicio > OFERTA_PLAZO_S or not can.get("ok"):
            return None
        dentro = _fresco(campos, "cabin", TESSIE_MAX_S)
        if dentro is None or dentro > ASIENTO_MAX_C:
            return None
        asientos = []
        if _fresco(campos, "seatL", TESSIE_MAX_S) == 0:
            asientos.append("conductor")
        if _fresco(campos, "beltPassenger", 10) and _fresco(campos, "seatR", TESSIE_MAX_S) == 0:
            asientos.append("copiloto")
        if not asientos:
            return None
        self.ofrecido = True
        return {"tipo": "asiento", "asientos": asientos, "textos": textos_asiento(round(dentro), asientos)}


def textos_asiento(grados, asientos):
    dos = len(asientos) > 1
    solo_cop = asientos == ["copiloto"]
    obj = "los asientos, el tuyo y el del copiloto" if dos else ("el asiento del copiloto" if solo_cop else "el asiento")
    return {
        "prex": f"Dentro hay {grados} grados. ¿Te caliento {obj}? Dime sí, no o a qué nivel, del uno al tres.",
        "kitt": casa(f"%CONDUCTOR%, la cabina está a {grados} grados. ¿Quieres que caliente {obj}? Puedo ponerlo del uno al tres."),
        "karr": f"Hace {grados} grados aquí dentro. ¿Caliento {obj} o prefieres pasar frío? Del uno al tres.",
    }
