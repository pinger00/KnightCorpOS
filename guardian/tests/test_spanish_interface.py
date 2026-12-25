from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def test_interface_is_currently_spanish_only():
    javascript = (ROOT / "tessie_mcp" / "static" / "guardian.js").read_text(encoding="utf-8")
    html = (ROOT / "tessie_mcp" / "static" / "index.html").read_text(encoding="utf-8")

    assert 'const AVAILABLE_LANGUAGES = new Set(["es"])' in javascript
    assert 'id="language-select"' not in html
    assert "VEHICLE INTELLIGENCE" not in html
    assert "INTELIGENCIA DEL VEHÍCULO" in html


def test_spanish_charge_copy_includes_comparison_reason_function():
    """La vista de cargas siempre invoca ``copy.reason(item)``."""
    javascript = (ROOT / "tessie_mcp" / "static" / "guardian.js").read_text(encoding="utf-8")

    assert "reason: item => item.comparison_reason" in javascript


def test_alert_originals_are_separated_from_spanish_explanation():
    javascript = (ROOT / "tessie_mcp" / "static" / "guardian.js").read_text(encoding="utf-8")

    assert "DESCRIPCIÓN EN CASTELLANO" in javascript
    assert "MENSAJE ORIGINAL DEL VEHÍCULO" in javascript
    assert "Ver impacto original publicado por Tessie" in javascript


def test_diagnostic_history_uses_readable_text_sizes():
    css = (ROOT / "tessie_mcp" / "static" / "guardian-additions.css").read_text(encoding="utf-8")

    assert ".watch-card b { font-size: 14px; }" in css
    assert ".watch-card small { font-size: 13px;" in css
    assert ".subsystem-body > p { font-size: 14px;" in css
    assert ".subsystem-evidence li {" in css
    assert "font-size: 13px; line-height: 1.45;" in css
    assert ".subsystem-description { font-size: 14px;" in css
    assert ".battery-health-metrics article > span { font-size: 13px;" in css
    assert ".battery-health-metrics article > small { font-size: 13px;" in css
    assert "#battery-health-method-copy { font-size: 13px;" in css
    assert ".evidence-row b { font-size: 14px;" in css
    assert ".evidence-row small { font-size: 13px;" in css
    assert ".evidence-row p { font-size: 14px;" in css
    assert ".evidence-action { font-size: 13px;" in css
    assert ".method-chip b," in css
    assert ".point-inspector p { font-size: 13px;" in css
    assert "th,\ntd { font-size: 13px;" in css
    assert ".charge-session time," in css
    assert ".standby-session time," in css
    assert ".command-tabs button," in css
