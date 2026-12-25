"""Lo de cada casa: cómo se llama quien conduce y quién más suele ir en el coche.

El programa no lleva el nombre de nadie: los textos usan marcas (%CONDUCTOR%…) y casa() las cambia por lo que diga
server-data/casa.json, que es privado y lo escribe el asistente de instalación:

    {"conductor": "Alex", "personas": ["Alex", "Marta", "Laura"], "acompanante": "Laura", "llamar": {"Alejandro": "Alex"},
     "zona": {"id": "madrid", "pais": "es", "iso": ["ES-MD"], "nombre": "Madrid"},
     "coche": {"nombre": "Halcón", "modelo": "Model S", "version": "85", "ano": 2013},
     "textos": {"TALLER_PREX": "Del mantenimiento se encarga el taller de la esquina."},
     "pronunciar": {"Sean": "Shon"}, "voz_kitt": "b"}

Todo es opcional. Se lee al arrancar: un cambio pide reiniciar PREX. Sin nombre se usa el del usuario del equipo, y sin
coche, lo que dice el número de bastidor (VIN). «textos» cambia los de TEXTOS, que son los que valen para cualquiera.
"""
import getpass
import json
import logging
import os
import re
import unicodedata
from pathlib import Path

FICHERO = Path(os.getenv("PREX_CASA") or Path(__file__).resolve().parents[2] / "server-data" / "casa.json")
# Un nombre: letras, con espacios, guiones o apóstrofos dentro. Va dentro de expresiones regulares e instrucciones.
_NOMBRE = re.compile(r"[^\W\d_](?:[^\W\d_]|[ '\-](?=[^\W\d_])){0,38}")


def _nombre(valor):
    valor = str(valor or "").strip()
    return valor if _NOMBRE.fullmatch(valor) else ""


def _del_sistema():
    try:
        return _nombre(getpass.getuser().split(".")[0].capitalize()) or "Alex"
    except Exception:
        return "Alex"


# Lo que PREX cuenta de su casa. Aquí, lo que es verdad en todas; casa.json puede poner lo suyo (el taller, el primer viaje…)
TEXTOS = {
    "PILOTO_PREX": "Con acceso al CAN del coche puede llevar el volante y el crucero, siempre con %CONDUCTOR% vigilando y con las "
                   "manos en el volante. Sin ese acceso solo mira y dibuja: no conduce.",
    "PILOTO_KITT": "Sigue en pruebas:",
    "PILOTO_KARR": "Sigue en pruebas:",
    "TALLER_PREX": "Del taller y las revisiones solo sabes lo que te cuenten.",
    "TALLER_KITT": "Bonnie se jubiló. Quién te cuida ahora en el taller solo lo sabes si te lo cuentan.",
    "TALLER_KARR": "Quien te mantiene en el taller te parece un simple mecánico.",
    "MUSICA_PREX": "Si %CONDUCTOR% te pone música suya, opina de ella con franqueza.",
    "CANCION_KARR": "",
    "CONEXION": "internet",
}
_MODELOS = {"S": "Model S", "X": "Model X", "3": "Model 3", "Y": "Model Y", "C": "Cybertruck", "R": "Roadster"}
_ANOS = {letra: 2010 + i for i, letra in enumerate("ABCDEFGHJKLMNPRSTVWXY")}


def coche_de_vin(vin):
    """Modelo y año de un Tesla según su número de bastidor (posiciones 4 y 10), o {} si no lo es."""
    vin = str(vin or "").strip().upper()
    if not re.fullmatch(r"(5YJ|7SA|7G2|LRW|XP7|SFZ)[A-HJ-NPR-Z0-9]{14}", vin) or vin[3] not in _MODELOS:
        return {}
    return {"modelo": _MODELOS[vin[3]], **({"ano": _ANOS[vin[9]]} if vin[9] in _ANOS else {})}


def _corto(valor, largo=40):
    """Texto de una línea para las instrucciones: ni saltos ni marcas."""
    valor = re.sub(r"\s+", " ", str(valor or "")).strip()
    return "" if len(valor) > largo or "%" in valor else valor


def _coche(datos):
    datos = datos if isinstance(datos, dict) else {}
    vin = coche_de_vin(os.getenv("VIN"))
    ano = datos.get("ano") or vin.get("ano")
    oido = datos.get("oido") if isinstance(datos.get("oido"), list) else []
    return {"nombre": _corto(datos.get("nombre")), "oido": [x for x in map(_corto, oido[:20]) if x], "dicho": _corto(datos.get("dicho"), 60),
            "modelo": _corto(datos.get("modelo")) or vin.get("modelo", ""),
            "version": _corto(datos.get("version")), "ano": ano if isinstance(ano, int) and 2008 <= ano <= 2100 else None}


