"""Cada cual pone su música: una carpeta es una categoría, y se pide por su nombre."""
from app import prex_music as m
from app import prex_realtime as rt


def _biblioteca(tmp_path, monkeypatch):
    raiz = tmp_path / "music"
    raiz.mkdir()
    for f in ("Prex/Prex, The Knight Industries Tesla.mp3", "Rock de los 80/Uno.mp3", "Rock de los 80/Dos.flac", "viaje-largo/Tres.mp3", "suelta.ogg", "nota.txt"):
        p = raiz / f
        p.parent.mkdir(exist_ok=True)
        p.write_bytes(b"x")
    monkeypatch.setattr(m, "MUSIC_ROOT", raiz)


def test_carpeta_nueva_es_categoria(tmp_path, monkeypatch):
    _biblioteca(tmp_path, monkeypatch)
    assert {(t["title"], t["category"]) for t in m.music_catalog()} == {
        ("Prex, The Knight Industries Tesla", "Prex"), ("Uno", "Rock de los 80"), ("Dos", "Rock de los 80"), ("Tres", "viaje-largo"), ("suelta", "var")}
    assert m.own_categories() == ["Rock de los 80", "viaje-largo"]
    assert rt._music_action("pon música de viaje largo")["category"] == "viaje-largo"
    assert rt._music_action("pon música de rock de los 80")["category"] == "Rock de los 80"
    assert m.execute_music_tool("play_local_music", {"category": "ROCK de los 80"})["category"] == "Rock de los 80"
    assert rt._music_action("pon música de carretera")["category"] == "road_race"   # las de siempre, igual


def test_sin_biblioteca(tmp_path, monkeypatch):
    monkeypatch.setattr(m, "MUSIC_ROOT", tmp_path / "no-existe")
    assert m.music_catalog() == [] and m.own_categories() == []
    assert rt._music_action("pon música")["action"] == "play"
