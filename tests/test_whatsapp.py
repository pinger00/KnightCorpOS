import importlib


def _wa():
    from app import prex_whatsapp
    return importlib.reload(prex_whatsapp)


def test_anuncia_una_vez_y_agrupa():
    wa = _wa()
    m = {"id": "1", "key": "k-laura", "nombre": "Laura", "grupo": "", "texto": "¿Dónde estás?"}
    assert wa.recibir([m], now=100) == ["k-laura"]
    assert wa.recibir([m], now=101) == []                       # mismo id: repetido
    assert wa.recibir([dict(m, id="2", texto="Llámame")], now=120) == []   # dentro del minuto: se lee junto
    assert wa.pregunta("k-laura")["prex"] == "Tienes 2 mensajes de Laura. ¿Te los leo?"
    assert wa.recibir([dict(m, id="3", texto="Hola")], now=200) == ["k-laura"]


def _con(nombre="Laura", texto="¿Llegas a cenar?", key="k", **k):
    wa = _wa()
    from app import prex_ofertas
    for p in ("prex", "kitt", "karr"):
        prex_ofertas.olvidar(p)
    wa.recibir([dict({"id": "a", "key": key, "nombre": nombre, "texto": texto}, **k)], now=0)
    return wa


def test_dialogo_guiado():
    wa = _con()
    assert wa.resolver_oferta("prex", {"key": "k"}, "Sí, léemelo.", now=1) == \
        "Laura dice: ¿Llegas a cenar? ¿Quieres contestar a Laura?"
    assert wa.atender("prex", "Sí.", now=2) == {"decir": "¿Qué le digo a Laura?"}
    assert wa.atender("prex", "Sí, gracias.", now=3) == {"confirmar": {"key": "k", "nombre": "Laura", "texto": "Sí, gracias"}}
    assert wa.atender("prex", "Sí, gracias.", now=4) is None          # el diálogo ya terminó


def test_dialogo_no_y_cancelar():
    wa = _con()
    wa.leer("prex", "k", now=1)
    assert wa.atender("prex", "No, gracias", now=2) == {"decir": "Vale."}
    assert wa.atender("prex", "Contéstale", now=3) == {"decir": "¿Qué le digo a Laura?"}
    assert wa.atender("prex", "Déjalo", now=4) == {"decir": "Vale, no envío nada."}
    wa.atender("prex", "Contéstale", now=5)
    assert wa.atender("prex", "Sí, gracias", now=5 + wa.DIALOGO_S + 1) is None   # tarde: ya no es el dictado
    wa.atender("prex", "Contéstale", now=200)
    assert wa.atender("prex", "Dile que abra la puerta del garaje", now=201)["confirmar"]["texto"] == "Abra la puerta del garaje"


def test_de_una_vez():
    wa = _con()
    wa.leer("prex", "k", now=1)
    for frase, texto in (("Contéstale que llego en diez minutos.", "Llego en diez minutos"),
                         ("Sí, dile que ya voy", "Ya voy"),
                         ("No, dile que mañana", "Mañana"),
                         ("Respóndele a Laura: guárdame algo", "Guárdame algo"),
                         ("Envíale. Sí, gracias.", "Sí, gracias"),
                         ("envíale gracias ya funciona", "Gracias ya funciona"),
                         ("Envía un mensaje a Laura que salgo ahora", "Salgo ahora")):
        assert wa.atender("prex", frase, now=5)["confirmar"]["texto"] == texto, frase
    assert wa.atender("karr", "Contéstale que vale", now=5)["confirmar"]["nombre"] == "Laura"


def test_frases_reales_de_kc_15_12():
    wa = _con("MARTA .....", "Hola", "0|com.whatsapp|1|AbCdEf=\n|10170")
    wa.leer("prex", list(wa._chats)[0], now=1)
    pide = {"decir": "¿Qué le digo a Marta?"}
    for frase in ("Envió un mensaje a Marca.", "Eh, quiero responder a Marca.", "Quiero responder el último mensaje de Marta.",
                  "Contestale a Marta."):
        assert wa.atender("prex", frase, now=5) == pide, frase
    r = wa.atender("prex", "Contesta Marta. Gracias, ya te he recibido.", now=6)["confirmar"]
    assert r == {"key": "0|com.whatsapp|1|AbCdEf=\n|10170", "nombre": "Marta", "texto": "Gracias, ya te he recibido"}


def test_sin_chat_no_llega_al_modelo():
    wa = _wa()
    for frase in ("Envíale. Sí, gracias.", "envíale gracias ya funciona", "Contéstale que voy", "Envía un mensaje a Marta"):
        assert "decir" in wa.atender("prex", frase, now=5), frase
    for frase in ("Envíale al coche el Mercadona de Reus", "Dile a KITT que venga", "Responde a mi pregunta",
                  "¿Qué tiempo hace?", "Sí", "Llévame a casa"):
        assert wa.atender("prex", frase, now=5) is None, frase


