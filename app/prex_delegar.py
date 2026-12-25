"""PREX asks an AI agent, and asks for changes.

1. ask(question): what PREX cannot answer with its own tools goes to an agent session started here in the
background. That session may only read files of the project and run tools/leer_coche.py (Tessie history with GET,
Guardian's database read-only): it cannot edit, write, browse or command the car. PREX says «déjame mirarlo» at
once and the answer is spoken later through the road-warning queue (prex_avisos_ruta.announce). 2.
request_change(description, reason): PREX, or that session, leaves a development task in the agents' chat, marked
as its own, never applied without the driver.

Limits: one question at a time, PREX_DELEGAR_MAX_DIA a day (8), 10 minutes each, model PREX_DELEGAR_MODELO
(sonnet). Access: the Claude CLI shipped with the desktop app; when it runs outside the app it needs the driver's
own access token, read from ~/.config/prex/claude-token (never logged or stored elsewhere). Off with
PREX_DELEGAR=false.

Which AI: PREX_DELEGAR_MOTOR=auto uses the one chosen in the Forge (knightos-forja ia <model>,
~/.config/knightos/forja.json: local or any account) and, if none is chosen, the Claude CLI; «forja» or «claude»
force one. The Forge runs in a jail: a copy of the code without keys, and tools/leer_coche.py through a bridge.
"""
import datetime
import glob
import json
import logging
import os
import re
import shutil
import subprocess
import threading
import time
import uuid
from pathlib import Path
from app.prex_casa import casa

logger = logging.getLogger("app.main")
SERVER = Path(__file__).resolve().parents[1]
DATA = SERVER.parent / "server-data"
LOG = DATA / "consultas-claude.jsonl"
TOKEN_FILE = Path.home() / ".config" / "prex" / "claude-token"
FORGE_FILE = Path.home() / ".config" / "knightos" / "forja.json"
TIMEOUT_S = 600
_lock = threading.Lock()
_busy = {"q": None}

INSTRUCTIONS = casa("""Eres la parte que investiga de PREX, el asistente del %COCHE_SIN_VERSION% de %CONDUCTOR%. PREX te pasa una pregunta que \
él no ha podido responder con sus herramientas. Investiga y contesta.

Puedes:
- leer y buscar en los ficheros del proyecto: código en server/app, registros en ../logs/prex-run.log, datos en ../server-data;
- leer datos del coche SOLO con: .venv/bin/python tools/leer_coche.py (ejecútalo con «ayuda» para ver cómo): historial de \
Tessie (viajes, cargas, reposos, estados minuto a minuto) y la base de Guardián (fotos del estado del coche y alertas).
No puedes cambiar nada (ni ficheros, ni configuración, ni el coche) y no lo intentes.

Responde en castellano, para ser dicho en voz alta en el coche: como mucho 3 frases cortas, con los datos concretos que \
encuentres (fechas, porcentajes, kWh, temperaturas). Si algo no se puede saber con estos datos, dilo claramente; nunca \
lo inventes ni lo des por seguro si solo es probable.

Si para responder bien falta algo que hay que construir o arreglar (un dato que no se guarda, un permiso, un fallo), \
añade al final una línea por cada cosa así: «TAREA: qué haría falta — por qué». No pongas tareas si no hace falta.

Pregunta de %CONDUCTOR%: """)


def _enabled():
    return os.getenv("PREX_DELEGAR", "true").lower() not in ("0", "false", "no")


def _max_per_day():
    try:
        return int(os.getenv("PREX_DELEGAR_MAX_DIA", "8"))
    except ValueError:
        return 8


def _cli():
    """The newest Claude Code CLI of the desktop app (its folder changes with each update), or PREX_CLAUDE_CLI."""
    if os.getenv("PREX_CLAUDE_CLI"):
        return os.getenv("PREX_CLAUDE_CLI")
    found = glob.glob(str(Path.home() / ".config/Claude/claude-code/*/*/claude"))
    def version(p):
        return [int(x) for x in re.findall(r"\d+", Path(p).parts[-3])]
    return max(found, key=version) if found else None


def _today_count(now=None):
    now = time.time() if now is None else now
    day = datetime.date.fromtimestamp(now).isoformat()
    if not LOG.exists():
        return 0
    n = 0
    for line in LOG.read_text(encoding="utf-8").splitlines():
        try:
            if json.loads(line).get("dia") == day:
                n += 1
        except ValueError:
            continue
    return n


