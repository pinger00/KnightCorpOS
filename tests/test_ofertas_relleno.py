import pytest
from app.prex_ofertas_relleno import drop_help_offers, is_help_offer
from app.prex_llm_stream import sentence_events


@pytest.mark.parametrize("text,expected", [
    ("La batería está al 77 %. ¿Necesitas algo más?", "La batería está al 77 %."),
    ("Será la cobertura. Si quieres que revise los registros, dímelo.", "Será la cobertura."),
    ("It's locked. Let me know if you need anything else.", "It's locked."),
    ("Dime qué necesitas.", "Dime qué necesitas."),                        # the whole answer stays
    ("¿Lo probamos mañana en la autopista?", "¿Lo probamos mañana en la autopista?"),   # a concrete proposal stays
    ("Hace frío. ¿Quieres que ponga el asiento al dos?", "Hace frío. ¿Quieres que ponga el asiento al dos?"),
])
def test_filler_offers_are_dropped(text, expected):
    assert drop_help_offers(text) == expected


def test_streaming_skips_a_closing_offer():
    events = list(sentence_events(iter(["Vamos bien de batería. ", "¿Hay algo más que necesites?"]), lambda s: s.strip(),
                                  lambda s: False, lambda: "", skip=is_help_offer))
    assert [e["text"] for e in events if e["type"] == "sentence"] == ["Vamos bien de batería."]