def test_otra_persona():
    wa = _con()
    wa.leer("prex", "k", now=1)
    assert "ningún mensaje reciente de Pedro" in wa.atender("prex", "Contéstale a Pedro que sí", now=5)["decir"]
    assert wa.atender("prex", "Contéstale que sí", now=2 + wa.RESPONDER_S)["decir"] == wa._SIN_CHAT


def test_no_y_otras_cosas():
    wa = _con()
    o = {"tipo": "whatsapp", "key": "k"}
    assert wa.resolver_oferta("prex", o, "No, luego", now=1) == "Vale, luego."
    assert wa.resolver_oferta("prex", o, "¿A qué hora llegamos?", now=1) is None


def test_grupo():
    wa = _wa()
    wa.recibir([{"id": "a", "key": "g", "nombre": "Laura", "grupo": "Familia", "texto": "Ya estoy"},
                {"id": "b", "key": "g", "nombre": "Marta", "grupo": "Familia", "texto": "Yo también"}], now=0)
    assert wa.pregunta("g")["prex"] == "Tienes 2 mensajes de Marta en el grupo Familia. ¿Te los leo?"
    assert wa.leer("prex", "g", now=1) == "En el grupo Familia. Laura dice: Ya estoy. Marta dice: Yo también. ¿Quieres contestar en el grupo Familia?"
    assert wa.atender("prex", "dile que ahora voy", now=2)["confirmar"]["nombre"] == "Familia"


def test_oferta_y_t():
    wa = _con("MARTA .....", "Hola")
    from app import prex_ofertas
    assert wa.pregunta("k")["prex"] == "Tienes un mensaje de Marta. ¿Te lo leo?"
    prex_ofertas.ofrecer("prex", {"tipo": "whatsapp", "key": "k"}, now=0)
    assert prex_ofertas.resolver("prex", "T", None, now=1) == "No te he entendido. ¿Te lo leo?"
    assert prex_ofertas.resolver("prex", "Sí", None, now=2).startswith("Marta dice: Hola.")


def test_hay_algun_mensaje():
    wa = _wa()
    assert "desde que arranqué" in wa.consultar("prex", "¿Hay algún mensaje?")
    wa._estado["texto"] = "permiso=true conectado=false"
    assert "no ha conectado" in wa.consultar("prex", "¿Tengo algún WhatsApp?")
    wa._estado["texto"] = "permiso=true conectado=true"
    assert wa.consultar("prex", "¿Hay algún mensaje?") == "No me ha llegado ningún WhatsApp nuevo."
    wa.recibir([{"id": "a", "key": "k", "nombre": "Laura", "texto": "Hola"}], now=0)
    assert wa.atender("prex", "Leelo", now=1)["decir"].startswith("Laura dice: Hola.")
    assert "El último era de Laura" in wa.atender("prex", "¿Hay algún mensaje?", now=2)["decir"]
    for q in ("¿Hay algún mensaje de error del coche?", "¿Qué hay de nuevo?", "Mira el tráfico"):
        assert wa.consultar("prex", q) is None


def test_sobrevive_al_reinicio(tmp_path):
    import os
    wa = _con("Marta", "secreto", "k\n1")
    wa._fichero = str(tmp_path / "chats.json")
    wa.leer("prex", "k\n1", now=100)
    assert "secreto" not in open(wa._fichero).read() and os.stat(wa._fichero).st_mode & 0o777 == 0o600
    f, wa = wa._fichero, _wa()
    wa._fichero = f; wa._chats.clear(); wa._ultimo.clear(); wa._recuperar(now=200)
    assert wa.atender("prex", "Envíale. Sí, gracias.", now=210)["confirmar"] == {"key": "k\n1", "nombre": "Marta", "texto": "Sí, gracias"}


def test_si_con_envialo_confirma():
    from app.prex_realtime import _YES
    assert _YES.fullmatch("Sí, envíalo.") and _YES.fullmatch("envíalo") and _YES.fullmatch("Sí, envía.")


def test_al_coche_solo_destinos():
    from app.prex_realtime import _asks_for_navigation as nav
    assert not nav("Envíale. Sí, gracias.") and not nav("envíale gracias ya funciona", [{"role": "user", "content": "¿Tengo algún mensaje?"}])
    assert nav("Vale, pues dame Major, número 4 de Montblanc")
    assert nav("Envía el Mercadona al coche") and nav("Envíalo", [{"role": "user", "content": "Busca la ruta a Reus"}])


