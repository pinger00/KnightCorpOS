from app import prex_realtime as rt


def test_track_only_for_music_questions():
    assert rt._asks_about_music("¿Qué te parece esta canción?")
    assert rt._asks_about_music("Quina cançó sona?")
    assert not rt._asks_about_music("¿Qué opinas de KITT?")
    assert not rt._asks_about_music("¿Cuánta batería tenemos?")


def test_now_playing_context_is_data_and_bounded():
    text = rt._now_playing_context({"title": "Amber Never Dies", "category": "KARR", "playing": True})
    assert "«Amber Never Dies»" in text and "álbum KARR" in text and "está sonando" in text
    assert "en pausa" in rt._now_playing_context({"title": "X", "playing": False})
    assert rt._now_playing_context(None) == "" and rt._now_playing_context({"title": ""}) == ""
    assert len(rt._now_playing_context({"title": "a" * 5000})) < 400
