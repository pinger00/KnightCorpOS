"""WhatsApp por voz en inglés: la orden se entiende y el mensaje sale tal cual, sin pasar por el traductor."""
import pytest

from app import prex_idiomas as i
from app import prex_ofertas
from app import prex_realtime as rt
from app import prex_whatsapp as wa


@pytest.fixture(autouse=True)
def limpio(monkeypatch):
    monkeypatch.setenv("PREX_TRADUCCIONES", "false")
    monkeypatch.setattr(i, "_memoria", {})
    i._propias.clear()
    for d in (wa._chats, wa._ultimo, wa._dialogo):
        d.clear()
    wa._vistos.clear()
    wa._estado.update(texto="", t=0.0)
    for p in ("prex", "kitt", "karr"):
        prex_ofertas.olvidar(p)


def _con(nombre="Marta García", texto="¿Vienes a cenar?", key="k", grupo="", mid="a", now=0, leido=True):
    wa.recibir([{"id": mid, "key": key, "nombre": nombre, "texto": texto, "grupo": grupo}], now=now)
    if leido:
        wa.leer("prex", key, now=now + 1, preguntar=False)


def _di(texto, now=5, traducido="xx"):
    return wa.atender_en("prex", texto, "en", traducido, now=now)


def _en(r):
    return i.salida(r["decir"], "en")


@pytest.mark.parametrize("frase, texto", [
    ("Tell her I'm on my way.", "I'm on my way"),
    ("Tell him that's fine", "That's fine"),
    ("Tell them that I'll be late.", "I'll be late"),
    ("Tell her to call me", "Call me"),
    ("Yes, tell her I'll be there in ten minutes", "I'll be there in ten minutes"),
    ("Please tell Marta that dinner is ready", "Dinner is ready"),
    ("Reply that I'm driving", "I'm driving"),
    ("Reply saying I'm driving", "I'm driving"),
    ("Reply: on my way", "On my way"),
    ("Reply to Marta saying I'm almost home", "I'm almost home"),
    ("Reply to Marta García that I can't talk now", "I can't talk now"),
    ("Reply to Marta García, I can't talk now", "I can't talk now"),
    ("Can you reply to her and say that I love her?", "I love her?"),
    ("Text Marta I'm outside", "I'm outside"),
    ("Text her back that it's okay", "It's okay"),
    ("Send Marta a message", None),
    ("Send Marta García a message saying I'm late", "I'm late"),
    ("Send a message to Marta saying the car is charging", "The car is charging"),
    ("Send her a message saying good night", "Good night"),
    ("Reply to the last message that I agree", "I agree"),
    ("Reply to the message from Marta that I agree", "I agree"),
    ("Answer her: yes, of course", "Yes, of course"),
    ("Message Marta saying ¿qué tal?", "Qué tal?"),
    ("Hey, reply to it with thanks", "Thanks"),
    ("Tell her I\u2019m late", "I'm late"),
    ("Tell her contest the fine", "Contest the fine"),
])
def test_de_una_vez(frase, texto):
    _con()
    r = _di(frase)
    if texto is None:
        assert _en(r) == "What shall I say to Marta García?"
    else:
        assert r["confirmar"] == {"key": "k", "nombre": "Marta García", "texto": texto}


@pytest.mark.parametrize("frase", ["Reply", "Reply to her", "Answer Marta", "Reply to the message", "Ask her if she's coming",
                                   "I want to reply", "Reply to it", "Write back to her"])
def test_pide_el_texto(frase):
    _con()
    assert _en(_di(frase)) == "What shall I say to Marta García?"
    assert _di("Yes", now=6)["confirmar"]["texto"] == "Yes"


@pytest.mark.parametrize("frase", ["Tell me a joke", "Turn on the air con", "Write a story about KITT", "Answer my question",
                                   "Tell us where we are", "What's the weather like?", "Text size bigger", "Send the car home",
                                   "Any error messages from Guardian?", "Send me a message when we arrive", "Reply hazy, try again", "What did I miss in the news"])
def test_lo_demas_sigue_su_camino(frase):
    _con()
    assert _di(frase) is None


def test_dialogo_entero():
    _con(leido=False)
    assert i.salida(wa.pregunta("k")["prex"], "en") == "You have a message from Marta García. Shall I read it?"
    leido = wa.resolver_oferta("prex", {"key": "k"}, i.entrada("Yes, read it.", "en"), now=1)
    assert i.salida(leido, "en") == "Marta García says: ¿Vienes a cenar? Do you want to reply to Marta García?"
    assert _en(_di("Yes please", now=2)) == "What shall I say to Marta García?"
    c = _di("Tell the kids I love them", now=3)["confirmar"]
    assert c["texto"] == "Tell the kids I love them"          # lo dictado es el mensaje, diga lo que diga
    assert i.salida(wa.confirmacion(c), "en") == "To Marta García: “Tell the kids I love them”. Shall I send it?"