def _record(row):
    try:
        DATA.mkdir(parents=True, exist_ok=True)
        with LOG.open("a", encoding="utf-8") as f:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
        os.chmod(LOG, 0o600)
    except OSError as exc:
        logger.warning("Consultas a Claude: no se pudo guardar el registro (%s)", exc)


def _forge():
    """The Forge's program when an AI has been chosen there (or PREX_DELEGAR_MOTOR=forja); None = the Claude CLI."""
    engine = os.getenv("PREX_DELEGAR_MOTOR", "auto").strip().lower()
    if engine == "claude":
        return None
    prog = os.getenv("PREX_FORJA_BIN") or shutil.which("knightos-forja", path="/usr/bin:" + os.getenv("PATH", ""))
    if engine == "forja":
        return prog or "knightos-forja"
    try:
        chosen = json.loads(FORGE_FILE.read_text(encoding="utf-8")).get("modelo")
    except (OSError, ValueError, AttributeError):
        chosen = None
    return prog if chosen else None


FORGE_FAILS = {
    "sin_ia": "No puedo consultar a la Forja: falta elegir su inteligencia artificial en el ordenador de casa.",
    "sin_cargar": "No puedo consultar a la Forja: su modelo no está cargado en el ordenador de casa.",
    "tiempo": "Lo he estado mirando pero ha tardado demasiado; lo dejo apuntado para la Forja.",
}


def run_forge(prog, question, runner=None):
    """The same question to the AI chosen in the Forge: (ok, text). The question goes by stdin, never in the command."""
    text = (INSTRUCTIONS.replace(".venv/bin/python tools/leer_coche.py", "coche")
            .replace("registros en ../logs/prex-run.log, datos en ../server-data", "registros en ../logs, si están")) + question
    env = {k: os.environ[k] for k in ("HOME", "PATH", "LANG", "XDG_RUNTIME_DIR", "USER") if k in os.environ}
    run = runner or (lambda c, e, d: subprocess.run(c, env=e, cwd=d, input=text, capture_output=True, text=True, timeout=TIMEOUT_S + 30))
    try:
        out = json.loads(run([prog, "preguntar"], env, str(SERVER)).stdout or "{}")
    except subprocess.TimeoutExpired:
        return False, FORGE_FAILS["tiempo"]
    except (OSError, ValueError):
        return False, "No he podido consultarlo con la Forja ahora."
    if out.get("ok") and str(out.get("texto") or "").strip():
        return True, str(out["texto"])
    logger.warning("Consultas a la Forja: %s %s", out.get("fallo"), str(out.get("detalle") or "")[:200])
    return False, FORGE_FAILS.get(out.get("fallo"), "No he podido consultarlo con la Forja ahora.")


def investigate(question, runner=None):
    prog = _forge()
    return run_forge(prog, question, runner) if prog else run_claude(question, runner)


def split_answer(text):
    """(spoken answer, [tasks]) from the session's reply: «TAREA:» lines are tasks, the rest is said."""
    tasks, said = [], []
    for line in str(text or "").splitlines():
        m = re.match(r"\s*[-*]?\s*TAREA\s*:\s*(.+)", line)
        (tasks.append(m.group(1).strip()) if m else said.append(line.strip()))
    spoken = re.sub(r"[*_`#>]+", "", " ".join(s for s in said if s)).strip()
    if len(spoken) > 500:
        cut = spoken[:500]
        spoken = cut[:cut.rfind(".") + 1] or cut
    return spoken, tasks


