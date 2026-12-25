"""Otros idiomas: entran y salen traducidos; el castellano no pasa por aquí."""
import json

import pytest

from app import prex_idiomas as i
from app import prex_realtime as rt


@pytest.fixture(autouse=True)
def limpio(monkeypatch):
    monkeypatch.setenv("PREX_TRADUCCIONES", "false")
    monkeypatch.setattr(i, "_memoria", {})
    monkeypatch.setattr(i, "GUARDADAS", i.Path("/no/existe"))


def _modelo(monkeypatch, respuestas):
    dichas = []

    def fingido(messages, *a, **k):
        dichas.append(messages[-1]["content"])
        r = respuestas.get(messages[-1]["content"], "")
        if isinstance(r, Exception):
            raise r
        return {"content": r}, "m"
    monkeypatch.setattr(rt, "_lmstudio_completion", fingido)
    return dichas


def _post(client, text, language):
    return client.post("/api/lmstudio/chat", json={"text": text, "profile": "prex", "language": language, "history": []})


def test_en_castellano_no_interviene(monkeypatch):
    dichas = _modelo(monkeypatch, {})
    assert i.entrada("Pon música", "es") == "Pon música" and i.salida("Son las 3.", "es") == "Son las 3."
    assert dichas == []


def test_orden_en_ingles_hace_lo_mismo(client, monkeypatch):
    dichas = _modelo(monkeypatch, {"Turn on the turbine": "Activa la turbina", "Activa la turbina": "x"})
    en, es = _post(client, "Turn on the turbine", "en").json, _post(client, "Activa la turbina", "es").json
    assert en["client_actions"] == es["client_actions"] == [{"client_action": "turbine", "action": "activate"}]
    assert dichas[0] == "Turn on the turbine"


def test_si_y_no_nunca_van_al_modelo(monkeypatch):
    dichas = _modelo(monkeypatch, {})
    assert i.entrada("Yes.", "en") == "sí" and i.entrada("No!", "en") == "no" and i.entrada("I confirm", "en") == "confirmo"
    assert dichas == []


def test_salida_traducida_una_sola_vez(monkeypatch):
    dichas = _modelo(monkeypatch, {"El coche está cerrado con llave.": "The car is locked."})
    assert [i.salida("El coche está cerrado con llave.", "en") for _ in range(3)] == ["The car is locked."] * 3
    assert len(dichas) == 1
    assert i.salida("The car is locked and it is at home.", "en") == "The car is locked and it is at home." and len(dichas) == 1


@pytest.mark.parametrize("mala", ["", "The limit is 90.", "bla " * 200, RuntimeError("sin modelo")])
def test_traduccion_dudosa_se_descarta(monkeypatch, mala):
    texto = "El límite de carga está al 80 por ciento."
    _modelo(monkeypatch, {texto: mala})
    assert i.salida(texto, "en") == texto


def test_cambiar_de_idioma(client, monkeypatch):
    _modelo(monkeypatch, {})
    for dicho, idioma, destino in (("speak English", "es", "en"), ("switch to Spanish", "en", "es"), ("vuelve a castellano", "en", "es")):
        assert _post(client, dicho, idioma).json["client_actions"] == [{"client_action": "language", "language": destino}], dicho


