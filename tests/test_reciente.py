"""Memoria de los últimos minutos por perfil en el servidor (prex_reciente)."""
from app import prex_avisos_ruta as a
from app import prex_reciente as r


def test_por_perfil_alterna_y_caduca():
    r.anotar("kitt", "user", "¿cómo vamos de batería?", now=0)
    r.anotar("kitt", "assistant", "Al 80 %.", now=1)
    r.anotar("karr", "user", "hola", now=2)
    assert r.reciente("kitt", now=10) == [{"role": "user", "content": "¿cómo vamos de batería?"},
                                          {"role": "assistant", "content": "Al 80 %."}]
    assert r.reciente("karr", now=10) == []                 # pregunta sin respuesta: no se manda suelta
    assert r.reciente("prex", now=10) == []
    assert r.reciente("kitt", now=r.VENTANA_S + 2) == []    # pasados los minutos, fuera


def test_sobrevive_a_reiniciar(monkeypatch):
    r.anotar("prex", "user", "apunta esto", now=100)
    r.anotar("prex", "assistant", "Apuntado.", now=101)
    monkeypatch.setattr(r, "_cargado", None)                # como un PREX recién arrancado
    r._turnos.clear()
    assert len(r.reciente("prex", now=200)) == 2


def test_aviso_una_vez_y_como_pareja():
    a._queue.clear()
    a.announce({"prex": "Atasco en la AP-7.", "kitt": "Alex, atasco en la AP-7.", "karr": "Atasco. Qué sorpresa."},
               now=1000.0)
    a.pending(0, now=1001.0, perfil="kitt")
    a.pending(0, now=1002.0, perfil="kitt")                  # otro móvil pide lo mismo
    h = r.reciente("kitt", now=1003.0)
    assert h == [{"role": "user", "content": r.AVISO_NOTA}, {"role": "assistant", "content": "Alex, atasco en la AP-7."}]
    assert r.reciente("karr", now=1003.0) == []              # KARR no lo oyó
    a._queue.clear()


def test_el_chat_usa_y_guarda_lo_reciente(client, monkeypatch):
    from app import prex_realtime as rt
    enviados = []

    def fake(messages, *a, **k):
        enviados.append(messages)
        return {"role": "assistant", "content": "Que te llamas Alex."}, "m"
    monkeypatch.setattr(rt, "_needs_tool", lambda *a, **k: False)
    monkeypatch.setattr(rt, "_lmstudio_completion", fake)
    r.anotar("kitt", "user", "me llamo Alex")
    r.anotar("kitt", "assistant", "Encantado, Alex.")
    resp = client.post("/api/lmstudio/chat", json={"text": "¿qué te acabo de decir?", "profile": "kitt", "history": []})
    assert resp.status_code == 200
    textos = [m.get("content") for m in enviados[0]]
    assert "me llamo Alex" in textos and "Encantado, Alex." in textos     # aunque el navegador no mandó historial
    assert r.reciente("kitt")[-2:] == [{"role": "user", "content": "¿qué te acabo de decir?"},
                                       {"role": "assistant", "content": resp.get_json()["answer"]}]
    assert r.reciente("karr") == []
