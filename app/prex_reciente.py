"""Memoria de los últimos minutos, una por perfil, guardada en el servidor («no pueden compartir memoria, cada uno
es independiente»).

Hasta ahora la conversación reciente vivía solo en el navegador (lmHistory): se perdía al recargar, al cambiar de
móvil o de perfil y volver, y no incluía lo que el servidor había dicho por su cuenta. Aquí queda lo dicho en los
últimos VENTANA_S por cada perfil, también tras reiniciar PREX (fichero en PREX_DATA_DIR, no sale de casa).
"""
import json
import re
import os
import threading
import time
from pathlib import Path

VENTANA_S = 15 * 60
MAX_TURNOS = 12          # mensajes (usuario + respuesta) por perfil
MAX_CHARS = 1500

_lock = threading.Lock()
_turnos = {}             # perfil -> [{"role", "content", "t", "id"?}]
_cargado = None


def _fichero():
    root = Path(os.getenv("PREX_DATA_DIR", str(Path(__file__).resolve().parents[1] / "data")))
    return root / "conversacion-reciente.json"


def _cargar():
    """Lee el fichero la primera vez, o si cambia PREX_DATA_DIR (los tests usan uno por test)."""
    global _cargado
    ruta = str(_fichero())
    if _cargado == ruta:
        return
    _cargado = ruta
    _turnos.clear()
    try:
        data = json.loads(_fichero().read_text())
        if isinstance(data, dict):
            _turnos.update({p: [m for m in v if isinstance(m, dict)] for p, v in data.items() if isinstance(v, list)})
    except (OSError, ValueError):
        pass


def _guardar():
    f = _fichero()
    try:
        f.parent.mkdir(parents=True, exist_ok=True)
        tmp = f.with_suffix(".tmp")
        tmp.write_text(json.dumps(_turnos, ensure_ascii=False))
        os.chmod(tmp, 0o600)
        tmp.replace(f)
    except OSError:
        pass


def _podar(perfil, now):
    _turnos[perfil] = [m for m in _turnos.get(perfil, []) if now - m.get("t", 0) <= VENTANA_S][-MAX_TURNOS:]


def _de_mensajes(texto):
    """Ni el texto de un WhatsApp leído (es de otra persona) ni uno inventado por el modelo se quedan en la conversación
    (lo inventado volvía en la pregunta siguiente como si fuera verdad)."""
    from app.prex_whatsapp import inventa_mensaje
    return bool(re.search(r"^(?:En el grupo .{1,80}\. )?[^.:]{1,60} dice: |^Le digo a .{1,60}: «", texto)) or inventa_mensaje(texto)


def anotar(perfil, role, texto, now=None, aviso_id=None):
    """Guarda un mensaje dicho u oído por `perfil`. Un aviso (aviso_id) se guarda una sola vez aunque lo pidan
    varios móviles."""
    texto = str(texto or "").strip()
    if role == "assistant" and _de_mensajes(texto):
        texto = "(Hablasteis de sus WhatsApp. El contenido no se guarda.)"
    if not texto or role not in ("user", "assistant"):
        return
    now = time.time() if now is None else now
    with _lock:
        _cargar()
        lista = _turnos.setdefault(perfil, [])
        if aviso_id is not None and any(m.get("id") == aviso_id for m in lista):
            return
        m = {"role": role, "content": texto[:MAX_CHARS], "t": now}
        if aviso_id is not None:
            m["id"] = aviso_id
        lista.append(m)
        _podar(perfil, now)
        _guardar()


def reciente(perfil, now=None, n=6):
    """Los últimos `n` mensajes de este perfil dentro de la ventana, como historial para el modelo."""
    now = time.time() if now is None else now
    with _lock:
        _cargar()
        _podar(perfil, now)
        msgs = [{"role": m["role"], "content": m["content"]} for m in _turnos.get(perfil, [])
                if not (m["role"] == "assistant" and _de_mensajes(m["content"]))]
    # El modelo local (gemma) exige turnos alternos empezando por el usuario: de dos seguidos del mismo rol queda
    # el último (una pregunta sin respuesta, p. ej. si falló).
    out = []
    for m in msgs:
        if out and out[-1]["role"] == m["role"]:
            out[-1] = m
        else:
            out.append(m)
    out = out[-n:]
    while out and out[0]["role"] != "user":
        out.pop(0)
    while out and out[-1]["role"] != "assistant":   # detrás viene la pregunta nueva
        out.pop()
    return out


AVISO_NOTA = "(Sin que el conductor hable, das este aviso. Si te pregunta, explícaselo.)"


def anotar_aviso(perfil, texto, aviso_id, now=None):
    """Lo que PREX dijo por su cuenta, como pareja usuario/asistente (igual que noteAnnouncement en el navegador)."""
    with _lock:
        _cargar()
        if any(m.get("id") == aviso_id for m in _turnos.get(perfil, [])):
            return
    anotar(perfil, "user", AVISO_NOTA, now)
    anotar(perfil, "assistant", texto, now, aviso_id=aviso_id)


def olvidar(perfil=None):
    with _lock:
        _cargar()
        if perfil is None:
            _turnos.clear()
        else:
            _turnos.pop(perfil, None)
        _guardar()
