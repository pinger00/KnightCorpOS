from tessie_mcp.alert_dictionary import _entries, dictionary_key, enrich_alert_groups, lookup_alert, translations_for


def test_dictionary_finds_a_full_tessie_code_locally():
    entry = lookup_alert("DI_u002_shiftDenied")
    assert entry is not None
    assert entry["key"] == "di_u002"
    assert "shifting" in entry["definition_original"].lower()
    assert entry["translation_status"] == "automatic"
    assert "marcha" in entry["translation_es"].lower()
    assert set(entry["translations"]) == {"es", "ca", "eu", "gl", "en"}
    assert "gear shift" in entry["translations"]["en"].lower()


def test_dictionary_key_and_group_enrichment_are_non_destructive():
    assert dictionary_key("THC_u0005_cabinHVACLimited_PT") == "thc_u0005"
    groups = [{"code": "GTW_w182_parkAssistFailure", "description": "original"}]
    enrich_alert_groups(groups)
    assert groups[0]["description"] == "original"
    assert groups[0]["community_dictionary"]["key"] == "gtw_w182"


def test_touchscreen_alert_has_a_useful_spanish_explanation():
    entry = lookup_alert("MCU_w004_TouchScreenError")

    assert entry is not None
    assert entry["key"] == "mcu_w004"
    assert "pantalla táctil" in entry["translations"]["es"].lower()
    assert "reiniciar" in entry["translations"]["es"].lower()


def test_every_local_dictionary_entry_has_all_interface_languages():
    assert len(_entries()) == 8314
    for entry in _entries().values():
        translations = translations_for(entry["title"])
        assert set(translations) == {"es", "ca", "eu", "gl", "en"}
        assert all(value.strip() for value in translations.values())
