import json

import pytest

from app import prex_realtime as rt

FESTIVAL = [{"role": "user", "content": "Vamos a una fiesta de brujas en Sant Feliu Sasserra"},
            {"role": "assistant", "content": "Suena interesante."}]


def query(call):
    return json.loads(call["function"]["arguments"])["query"] if call else None


@pytest.fixture(autouse=True)
def no_previous_search(monkeypatch):
    monkeypatch.setattr(rt, "_last_web_search", {"query": "", "at": 0.0})


def test_search_it_lets_the_model_write_the_query():
    # «¿Puedes buscarlo?» after naming the festival; «No, búscalos» once followed «Sí, sí, llévame ahí».
    assert rt._web_search_call("¿Puedes buscarlo?", FESTIVAL) == "model"
    assert rt._web_search_call("No, búscalos.", FESTIVAL) == "model"
    assert rt._web_search_call("Bueno, tenemos el 33, hay que mirarlo eso, eh.", FESTIVAL) is None


def test_search_on_the_web_uses_its_own_words():
    assert query(rt._web_search_call("Busca en internet qué es Grok", [])) == "que es grok"
    assert rt._web_search_call("Míralo en internet", FESTIVAL) == "model"
    assert query(rt._web_search_call("No puedes buscar información sobre Grok en internet.", [])) == "grok"


def test_follow_up_after_a_recent_search(monkeypatch):
    assert rt._web_search_call("¿Dónde es?", FESTIVAL) is None          # no search yet
    rt._remember_web_search("fiesta bruja Sant Feliu Sasserra")
    assert query(rt._web_search_call("¿Dónde es?", FESTIVAL)) == "fiesta bruja Sant Feliu Sasserra donde es"
    assert query(rt._web_search_call("¿Y hay algún mercado?", FESTIVAL)).endswith("hay algun mercado")
    assert rt._web_search_call("Sí, pues necesito saber qué van a hacer. Hay algún mercado, hay algo que hay.", FESTIVAL)
    for statement in ("Pues hay atascos.", "Cuando alguien estornuda se suele decir salud.", "Dónde es"):
        assert rt._web_search_call(statement, FESTIVAL) is None, statement   # follow-ups are questions
    monkeypatch.setattr(rt, "_last_web_search", {"query": "fiesta", "at": rt.time.monotonic() - 600})
    assert rt._web_search_call("¿Dónde es?", FESTIVAL) is None          # too long ago


@pytest.mark.parametrize("said", ["busca un supercargador cerca", "llévame al restaurante más cercano",
                                  "qué opinas de Grok", "abre el puerto de carga",
                                  "¿Cuánto me queda de batería?", "¿Dónde está el coche?",
                                  "A ver, ¿dónde estamos? Búscalo tú mismo."])
def test_places_opinions_and_orders_stay_with_the_model(said):
    rt._remember_web_search("fiesta bruja")
    assert rt._web_search_call(said, FESTIVAL) is None


def found(calls):
    return lambda name, args: calls.append((name, args)) or {"resultados": [{"titulo": "Fira", "resumen": "Sant Feliu Sasserra", "url": "u"}], "frase": "ok"}


def test_chat_runs_a_follow_up_search_without_the_model_choosing(client, monkeypatch):
    calls = []
    monkeypatch.setattr(rt, "execute_realtime_tessie_tool", found(calls))
    monkeypatch.setattr(rt, "_needs_tool", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no hace falta clasificar")))
    monkeypatch.setattr(rt, "_lmstudio_completion", lambda *a, **k: ({"role": "assistant", "content": "Es en Sant Feliu Sasserra."}, "m"))
    rt._remember_web_search("fiesta bruja Sant Feliu Sasserra")
    r = client.post('/api/lmstudio/chat', json={'text': '¿Dónde es?', 'profile': 'kitt', 'language': 'es', 'history': FESTIVAL})
    assert r.status_code == 200
    assert calls == [("search_web", {"query": "fiesta bruja Sant Feliu Sasserra donde es"})]


def test_search_it_always_offers_the_tools(client, monkeypatch):
    calls, offered = [], []
    monkeypatch.setattr(rt, "execute_realtime_tessie_tool", found(calls))

    def model(messages, tools, choice, **k):
        offered.append(sorted(rt._tool_names(tools)))
        if len(offered) == 1:
            return {"role": "assistant", "content": "", "tool_calls": [{"id": "1", "type": "function", "function": {
                "name": "search_web", "arguments": '{"query": "fiesta brujas Sant Feliu Sasserra"}'}}]}, "m"
        return {"role": "assistant", "content": "Es la Fira de les Bruixes."}, "m"
    monkeypatch.setattr(rt, "_lmstudio_completion", model)
    r = client.post('/api/lmstudio/chat', json={'text': '¿Puedes buscarlo?', 'profile': 'kitt', 'language': 'es', 'history': FESTIVAL})
    assert r.status_code == 200
    assert {"search_web", "search_places"} <= set(offered[0])   # «No, búscalos» meant workshops
    assert calls == [("search_web", {"query": "fiesta brujas Sant Feliu Sasserra"})]
    assert rt._last_web_search["query"] == "fiesta brujas Sant Feliu Sasserra"