def _zona(datos):
    datos = datos if isinstance(datos, dict) else {}
    pais = str(datos.get("pais") or "").lower()
    iso = datos.get("iso") if isinstance(datos.get("iso"), list) else []
    return {"id": _corto(datos.get("id")), "pais": pais if re.fullmatch("[a-z]{2}", pais) else "",
            "iso": [str(i).upper() for i in iso][:20], "nombre": _corto(datos.get("nombre"))}


def leer(fichero=None):
    try:
        datos = json.loads(Path(fichero or FICHERO).read_text(encoding="utf-8"))
        datos = datos if isinstance(datos, dict) else {}
    except FileNotFoundError:
        datos = {}
    except (OSError, ValueError) as exc:
        logging.getLogger("app.main").warning("casa.json no se puede leer (%s): uso el nombre del equipo", exc)
        datos = {}
    conductor = _nombre(datos.get("conductor")) or _del_sistema()
    personas = [n for n in map(_nombre, datos.get("personas") or []) if n]
    if conductor not in personas:
        personas.insert(0, conductor)
    otros = [n for n in personas if n != conductor]
    llamar = {k: v for k, v in ((_nombre(a), _nombre(b)) for a, b in (datos.get("llamar") or {}).items()) if k and v}
    return {"conductor": conductor, "personas": personas, "llamar": llamar,
            "acompanante": _nombre(datos.get("acompanante")) or (otros[0] if otros else "Laura"),
            "coche": _coche(datos.get("coche")),
            "zona": _zona(datos.get("zona")),
            "voz_kitt": "b" if datos.get("voz_kitt") == "b" else "a",   # las dos voces de KITT en castellano
            "textos": {k: v for k, v in (datos.get("textos") or {}).items() if k in TEXTOS and isinstance(v, str) and len(v) <= 1000},
            "pronunciar": {k: v for k, v in ((_nombre(a), _nombre(b)) for a, b in (datos.get("pronunciar") or {}).items()) if k and v}}


def _lista(nombres):
    """«A, B y C», con la «e» que pide el castellano delante de i- («Marta e Irene»)."""
    if len(nombres) == 1:
        return nombres[0]
    y = "e" if re.match(r"h?i(?![aeou])", _plano(nombres[-1])) else "y"
    return f"{', '.join(nombres[:-1])} {y} {nombres[-1]}"


def _plano(texto):
    return unicodedata.normalize("NFKD", texto.lower()).encode("ascii", "ignore").decode()


CASA = leer()
CONDUCTOR = CASA["conductor"]
PERSONAS = CASA["personas"]
LLAMAR = CASA["llamar"]       # nombre completo -> cómo le gusta que le llamen
PRONUNCIAR = CASA["pronunciar"]


def _marcas_coche(c):
    modelo = f"Tesla {c['modelo']}".strip()
    ano = f" de {c['ano']}" if c["ano"] else ""
    con = f"{modelo} {c['version']}".strip()
    # «Model S85», como se dice, si la versión es un número
    dicho = f"{modelo}{c['version']}" if c["version"][:1].isdigit() and c["modelo"] == "Model S" else con
    return {"%COCHE%": con + ano, "%COCHE_DICHO%": dicho + ano, "%COCHE_SIN_ANO%": con, "%COCHE_SIN_VERSION%": modelo + ano,
            "%UN_COCHE%": f"un coche de {c['ano']}" if c["ano"] else "este coche",
            "%COCHE_NOMBRE%": " El coche se llama «PREX»." if c["nombre"] else ""}   # prex_nombre pone el nombre


_MARCAS = {
    **_marcas_coche(CASA["coche"]),
    "%TRAFICO%": "Tráfico en tiempo real de Trànsit" if CASA["zona"]["id"] == "cataluna" else "Tráfico según el navegador del coche",
    "%CONDUCTOR%": CONDUCTOR,
    "%CONDUCTOR_MAY%": CONDUCTOR.upper(),
    "%conductor%": _plano(CONDUCTOR).split(" ")[0] or "conductor",   # sin acentos: identificadores y lo que se oye
    "%ACOMPANANTE%": CASA["acompanante"],
    "%HABITUALES%": ("Tus usuarios habituales son " if len(PERSONAS) > 1 else "Tu usuario habitual es ") + _lista(PERSONAS),
}
_MARCAS.update({f"%{k}%": re.sub("%CONDUCTOR%", lambda m: CONDUCTOR, v) for k, v in {**TEXTOS, **CASA["textos"]}.items()})
_MARCA = re.compile("|".join(map(re.escape, _MARCAS)))


def casa(texto):
    """El texto con las marcas cambiadas por los nombres de esta casa."""
    return _MARCA.sub(lambda m: _MARCAS[m[0]], texto)