@pytest.mark.parametrize("frase", ["Cancel", "Never mind.", "Forget it", "Don't send anything", "No, cancel that"])
def test_cancelar(frase):
    _con()
    _di("Reply to her")
    assert _en(_di(frase, now=6)) == "OK, I am not sending anything."


@pytest.mark.parametrize("frase", ["No.", "Not now", "No thanks"])
def test_no_contestar(frase):
    _con(leido=False)
    wa.leer("prex", "k", now=1)
    assert _en(_di(frase, now=2)) == "OK."


@pytest.mark.parametrize("frase", ["Do I have any messages?", "Any new WhatsApps?", "Read me my messages", "Check my messages",
                                   "What does the message say?", "Read it", "Who texted me?"])
def test_hay_mensajes(frase):
    _con(leido=False)
    assert _en(_di(frase)).startswith("Marta García says: ¿Vienes a cenar?")
    assert _en(_di("Any messages?", now=6)) in ("There are no new ones. The last one was from Marta García.",)


def test_nadie_conocido_y_sin_chat():
    assert _en(_di("Reply to her that I'm late")) == wa._SIN_CHAT_EN
    _con()
    assert _en(_di("Send a message to Peter saying hello")) == \
        "I have no recent message from Peter, and I can only reply to people who have written. The last one is from Marta García."
    assert _di("Tell Peter I'm late") is None


def test_dos_chats_y_grupo():
    _con()
    _con(nombre="John", texto="See you", key="g", grupo="Family", mid="b", now=2)
    assert _di("Reply to Marta that I'm late")["confirmar"]["key"] == "k"
    assert _di("Reply to the Family group that I'm late")["confirmar"] == {"key": "g", "nombre": "Family", "texto": "I'm late"}
    _con(nombre="John", texto="Hello", key="g", grupo="Family", mid="c", now=9, leido=False)
    assert i.salida(wa.leer("prex", "g", now=10), "en") == \
        "In the group Family. John says: Hello. Do you want to reply to the group Family?"


def test_si_no_se_reconoce_nunca_se_envia_la_traduccion():
    _con()
    r = _di("Let Marta know I'm late", traducido="Dile a Marta que llego tarde")
    assert "confirmar" not in r and _en(r) == "What shall I say to Marta García?"
    assert _di("I'm running late", now=6)["confirmar"]["texto"] == "I'm running late"


def test_por_el_router_nada_pasa_por_el_modelo_guardado(client, monkeypatch, tmp_path):
    """Todo el recorrido por /api/lmstudio/chat: se envía en inglés y el fichero de traducciones no ve los mensajes."""
    monkeypatch.setenv("PREX_TRADUCCIONES", "true")
    monkeypatch.setattr(i, "GUARDADAS", tmp_path / "traducciones")
    monkeypatch.setattr(rt, "_lmstudio_completion", lambda m, *a, **k: pytest.fail("al modelo: " + m[-1]["content"]))
    import time
    _con(texto="Mi clave es Ruiseñor", now=time.time() - 5)
    historia = []

    def dice(texto):
        r = client.post("/api/lmstudio/chat", json={"text": texto, "profile": "prex", "language": "en",
                                                    "history": historia}).get_json()
        historia.extend([{"role": "user", "content": texto}, {"role": "assistant", "content": r["answer"]}])
        return r
    assert dice("Read it again")["answer"] == "There are no new ones. The last one was from Marta García."
    assert dice("Reply to Marta")["answer"] == "What shall I say to Marta García?"
    assert dice("Sure, the spare key is under the mat")["answer"] == \
        "To Marta García: “Sure, the spare key is under the mat”. Shall I send it?"
    r = dice("Yes, send it.")
    assert r["client_actions"][0]["text"] == "Sure, the spare key is under the mat"
    guardado = "".join(f.read_text() for f in (tmp_path / "traducciones").glob("*"))
    assert "Marta" not in guardado and "spare key" not in guardado and "Ruiseñor" not in guardado


def test_la_voz_lo_dice_a_trozos_sin_traducir(monkeypatch):
    monkeypatch.setattr(rt, "_lmstudio_completion", lambda *a, **k: pytest.fail("no debe traducirse"))
    _con(leido=False, texto="Ya he llegado a la estación. ¿Dónde estás?")
    dicho = i.salida(wa.leer("prex", "k", now=1), "en")
    for trozo in ("Marta García says: Ya he llegado a la estación.", "¿Dónde estás?", dicho):
        assert i.salida(trozo, "en") == trozo


def test_una_orden_igual_a_un_mensaje_dictado_sigue_siendo_orden(monkeypatch):
    monkeypatch.setattr(rt, "_lmstudio_completion", lambda *a, **k: ({"content": "Sube la música"}, "m"))
    _con()
    _di("Reply to her")
    _di("Turn the music up", now=6)
    assert i.entrada("Turn the music up", "en") == "Sube la música"
