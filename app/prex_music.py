"""Dynamic local music catalogue and browser playback commands for PREX."""

import re
import unicodedata
from pathlib import Path
from urllib.parse import quote

from flask import jsonify


MUSIC_ROOT = Path(__file__).resolve().parent / "static" / "music"
SUPPORTED_AUDIO = {".mp3", ".wav", ".ogg", ".m4a", ".aac", ".flac"}
CATEGORY_ALIASES = {
    "prex": "Prex",
    "favorita": "Prex",
    "favoritas": "Prex",
    "electronica": "Dance",
    "electrónica": "Dance",
    "dance": "Dance",
    "baile": "Dance",
    "carretera": "road_race",
    "carrera": "road_race",
    "persecucion": "road_race",
    "persecución": "road_race",
    "road race": "road_race",
    "karr": "KARR",
    "variada": "var",
    "varios": "var",
    "var": "var",
}
FAVORITE_TITLE = "Prex, The Knight Industries Tesla"
# Each voice's own favourite (the driver added one for KARR). Profiles without one play PREX's.
FAVORITES = {"prex": FAVORITE_TITLE, "karr": "The Red Eye Remains"}
VOICEBOX_BUTTON_IDS = {
    "pursuit": "btn-pursuit",
    "normal_cruise": "btn-normal-cruise",
    "auto_cruise": "btn-auto-cruise",
    "radar": "btn-radar",
    "oil_temp": "btn-oil-temp",
    "oil_press": "btn-oil-press",
    "acc": "btn-acc",
    "egt": "btn-egt",
    "mpi": "btn-mpi",
}


def _plain(value):
    normalized = unicodedata.normalize("NFKD", str(value))
    return "".join(char for char in normalized if not unicodedata.combining(char)).casefold()


def own_categories():
    """The folders each owner adds to the music library: every folder is a category, asked for by its name."""
    if not MUSIC_ROOT.is_dir():
        return []
    known = {_plain(name) for name in CATEGORY_ALIASES.values()}
    return sorted(p.name for p in MUSIC_ROOT.iterdir()
                  if p.is_dir() and not p.name.startswith(".") and _plain(p.name) not in known)


def category_aliases():
    """What can be said -> category folder: the fixed names plus the owner's own folders."""
    own = {}
    for name in own_categories():
        own[_plain(name)] = own[" ".join(re.findall(r"[a-z0-9]+", _plain(name)))] = name   # «viaje-largo», said «viaje largo»
    own.pop("", None)
    return {**own, **CATEGORY_ALIASES}


def music_catalog():
    tracks = []
    if not MUSIC_ROOT.exists():
        return tracks
    for path in sorted(MUSIC_ROOT.rglob("*"), key=lambda item: _plain(item.name)):
        if not path.is_file() or path.suffix.casefold() not in SUPPORTED_AUDIO:
            continue
        relative = path.relative_to(MUSIC_ROOT)
        category = relative.parts[0] if len(relative.parts) > 1 else "var"
        url_path = "/".join(quote(part) for part in relative.parts)
        tracks.append({
            "title": path.stem,
            "category": category,
            "url": f"/static/music/{url_path}",
            "favorite": _plain(path.stem) == _plain(FAVORITE_TITLE),
            "favorite_of": [p for p, title in FAVORITES.items() if _plain(path.stem) == _plain(title)],
        })
    return tracks


def register_music_routes(app):
    @app.get("/api/music/catalog")
    def get_music_catalog():
        tracks = music_catalog()
        return jsonify({"ok": True, "count": len(tracks), "tracks": tracks})


def _tool(name, description, properties=None, required=None):
    return {
        "type": "function",
        "name": name,
        "description": description,
        "parameters": {
            "type": "object",
            "properties": properties or {},
            "required": required or [],
            "additionalProperties": False,
        },
    }


REALTIME_MUSIC_TOOLS = [
    _tool(
        "play_local_music",
        "Reproduce musica local. Usala cuando pidan musica, una categoria o una cancion. PREX se encarga de buscar en su biblioteca.",
        {
            "category": {"type": "string", "description": "Categoria solicitada: "
                         + ", ".join(["Prex", "Dance", "road_race", *own_categories(), "KARR"]) + " o var."},
            "query": {"type": "string", "description": "Titulo o parte del titulo solicitado."},
            "shuffle": {"type": "boolean", "description": "Mezclar el orden; verdadero si no piden un titulo concreto."},
        },
    ),
    _tool("play_prex_favorite", "Reproduce tu cancion favorita (la de la voz que habla: PREX, KARR...)."),
    _tool("pause_local_music", "Pausa la musica local."),
    _tool("resume_local_music", "Continua la musica local pausada."),
    _tool("next_local_track", "Pasa a la siguiente cancion local."),
    _tool("previous_local_track", "Vuelve a la cancion local anterior."),
    _tool("stop_local_music", "Detiene por completo la musica local."),
    _tool(
        "activate_turbine",
        "Activa la turbina del sistema PREX. Usala cuando el usuario diga activa, enciende o arranca la turbina.",
    ),
    _tool(
        "deactivate_turbine",
        "Desactiva la turbina del sistema PREX. Usala cuando el usuario diga desactiva, apaga, detiene o para la turbina.",
    ),
    _tool("activate_radar", "Activa el radar del Voicebox."),
    _tool("deactivate_radar", "Desactiva el radar del Voicebox."),
    _tool(
        "press_voicebox_button",
        "Activa un control local del Voicebox: pursuit, normal_cruise, auto_cruise, radar, oil_temp, oil_press, acc, egt o mpi.",
        {"button": {"type": "string", "enum": list(VOICEBOX_BUTTON_IDS)}},
        ["button"],
    ),
]

MUSIC_TOOL_NAMES = {tool["name"] for tool in REALTIME_MUSIC_TOOLS}


def execute_music_tool(name, arguments, profile=None):
    if name not in MUSIC_TOOL_NAMES:
        raise ValueError("Comando musical no permitido")
    args = arguments if isinstance(arguments, dict) else {}
    action = name.removesuffix("_local_music").removesuffix("_local_track")
    if name == "play_prex_favorite":
        return {"client_action": "music", "action": "favorite", "profile": str(profile or "prex")}
    if name == "play_local_music":
        requested = str(args.get("category", "")).strip()
        category = category_aliases().get(_plain(requested), requested)
        if not category and not str(args.get("query", "")).strip() and profile == "karr":
            category = "KARR"   # KARR's own album when nothing specific is asked
        return {
            "client_action": "music",
            "action": "play",
            "category": category,
            "query": str(args.get("query", "")).strip(),
            "shuffle": bool(args.get("shuffle", not args.get("query"))),
        }
    if name == "activate_turbine":
        return {"client_action": "turbine", "action": "activate"}
    if name == "deactivate_turbine":
        return {"client_action": "turbine", "action": "deactivate"}
    if name == "activate_radar":
        return {"client_action": "radar", "action": "activate"}
    if name == "deactivate_radar":
        return {"client_action": "radar", "action": "deactivate"}
    if name == "press_voicebox_button":
        button = str(args.get("button", ""))
        if button not in VOICEBOX_BUTTON_IDS:
            raise ValueError("Botón del Voicebox no permitido")
        return {"client_action": "voicebox_button", "button": button}
    actions = {
        "pause_local_music": "pause",
        "resume_local_music": "resume",
        "next_local_track": "next",
        "previous_local_track": "previous",
        "stop_local_music": "stop",
    }
    return {"client_action": "music", "action": actions[name]}