def test_recorrido_completo_por_el_router(client, monkeypatch):
    """Un mensaje de principio a fin, sin que nada llegue al modelo."""
    from app import prex_realtime, prex_whatsapp as wa, prex_ofertas, prex_avisos_ruta
    for d in (wa._chats, wa._ultimo, wa._dialogo):
        d.clear()
    del wa._vistos[:]
    prex_ofertas.olvidar("prex")
    monkeypatch.setattr(prex_realtime, "_lmstudio_completion", lambda *a, **k: (_ for _ in ()).throw(AssertionError("no debe usar el LLM")))
    key = "0|com.whatsapp|1|AbCdEf=\n|10170"
    di = lambda t: client.post('/api/lmstudio/chat', json={'text': t, 'profile': 'prex', 'language': 'es', 'history': []}).json
    r = client.post('/api/whatsapp/nuevos', json={"mensajes": [{"id": "e2e", "key": key, "nombre": "MARTA .....", "texto": "Prueba"}]})
    assert r.json["anunciados"] == 1
    assert any("Marta" in a["texto"] for a in prex_avisos_ruta.pending(0, perfil="prex"))
    assert di("Sí")["answer"] == "Marta dice: Prueba. ¿Quieres contestar a Marta?"
    assert di("Sí")["answer"] == "¿Qué le digo a Marta?"
    assert di("Gracias, ya funciona.")["answer"] == "Le digo a Marta: «Gracias, ya funciona». ¿Lo envío?"
    assert di("Sí, envía.")["client_actions"] == [
        {"client_action": "whatsapp_reply", "key": key, "text": "Gracias, ya funciona", "nombre": "Marta"}]
    assert di("Envíale. Sí, gracias.")["answer"] == "Le digo a Marta: «Sí, gracias». ¿Lo envío?"
    assert di("No")["answer"] == "Vale, no lo hago."


def test_frases_17_43_y_17_54():
    wa = _wa()
    for frase in ("Responde Marta.", "Responde Marta, gracias por tu mensaje.", "Responder no.", "Contest that ya voy.",
                  "No, es un mensaje de WhatsApp."):
        assert "WhatsApp al que contestar" in wa.atender("prex", frase, now=5)["decir"], frase
    for frase in ("Responde a mi pregunta", "Responde bien", "contesta la pregunta", "Contéstame", "responde en catalán"):
        assert wa.atender("prex", frase, now=5) is None, frase
    wa = _con("Marta", "Hola")
    wa.leer("prex", "k", now=1)
    assert wa.atender("prex", "Contest that ya voy.", now=5)["confirmar"]["texto"] == "Ya voy"
    assert wa.atender("prex", "Responde Marta, gracias por tu mensaje.", now=5)["confirmar"]["texto"] == "Gracias por tu mensaje"
    assert wa.atender("prex", "No, es un mensaje de WhatsApp.", now=5)["decir"] == \
        "El último WhatsApp es de Marta. ¿Quieres contestar a Marta?"
    assert wa.atender("prex", "Sí", now=6)["decir"] == "¿Qué le digo a Marta?"


def test_nunca_inventa_mensajes():
    """17:32-17:57, respuestas reales del modelo: ninguna debe llegar a the driver."""
    wa = _wa()
    for r in ("El mensaje de Marta es que te ha mandado un par de fotos del nuevo circuito de pruebas.",
              "Marta te ha enviado un mensaje. ¿Quieres que lo lea?", "Te informo que hay un mensaje pendiente de lectura para ti.",
              "Te ha llegado un mensaje de Alex. Dice: «Déjame mirarlo con calma»", "El mensaje de Alex dice: «Está seguro.»",
              "El mensaje ha sido enviado. Vamos bien por aquí.", "El mensaje es: Déjame mirarlo con calma.",
              "El mensaje de Marca es sobre tiendas de natación.",
              "Entendido. No puedo interactuar con aplicaciones externas como WhatsApp; mi función se limita al coche."):
        assert wa.inventa_mensaje(r), r
    for r in ("Parece que no recibí tu mensaje. ¿Quieres otra canción?", "Es predecible, pero el mensaje carece de filo.",
              "Deberías revisar si hay algún mensaje de error específico en la pantalla.", "Entiendo el mensaje, Alex.",
              "Un conflicto de prioridades en los mensajes que llegan al bus."):
        assert not wa.inventa_mensaje(r), r


def test_frases_17_55():
    wa = _wa()
    for frase in ("Revisaba mensajes de Marta.", "Sí. Sí, léelo.", "Envía mensaje a Marca.",
                  "No, quiero enviar un mensaje de WhatsApp a Marta."):
        assert wa.atender("prex", frase, now=5), frase
    wa = _con("Marta", "Hola")
    wa.leer("prex", "k", now=1)
    for frase in ("Envía mensaje a Marca.", "No, quiero enviar un mensaje de WhatsApp a Marta."):
        assert wa.atender("prex", frase, now=5) == {"decir": "¿Qué le digo a Marta?"}, frase


def test_la_conversacion_reciente_no_guarda_mensajes():
    from app import prex_reciente as rc
    for t in ("Marta dice: Nos vemos a las ocho. ¿Quieres contestar a Marta?", "En el grupo Familia. Laura dice: Ya estoy.",
              "Le digo a Marta: «Ya voy». ¿Lo envío?", "El mensaje de Marta es que te ha mandado un par de fotos."):
        assert rc._de_mensajes(t), t
    for t in ("Guardián advierte: tienes dos puntos a revisar.", "La batería está al 49 %."):
        assert not rc._de_mensajes(t), t
