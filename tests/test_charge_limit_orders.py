from app import prex_realtime as rt

PREV = "No puedo saberlo sin una instrucción directa tuya, Alex. Indica el porcentaje y ajustaré el limitador inmediatamente."


def test_natural_orders_while_talking_about_charging():
    assert rt._charge_limit_number("Digo que lo pongas al 95%", PREV) == 95
    assert rt._charge_limit_number("ponlo al 90", PREV) == 90
    assert rt._charge_limit_number("déjalo en 80", PREV) == 80
    assert rt._charge_limit_number("90 por ciento", PREV) == 90


def test_never_a_description_or_another_target():
    assert rt._charge_limit_number("Yo diría que está al 97%", PREV) is None   # describes the car, no order
    assert rt._charge_limit_number("pon la música al 50", PREV) is None
    assert rt._charge_limit_number("sube el aire a 22", PREV) is None
    assert rt._charge_limit_number("ponlo al 90", "¿Qué opinas de KITT?") is None   # no charging context
    assert rt._charge_limit_number("la batería está al 80, pon el límite al 90") == 90


def test_get_charging_status_is_read_only_and_spoken(monkeypatch):
    from app import prex_commands as c
    monkeypatch.setattr(c, "_request", lambda method, path, **k: {"state": "online", "charge_state": {
        "charge_limit_soc": 97, "battery_level": 92, "charging_state": "Charging", "charger_power": 6, "minutes_to_full_charge": 14}})
    r = c.get_charging_status()
    assert r["limite_carga"] == 97 and "límite de carga al 97 por ciento" in r["frase"] and "14 minutos" in r["frase"]


def test_short_harmless_phrases_are_not_asked_to_repeat_but_si_is():
    assert rt._harmless_short("¿Vale?") and rt._harmless_short("Vale, vamos allá.") and rt._harmless_short("¿Estás ahí?")
    assert not rt._harmless_short("Sí")              # confirms physical actions: keep asking when unsure
    assert not rt._harmless_short("A veinte") and not rt._harmless_short("Apaga la turbina.")


def test_titles_are_matched_loosely_but_generic_requests_stay_generic(tmp_path, monkeypatch):
    from app import prex_music   # a library of its own: the test must not depend on the songs of each house
    (tmp_path / "music" / "KARR").mkdir(parents=True)
    for title in ("Amber Knight", "Amber Never Dies", "Amber Prototype Zero", "Amber Scanner", "High Amber Voltage", "The Red Eye Remains"):
        (tmp_path / "music" / "KARR" / f"{title}.mp3").write_bytes(b"x")
    monkeypatch.setattr(prex_music, "MUSIC_ROOT", tmp_path / "music")
    assert rt._music_action("Pon mejor la canción AMBER NEVADYCE", "karr")["query"] == "Amber Never Dies"
    assert rt._music_intent("Reproduce Amber Never Dies") == "play"
    assert rt._music_action("Reproduce Música", "karr")["category"] == "KARR"
    assert rt._music_intent("pon el aire acondicionado") is None
