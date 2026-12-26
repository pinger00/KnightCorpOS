"""PREX asks Claude (read-only session) and asks for changes."""
import json
import subprocess
from pathlib import Path

import pytest

from app import prex_delegar as d
from app import prex_development as dev


@pytest.fixture(autouse=True)
def _isolated(tmp_path, monkeypatch):
    monkeypatch.setattr(d, "LOG", tmp_path / "consultas.jsonl")
    monkeypatch.setattr(d, "DATA", tmp_path)
    monkeypatch.setattr(d, "TOKEN_FILE", tmp_path / "no-token")
    monkeypatch.setattr(d, "FORGE_FILE", tmp_path / "forja.json")
    monkeypatch.delenv("PREX_DELEGAR_MOTOR", raising=False)
    monkeypatch.setenv("PREX_FORJA_BIN", "/bin/forja-falsa")
    monkeypatch.setattr(dev, "ROOT", tmp_path / "comp")
    monkeypatch.setenv("PREX_CLAUDE_CLI", "/bin/claude-falso")
    monkeypatch.setenv("PREX_DELEGAR", "true")
    d._busy["q"] = None
    return tmp_path


def _runner(result, rc=0, is_error=False, seen=None):
    def run(cmd, env, cwd):
        if seen is not None:
            seen.update(cmd=cmd, cwd=cwd)
        return subprocess.CompletedProcess(cmd, rc, stdout=json.dumps({"result": result, "is_error": is_error}), stderr="")
    return run


def test_answer_is_said_later_and_tasks_go_to_the_chat(tmp_path):
    said, seen = [], {}
    r = d.ask("¿Por qué perdió un 8 % el coche anoche?", say=said.append, background=False,
              runner=_runner("Anoche perdió un 5 % aparcado.\nTAREA: guardar el estado cada hora — las fotos de Guardián son cada 2 h", seen=seen))
    assert r["ok"] and "Déjame mirarlo" in r["frase"]
    assert said == ["Sobre lo que me preguntaste: Anoche perdió un 5 % aparcado. He dejado apuntado para la Forja lo que haría falta."]
    chat = (tmp_path / "comp" / "chat.txt").read_text()
    assert "PREX_NOTA" in chat and "guardar el estado cada hora" in chat and '"origin": "prex_claude"' in chat
    row = json.loads((tmp_path / "consultas.jsonl").read_text())
    assert row["ok"] and row["tareas"] and "8 %" in row["pregunta"]


def test_the_session_can_only_read():
    seen = {}
    d.ask("¿Qué temperatura tuvo el motor ayer?", say=lambda _: None, background=False, runner=_runner("x", seen=seen))
    cmd = " ".join(seen["cmd"])
    allowed = seen["cmd"][seen["cmd"].index("--allowedTools") + 1: seen["cmd"].index("--disallowedTools")]
    assert allowed == ["Read", "Grep", "Glob", "Bash(.venv/bin/python tools/leer_coche.py:*)"]
    assert "Edit" in cmd and "Write" in cmd and Path(seen["cwd"]) == Path(__file__).resolve().parents[1]


def test_not_logged_in_is_said_plainly():
    said = []
    d.ask("¿Qué pasó con el ventilador el día 13?", say=said.append, background=False,
          runner=_runner("Not logged in · Please run /login", rc=1, is_error=True))
    assert said == ["No puedo consultar a la Forja: falta conectar su acceso en el ordenador de casa."]


def test_daily_limit_and_one_at_a_time(monkeypatch):
    monkeypatch.setenv("PREX_DELEGAR_MAX_DIA", "1")
    d.ask("Primera pregunta larga", say=lambda _: None, background=False, runner=_runner("ok"))
    assert "tope" in d.ask("Segunda pregunta larga", say=lambda _: None, background=False, runner=_runner("ok"))["frase"]
    monkeypatch.setenv("PREX_DELEGAR_MAX_DIA", "9")
    d._busy["q"] = "otra"
    assert "Todavía estoy mirando" in d.ask("Tercera pregunta", say=lambda _: None, runner=_runner("ok"))["frase"]


def test_request_change_refuses_secrets_and_short_text(tmp_path):
    assert d.request_change("Que PREX pueda leer la temperatura del inversor", "Alex lo pidió")["ok"]
    with pytest.raises(ValueError):
        d.request_change("usa la api_key 1234 para Tessie")
    with pytest.raises(ValueError):
        d.request_change("algo")


def _forge_runner(answer, seen):
    def run(cmd, env, cwd):
        seen.update(cmd=cmd, env=env)
        return subprocess.CompletedProcess(cmd, 0, stdout=json.dumps(answer), stderr="")
    return run


def test_without_a_chosen_ai_it_stays_with_claude(_isolated):
    seen = {}
    d.ask("¿Por qué gastó tanto anoche?", say=lambda t: None, runner=_runner("Por el frío.", seen=seen), background=False)
    assert seen["cmd"][0] == "/bin/claude-falso"


def test_the_ai_chosen_in_the_forge_answers(_isolated, monkeypatch):
    (_isolated / "forja.json").write_text('{"donde": "casa", "modelo": "lmstudio/x"}')
    monkeypatch.setenv("TESSIE_TOKEN", "secreto")
    seen, said = {}, []
    d.ask("¿Por qué gastó tanto anoche?", say=said.append, background=False,
          runner=_forge_runner({"ok": True, "texto": "Por el frío.\nTAREA: guardar la temperatura — no se guarda"}, seen))
    assert seen["cmd"] == ["/bin/forja-falsa", "preguntar"]        # the question never in the command line
    assert "secreto" not in str(seen["env"])                          # nor PREX's keys in its environment
    assert said[0].startswith("Sobre lo que me preguntaste: Por el frío.") and "apuntado" in said[0]


def test_claude_can_be_forced_and_forge_failures_are_explained(_isolated, monkeypatch):
    (_isolated / "forja.json").write_text('{"modelo": "lmstudio/x"}')
    monkeypatch.setenv("PREX_DELEGAR_MOTOR", "claude")
    assert d._forge() is None
    monkeypatch.setenv("PREX_DELEGAR_MOTOR", "auto")
    ok, text = d.investigate("hola hola", _forge_runner({"ok": False, "fallo": "sin_cargar"}, {}))
    assert not ok and "no está cargado" in text
    (_isolated / "forja.json").write_text("roto")
    assert d._forge() is None
