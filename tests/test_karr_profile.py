from app import prex_realtime
from app.prex_config import personality_story


def test_karr_has_its_own_story():
    story = personality_story("karr", include_lore=False)
    assert "Knight Automated Roving Robot" in story
    assert "Nunca lo llames Michael" in story
    assert story != personality_story("kitt", include_lore=False)


def test_karr_voice_falls_back_to_kitt_until_its_sample_exists(tmp_path, monkeypatch):
    monkeypatch.setenv("PREX_VOICE_REFERENCE_ROOT", str(tmp_path))
    (tmp_path / "kitt_reference_es.wav").write_bytes(b"x")
    assert prex_realtime._local_reference("karr").name == "kitt_reference_es.wav"
    assert prex_realtime._voxcpm_payload("Hola.", "karr")["prompt_text"].startswith("El hospital más cercano")
    (tmp_path / "karr_reference_es.wav").write_bytes(b"x")
    assert prex_realtime._local_reference("karr").name == "karr_reference_es.wav"


def test_voice_request_switches_to_karr():
    assert prex_realtime._requested_profile("Pásame con KARR") == "karr"
    assert prex_realtime._requested_profile("cambia a KITT") == "kitt"


def test_atlas_memories_are_per_character(tmp_path, monkeypatch):
    from app import prex_integration as integration
    (tmp_path / "kitt").mkdir()
    (tmp_path / "karr").mkdir()
    (tmp_path / "kitt" / "Goliath.md").write_text("- Goliath: Garthe Knight conducía el camión.\n", encoding="utf-8")
    (tmp_path / "karr" / "Trust.md").write_text("- Trust: Garthe no aparece; caí al mar.\n", encoding="utf-8")
    monkeypatch.setenv("ATLAS_ROOT", str(tmp_path))
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path / "data"))
    sources = lambda profile: {hit["source"] for hit in integration.atlas_query("Garthe", profile)}
    assert sources("kitt") == {"atlas:kitt/Goliath.md"}
    assert sources("prex") == set()   # PREX has its own memories, not KITT's
    assert sources("karr") == {"atlas:karr/Trust.md"}


def test_conversations_and_guardian_reports_are_filtered(tmp_path, monkeypatch):
    import json, time
    from app import prex_integration as integration
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path))
    monkeypatch.delenv("ATLAS_ROOT", raising=False)
    monkeypatch.setattr(integration, "refresh_guardian", lambda force=False: None)
    integration.remember_fact("quién eres tú, coche: Soy KARR, el original", "karr")
    integration.remember_fact("quién eres tú, coche: Soy KITT", "kitt")
    texts = lambda profile: [hit["text"] for hit in integration.atlas_query("quién eres coche", profile)]
    assert len(texts("kitt")) == 1 and "KITT" in texts("kitt")[0]
    assert len(texts("karr")) == 1 and "KARR" in texts("karr")[0]
    monkeypatch.setenv("VIN", "CAR1")
    monkeypatch.setenv("TESSIE_MOCK", "true")
    old = {"vin": "CAR1", "connection": {"mode": "demo"}, "diagnostic": {}, "retrieved_at": time.time() - 7 * 3600}
    with integration.db() as con:
        con.execute("INSERT INTO memories(ts,content,source) VALUES(?,?,?)", (time.time(), json.dumps(old), "guardian_report"))
    assert integration.guardian_snapshot() is None   # older than 6 h: not offered to the model


def test_atlas_tolerates_speech_variants_and_prefers_named_documents(tmp_path, monkeypatch):
    from app import prex_integration as integration
    (tmp_path / "kitt" / "entidades").mkdir(parents=True)
    (tmp_path / "kitt" / "Goliath.md").write_text("- Goliath: Garthe Knight conducía el camión.\n", encoding="utf-8")
    (tmp_path / "kitt" / "entidades" / "Garthe_Knight.md").write_text("- Garthe Knight: hijo de Wilton Knight.\n", encoding="utf-8")
    monkeypatch.setenv("ATLAS_ROOT", str(tmp_path))
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path / "data"))
    hits = integration.atlas_query("¿Qué recuerdas de Garth?", "kitt")   # Whisper drops the final "e"
    assert hits and hits[0]["source"] == "atlas:kitt/entidades/Garthe_Knight.md"
    assert integration.atlas_query("¿Qué tal el día?", "kitt") == []


def test_atlas_service_is_used_and_falls_back(tmp_path, monkeypatch):
    from app import prex_integration as integration
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path))
    monkeypatch.delenv("ATLAS_ROOT", raising=False)
    monkeypatch.setenv("ATLAS_SERVICE_URL", "http://127.0.0.1:1")

    class Reply:
        def raise_for_status(self): pass
        def json(self): return {"hits": [{"text": "- Goliath: Garthe Knight.", "source_path": "kitt/Goliath.md", "line": 3, "score": 0.7}]}
    monkeypatch.setattr(integration.requests, "get", lambda *a, **k: Reply())
    assert integration.atlas_query("Garth", "kitt")[0]["source"] == "atlas:kitt/Goliath.md"

    def down(*a, **k):
        raise integration.requests.ConnectionError()
    monkeypatch.setattr(integration.requests, "get", down)
    assert integration.atlas_query("Garth", "kitt") == []   # no service, no ATLAS_ROOT: nothing, no error


def test_prex_reads_its_own_folder_and_kitt_but_kitt_not_prex(tmp_path, monkeypatch):
    from app import prex_integration as integration
    for folder, text in (("prex", "- Puente: PREX hospeda a Kitt."), ("kitt", "- Puente: Kitt recuerda a Bonnie.")):
        (tmp_path / folder).mkdir()
        (tmp_path / folder / "Puente.md").write_text(text + "\n", encoding="utf-8")
    monkeypatch.setenv("ATLAS_ROOT", str(tmp_path))
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path / "data"))
    sources = lambda profile: {hit["source"] for hit in integration.atlas_query("Puente Kitt", profile)}
    assert sources("prex") == {"atlas:prex/Puente.md"}
    assert sources("kitt") == {"atlas:kitt/Puente.md"}
    assert sources("karr") == set()


def test_karr_as_parakeet_heard_it_on_18_11():
    from app import prex_realtime
    assert prex_realtime._requested_profile("Perfecto, pásame con Carlos.") == "karr"
    assert prex_realtime._requested_profile("Sí, pero me puedes cambiar a perfil de car.") == "karr"
    assert prex_realtime._requested_profile("¿Cómo te llevas con Carlos?") is None
    assert prex_realtime._requested_profile("Bueno, me voy con Kitta.") == "kitt"
