import numpy as np
import pytest

from app import prex_speakers as sp


def voice(seed, jitter=0.0, n=1):
    rng = np.random.default_rng(seed)
    base = rng.standard_normal(192)
    out = []
    for i in range(n):
        v = base + jitter * np.random.default_rng(seed * 100 + i).standard_normal(192)
        out.append((v / np.linalg.norm(v)).astype(np.float32))
    return out[0] if n == 1 else out


@pytest.fixture(autouse=True)
def fresh(tmp_path, monkeypatch):
    monkeypatch.setattr(sp, "STORE", tmp_path / "voces.json")
    sp.reset_for_tests()
    yield
    sp.reset_for_tests()


def hear(monkeypatch, text, embedding, seconds=2.0, playing=None):
    monkeypatch.setattr(sp, "_embedding", lambda _audio: (embedding, seconds))
    result = sp.identify(b"audio")
    sp.remember(text, result)
    return result, sp.turn_context(text, playing)


def test_new_voice_is_asked_and_learnt_from_its_answer(monkeypatch):
    marta = voice(1, 0.3, 3)
    result, (note, tools) = hear(monkeypatch, "¿Qué tal el día?", marta[0])
    assert result["kind"] == "new" and "quién habla" in note and tools
    result, (note, tools) = hear(monkeypatch, "Soy Marta.", marta[1])
    assert "Marta" in note and "aprender" in note and not tools
    result, (note, _) = hear(monkeypatch, "¿Cuánta batería queda?", marta[2])
    assert result == {**result, "kind": "person", "name": "Marta"}
    assert "Marta" in note
    assert (sp.STORE.stat().st_mode & 0o777) == 0o600


def test_new_voice_is_asked_right_after_boot(monkeypatch):
    monkeypatch.setattr(sp.time, "monotonic", lambda: 25.0)
    _, (note, _) = hear(monkeypatch, "¿Qué tal el día?", voice(1))
    assert "quién habla" in note


def test_someone_else_can_name_the_new_voice(monkeypatch):
    hear(monkeypatch, "Hola, ¿me oyes?", voice(2))
    sp._add("Alex", [voice(3)])
    _, (note, _) = hear(monkeypatch, "Es Laura", voice(3))
    assert "Laura" in note and "Laura" in sp._load()


def test_question_not_repeated_within_three_minutes(monkeypatch):
    _, (first, _) = hear(monkeypatch, "Uno dos tres", voice(4))
    _, (second, _) = hear(monkeypatch, "Cuatro cinco seis", voice(4))
    assert "quién habla" in first and "quién habla" not in second and "ningún nombre" in second


def test_unknown_voice_while_a_song_plays_is_the_lyrics(monkeypatch):
    playing = {"title": "Blockchain", "playing": True}
    _, (note, tools) = hear(monkeypatch, "Money in the chain", voice(5), playing=playing)
    assert "letra de la canción" in note and "Blockchain" in note and not tools
    assert sp._pending is None


def test_gps_voice_learnt_from_its_words_then_recognised(monkeypatch):
    gps = voice(6, 0.2, 2)
    sp.learn_gps({"kind": "new", "embedding": gps[0]})
    monkeypatch.setattr(sp, "_embedding", lambda _audio: (gps[1], 2.0))
    assert sp.identify(b"x")["kind"] == "gps"


def test_short_or_typed_text_changes_nothing(monkeypatch):
    result, (note, tools) = hear(monkeypatch, "Vale", None, seconds=0.4)
    assert result["kind"] == "unsure" and note == "" and tools
    assert sp.turn_context("texto escrito", None) == ("", True)


@pytest.mark.parametrize("text,name", [
    ("Soy Marta.", "Marta"), ("Me llamo laura", "Laura"), ("No, es Marta", "Marta"), ("Habla Alex", "Alex"),
    ("Marta.", "Marta"), ("Soy Alejandro. Yo soy Alejandro.", "Alex"), ("Es verdad", None), ("Vale.", None), ("La música es Buena", None), ("soy yo", None),
])
def test_name_in(text, name):
    assert sp.name_in(text) == name


def test_questions_and_common_words_are_not_names():
    """«¿Verdad?» quedó guardada como la voz de «Verdad»."""
    from app.prex_speakers import name_in
    assert name_in("¿Verdad?") is None
    assert name_in("Verdad.") is None
    assert name_in("Perfecto.") is None
    assert name_in("¿Marta?") is None
    assert name_in("Marta.") == "Marta"
    assert name_in("Soy Laura.") == "Laura"


def test_ultima_vez_que_se_oyo_a_alguien(monkeypatch):
    """«que apunte la última vez que escuchó hablar al perfil… hace dos semanas que no sabía nada de ti»."""
    laura = voice(3)
    sp._add("Laura", [laura])
    hace = __import__("time").time() - 15 * 86400
    sp.STORE.with_name("voces-vistas.json").write_text('{"Laura": %d}' % hace)
    result, (nota, _tools) = hear(monkeypatch, "Hola, ¿qué tal?", laura)
    assert result["kind"] == "person" and "HACÍA TIEMPO" in nota and "2 semanas" in nota
    _r, (nota2, _t) = hear(monkeypatch, "¿Y tú qué tal?", laura)
    assert "HACÍA TIEMPO" not in nota2          # once
    assert (sp.STORE.with_name("voces-vistas.json").stat().st_mode & 0o777) == 0o600


def test_ultima_vez_reciente_no_dice_nada(monkeypatch):
    laura = voice(3)
    sp._add("Laura", [laura])
    _r, (nota, _t) = hear(monkeypatch, "Hola", laura)
    assert "HACÍA TIEMPO" not in nota          # first time ever: nothing to compare
    _r, (nota, _t) = hear(monkeypatch, "Hola otra vez", laura)
    assert "HACÍA TIEMPO" not in nota


def test_known_people_incluye_a_kc_y_no_al_gps():
    sp._add("Laura", [voice(3)])
    sp._add(sp.GPS, [voice(4)])
    assert set(sp.known_people()) == {"Laura", "Alex"}


def test_con_copiloto_no_pregunta_quien_habla(monkeypatch):
    """Quien va de acompañante puede no querer hablar con PREX."""
    monkeypatch.setattr(sp, "_copiloto_a_bordo", lambda: True)
    _r, (nota, _t) = hear(monkeypatch, "Qué frío hace hoy aquí dentro", voice(9), seconds=3.0)
    assert "VOZ NUEVA" not in nota and "no uses ningún nombre" in nota