def run_claude(question, runner=None):
    """Run the read-only session and return (ok, text). runner(cmd, env, cwd) -> CompletedProcess, for tests."""
    cli = _cli()
    if not cli:
        return False, "No encuentro el programa de investigación en este ordenador."
    cmd = [cli, "-p", INSTRUCTIONS + question, "--model", os.getenv("PREX_DELEGAR_MODELO", "sonnet"),
           "--output-format", "json", "--max-turns", "30",
           "--allowedTools", "Read", "Grep", "Glob", "Bash(.venv/bin/python tools/leer_coche.py:*)",
           "--disallowedTools", "Edit", "Write", "NotebookEdit", "WebFetch", "WebSearch"]
    env = dict(os.environ)
    try:
        token = TOKEN_FILE.read_text().strip()
        if token:
            env["CLAUDE_CODE_OAUTH_TOKEN"] = token
    except OSError:
        pass
    run = runner or (lambda c, e, d: subprocess.run(c, env=e, cwd=d, capture_output=True, text=True, timeout=TIMEOUT_S))
    try:
        proc = run(cmd, env, str(SERVER))
    except subprocess.TimeoutExpired:
        return False, "Lo he estado mirando pero ha tardado demasiado; lo dejo apuntado para la Forja."
    try:
        out = json.loads(proc.stdout or "{}")
    except ValueError:
        return False, "No he entendido la respuesta de la Forja."
    result = str(out.get("result") or "")
    if out.get("is_error") or proc.returncode:
        if "not logged in" in result.lower() or "login" in result.lower():
            return False, "No puedo consultar a la Forja: falta conectar su acceso en el ordenador de casa."
        return False, "No he podido consultarlo con la Forja ahora."
    return True, result


def request_change(description, reason="", origin="prex_propia", profile="prex"):
    """A development task in the agents' chat, marked as PREX's own (not dictated by the driver). Never
    applied by itself: it waits for the driver like any note."""
    from app.prex_development import SECRET, _save_note
    text = str(description or "").strip()[:500]
    if len(text) < 6:
        raise ValueError("Descripción demasiado corta")
    if SECRET.search(text + " " + str(reason)):
        raise ValueError("La petición parece contener un secreto")
    why = str(reason or "").strip()[:300]
    row = {"id": uuid.uuid4().hex[:8], "at": datetime.datetime.now(datetime.timezone.utc).isoformat(),
           "profile": profile, "agents": ["forja"], "text": text + (f" — Motivo: {why}" if why else ""),
           "part": "inicio", "origin": origin, "state": "pending_review"}
    _save_note(row)
    logger.info("PREX pide un cambio (%s): %s", origin, row["text"][:160])
    return {"ok": True, "frase": "Apuntado para la Forja; no se hará nada sin que lo apruebes."}


def ask(question, say=None, runner=None, now=None, background=True):
    """Start the read-only session for a question. Returns at once with what PREX says now; the answer is said later."""
    q = str(question or "").strip()
    if len(q) < 6:
        return {"ok": False, "frase": "No he entendido qué quieres que mire."}
    if not _enabled():
        return {"ok": False, "frase": "Las consultas a la Forja están desactivadas."}
    with _lock:
        if _busy["q"]:
            return {"ok": False, "frase": "Todavía estoy mirando lo anterior; en cuanto acabe te lo digo."}
        if _today_count(now) >= _max_per_day():
            return {"ok": False, "frase": f"Hoy ya he hecho {_max_per_day()} consultas a la Forja, que es el tope; mañana sigo."}
        _busy["q"] = q
    if say is None:
        from app.prex_avisos_ruta import announce as say
    started = time.time() if now is None else now

    def work():
        try:
            ok, text = investigate(q, runner)
            spoken, tasks = split_answer(text) if ok else (text, [])
            for t in tasks:
                desc, _, why = t.partition("—")
                try:
                    request_change(desc.strip(), why.strip(), origin="prex_claude")
                except (ValueError, OSError) as exc:
                    logger.warning("Consultas a Claude: tarea no guardada (%s)", exc)
            if tasks:
                spoken += " He dejado apuntado para la Forja lo que haría falta."
            say(("Sobre lo que me preguntaste: " + spoken) if ok else spoken)
            _record({"dia": datetime.date.fromtimestamp(started).isoformat(), "t": round(started), "pregunta": q[:300],
                     "ok": ok, "respuesta": spoken[:600], "tareas": tasks, "segundos": round(time.time() - started)})
        except Exception:
            logger.exception("Consultas a Claude: fallo")
            say("No he podido terminar de mirarlo.")
        finally:
            with _lock:
                _busy["q"] = None

    if background:
        threading.Thread(target=work, daemon=True, name="prex-consulta-claude").start()
    else:
        work()
    return {"ok": True, "frase": "Déjame mirarlo con calma; te lo digo en unos minutos."}