def test_un_idioma_nuevo_es_un_fichero(tmp_path, monkeypatch):
    it = json.loads((i.CARPETA / "en.json").read_text(encoding="utf-8"))
    it.update(codigo="it", nombre="Italiano", nombre_es="italiano", boton="ITALIANO", activado="Italiano attivato.",
              se_pide_como=["italiano", "italian"], palabras=["il", "che", "è", "sono", "non", "per", "della", "di", "macchina"], directas={"sì": "sí"})
    (tmp_path / "it.json").write_text(json.dumps(it), encoding="utf-8")
    (tmp_path / "xx.json").write_text("{}", encoding="utf-8")
    (tmp_path / "eu.json").write_text(json.dumps({**it, "codigo": "eu", "nombre": "Euskara"}), encoding="utf-8")   # sin voz
    monkeypatch.setattr(i, "CARPETA", tmp_path)
    monkeypatch.setattr(i, "IDIOMAS", i._cargar())
    assert set(i.IDIOMAS) == {"es", "it"} and i.codigo("it") == "it" and i.codigo("xx") == "es" and i.pedido("italian") == "it"
    assert i.entrada("Sì!", "it") == "sí"
    assert i.parece_castellano("La batería está al 80 por ciento", "it") and not i.parece_castellano("La macchina è chiusa e non è in carica", "it")


def test_las_frases_delicadas_no_dependen_del_modelo(monkeypatch):
    dichas = _modelo(monkeypatch, {})
    assert "fifty" in i.salida("Calibrando el volante. Conduce recto a más de cincuenta unos minutos.", "en")
    assert i.salida("Marcando el uno uno dos en el teléfono. Pulsa llamar.", "en").startswith("Dialling one one two")
    assert i.entrada("Call 112!", "en") == "llama al 112" and dichas == []


def test_las_fijas_existen_en_el_programa():
    """Si se cambia una frase en castellano, su traducción escrita dejaría de usarse sin avisar."""
    codigo = " ".join(f.read_text(encoding="utf-8") for f in (i.CARPETA.parent).glob("*.py"))
    propias = {"No he podido leer los datos del coche."}
    for f in i.CARPETA.glob("*.json"):
        for frase in json.loads(f.read_text(encoding="utf-8")).get("fijas", {}):
            assert frase in codigo or frase in propias or frase.replace(".", "") in codigo, frase


def test_los_idiomas_que_van_estan_completos(client):
    for f in i.CARPETA.glob("*.json"):
        d = json.loads(f.read_text(encoding="utf-8"))
        assert d.keys() >= i._CAMPOS and {"yes", "no"} <= set(d["directas"]) or f.stem != "en"
    assert {x["codigo"] for x in client.get("/api/idiomas").json["idiomas"]} == set(i.IDIOMAS)


def test_en_ingles_tampoco_dice_que_ha_hecho_lo_que_no(client, monkeypatch):
    """En inglés dijo «I'll send that message for you» sin tener a quién. Los controles son en castellano."""
    dichas = _modelo(monkeypatch, {"Reply to Laura: I'm on my way": "Responde a Laura: voy de camino"})
    en, es = _post(client, "Reply to Laura: I'm on my way", "en").json, _post(client, "Responde a Laura: voy de camino", "es").json
    assert en["model"] == es["model"] == "voicebox-router" and "send" not in en["answer"].lower()


def test_streaming_frase_a_frase(monkeypatch):
    _modelo(monkeypatch, {"El coche está cerrado.": "The car is locked.", "No hay avisos.": "There are no alerts."})
    eventos = [json.dumps(e) + "\n" for e in ({"type": "sentence", "text": "El coche está cerrado."}, {"type": "sentence", "text": "No hay avisos."},
                                             {"type": "done", "answer": "El coche está cerrado. No hay avisos."})]
    salen = [json.loads(x) for x in i._traducir_eventos(eventos, "en")]
    assert [e.get("text") or e.get("answer") for e in salen] == ["The car is locked.", "There are no alerts.", "The car is locked. There are no alerts."]


def test_historial_vuelve_al_castellano(monkeypatch):
    _modelo(monkeypatch, {"El coche está cerrado con llave.": "The car is locked.", "And the windows?": "¿Y las ventanillas?"})
    dicho = i.salida("El coche está cerrado con llave.", "en")
    assert [t["content"] for t in i.historial([{"role": "assistant", "content": dicho}, {"role": "user", "content": "And the windows?"}, "x"], "en")] == [
        "El coche está cerrado con llave.", "¿Y las ventanillas?"]
