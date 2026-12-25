"""PREX's own initiatives: fiestas in the town it passes, usual places at meal time. Rare, real data only."""
import random
from datetime import date, datetime

import pytest

from app import prex_iniciativas as pi

FERIA = (40.114, 0.816)
PARC = (40.0470, 0.8772)


@pytest.fixture(autouse=True)
def datos(tmp_path, monkeypatch):
    monkeypatch.setattr(pi, "DATA", tmp_path)
    monkeypatch.setitem(pi._estado, "ultima", 0.0)
    monkeypatch.setitem(pi._estado, "charla", 0.0)
    monkeypatch.setitem(pi._estado, "n_hoy", 0)


def fiesta(**kw):
    f = {"id": "1", "nombre": "Fira de la Candelera", "pueblo": "Santa Coloma de Queralt", "lat": FERIA[0], "lon": FERIA[1],
         "desde": "2027-01-30", "hasta": "2027-02-01", "texto": "Fira antiga."}
    f.update(kw)
    return f


def test_fiesta_only_near_and_soon():
    hoy = date(2027, 1, 25)
    assert pi.fiesta_cerca(40.112, 0.818, [fiesta()], hoy)["id"] == "1"
    assert pi.fiesta_cerca(40.20, 0.90, [fiesta()], hoy) is None                    # another town
    assert pi.fiesta_cerca(*FERIA, [fiesta(desde="2027-03-01", hasta="2027-03-01")], hoy) is None   # too far ahead
    assert pi.fiesta_cerca(*FERIA, [fiesta(desde="2027-01-01", hasta="2027-03-01")], hoy) is None   # a long exhibition


def test_yearly_fair_is_guessed_some_days_before_never_on_the_day():
    f = fiesta(desde="", hasta="", prevista="2027-01-31", anteriores=["2024-02-02", "2025-01-31"])
    assert pi.fiesta_cerca(*FERIA, [f], date(2027, 1, 25)) is not None
    assert pi.fiesta_cerca(*FERIA, [f], date(2027, 1, 31)) is None
    assert "otros años fue el 2024-02-02, el 2025-01-31" in pi.hechos("fiesta", f, datetime(2027, 1, 25, 12).timestamp())


def test_same_fair_across_editions():
    assert pi._clave_anual("CLXXIV Fira de la Candelera de Santa Coloma de Queralt") == pi._clave_anual("Fira de la Candelera de Santa Coloma de Queralt")
    assert pi._pueblo("la-seu-d-urgell") == "La Seu d'Urgell"


def sitio(**kw):
    s = {"nombre": "Parc Central", "tipo": "mall", "lat": PARC[0], "lon": PARC[1], "visitas": 12,
         "ultima": datetime(2026, 10, 12).timestamp(), "hueco_dias": 23}
    s.update(kw)
    return s


def test_place_only_at_meal_time_and_after_a_while():
    comida = datetime(2026, 12, 12, 13, 40).timestamp()
    assert pi.sitio_cerca(40.053, 0.88, [sitio()], comida)["nombre"] == "Parc Central"
    assert pi.sitio_cerca(40.053, 0.88, [sitio()], datetime(2026, 12, 12, 17, 0).timestamp()) is None
    assert pi.sitio_cerca(40.053, 0.88, [sitio(ultima=comida - 10 * 86400)], comida) is None
    assert pi.sitio_cerca(40.20, 1.10, [sitio()], comida) is None
    assert "comer" in pi.hechos("sitio", dict(sitio(), dias=61), comida)


def test_places_skip_routines_chargers_and_prefer_brands():
    dia = 86400.0
    drives = ([{"ending_latitude": 39.7, "ending_longitude": 0.8, "ended_at": 1e9 + i * 3 * dia} for i in range(20)]      # routine
              + [{"ending_latitude": 39.8, "ending_longitude": 0.9, "ended_at": 1e9 + i * 25 * dia} for i in range(6)]    # IKEA
              + [{"ending_latitude": 39.9, "ending_longitude": 1.0, "ended_at": 1e9 + i * 30 * dia} for i in range(6)])   # charger

    def overpass(q):
        if "39.8," in q:
            return [{"type": "node", "lat": 39.8012, "lon": 0.9, "tags": {"shop": "furniture", "name": "Galerías"}},
                    {"type": "way", "center": {"lat": 39.8008, "lon": 0.9}, "tags": {"shop": "furniture", "name": "IKEA", "brand": "IKEA"}}]
        if "39.9," in q:
            return [{"type": "node", "lat": 39.9, "lon": 1.0, "tags": {"amenity": "restaurant", "name": "Bar"}},
                    {"type": "node", "lat": 39.9, "lon": 1.0, "tags": {"amenity": "charging_station", "name": "X Supercharger"}}]
        return [{"type": "node", "lat": 39.7, "lon": 0.8, "tags": {"amenity": "restaurant", "name": "Bar de casa"}}]

    assert [s["nombre"] for s in pi.actualizar_sitios(drives, overpass, now=1e9 + 400 * dia)] == ["IKEA"]


def test_rare_quiet_and_never_twice():
    v = pi.Vigia(rng=random.Random(0))
    v.fiestas = [fiesta()]
    v.sitios = []
    now = datetime(2027, 1, 25, 11, 0).timestamp()
    campos = {"lat": {"v": 40.112, "age": 1}, "lon": {"v": 0.818, "age": 1}, "speed": {"v": 50, "age": 1}}
    texto = lambda m, **k: ({"content": "Santa Coloma de Queralt: este fin de semana, la Candelera."}, None)

    pi.conversacion(now - 10)
    assert v.tick(campos, now, texto) is None                     # The driver is talking
    pi.conversacion(0)
    v.rng = random.Random(1)   # first toss 0.13 < 0.5
    assert v.tick(dict(campos, speed={"v": 5, "age": 1}), now, texto) is None   # stopped in traffic
    dicho = v.tick(campos, now, texto)
    assert set(dicho) == {"prex", "kitt", "karr"}
    assert v.tick(campos, now + 2 * 3600, texto) is None          # that fiesta is never said again
    assert pi.Vigia().dichos                                        # and it is remembered after a restart


def test_one_coin_per_encounter():
    v = pi.Vigia()
    v.fiestas, v.sitios = [fiesta()], []
    v.rng = type("R", (), {"random": lambda self: 0.9})()
    now = datetime(2027, 1, 25, 11, 0).timestamp()
    assert v.candidato(40.112, 0.818, 50, now) is None
    v.rng = type("R", (), {"random": lambda self: 0.0})()
    assert v.candidato(40.112, 0.818, 50, now + 60) is None       # lost the toss: not asked again on this pass


def test_reminder_a_day_or_two_before_only_after_the_first_mention():
    f = fiesta(desde="2027-01-30", hasta="2027-02-01")
    assert pi.recordatorio([f], {}, date(2027, 1, 29)) is None                       # never mentioned: no reminder
    dichos = {"fiesta:1": 1.0}
    assert pi.recordatorio([f], dichos, date(2027, 1, 25)) is None                   # too early
    r = pi.recordatorio([f], dichos, date(2027, 1, 29))
    assert r["faltan"] == 1 and "mañana empieza Fira de la Candelera" in pi.frase_recuerdo(r, "prex")
    assert pi.recordatorio([f], dict(dichos, **{"recuerdo:1": 2.0}), date(2027, 1, 29)) is None   # only once


def viaje(dia, hora, a, b=(40.06, 0.83)):
    t = datetime(2026, 11, dia, hora, 0).timestamp()
    return {"s": list(a), "e": list(b), "t": t, "dir": "Carrer D'angel Guimerà, 08810 Sant Pere de Ribes, Barcelona, Spain"}


def test_destination_guessed_only_when_almost_always_the_same():
    casa = (40.1311, 0.7095)
    lunes = [2, 9, 16, 23]
    viajes = ([viaje(d, 8, casa) for d in lunes] + [viaje(d, 19, (40.06, 0.83), casa) for d in lunes]
              + [viaje(d, 12, (40.10, 0.75), casa) for d in (7, 14)])   # home is where most trips end
    now = datetime(2026, 11, 30, 8, 15).timestamp()   # a Monday morning at home
    d = pi.destino_probable(*casa, now, viajes)
    assert d["nombre"] == "Carrer d'angel Guimerà, en Sant Pere de Ribes" and d["coords"] == "40.060000,0.830000"
    viajes.append(viaje(25, 8, casa, (40.10, 0.75)))     # one morning elsewhere: 4 of 5 is not enough
    assert pi.destino_probable(*casa, now, viajes) is None
    assert "¿A dónde vamos?" in pi.textos_saludo(None, now)["prex"]


def test_greeting_once_per_trip_after_buckling_up(monkeypatch):
    g = pi.VigiaSaludo()
    foto = lambda belt: {"fuentes": {"can": {"ok": True}}, "campos": {"beltDriver": {"v": belt, "age": 1}}}
    now = datetime(2026, 12, 12, 8, 0).timestamp()
    assert g.tick(foto(False), now) is None
    s = g.tick(foto(True), now + 5)
    assert s["textos"]["prex"].startswith("Buenos días, Alex.") and s["oferta"] == {"tipo": "destino"}
    assert g.tick(foto(True), now + 10) is None
    assert g.tick(foto(True), now + 3600)["textos"]["kitt"]               # a new trip after a pause
    assert pi.textos_saludo(None, now, ruta="Sant Cugat")["prex"] == "Buenos días, Alex. Rumbo a Sant Cugat."


def test_answers_go_to_places_he_has_been_never_a_map_search():
    from app import prex_ofertas as po
    conocidos = [{"nombre": "casa", "otros": [], "calle": "Camí de la Font, en Montblanc", "coords": "40.13,0.70", "visitas": 90},
                 {"nombre": "Parc Central", "otros": [], "calle": "", "coords": "40.047,0.877", "visitas": 12},
                 {"nombre": "Carrer d'angel Guimerà, en Sant Pere de Ribes", "otros": [], "calle": "Carrer d'angel Guimerà, en Sant Pere de Ribes",
                  "coords": "40.057,0.832", "visitas": 40}]
    r = po.resolver_destino({"tipo": "destino"}, "A Sant Pere.", None, conocidos)
    assert r["confirmar"] == {"content": "40.057,0.832", "nombre": "Carrer d'angel Guimerà, en Sant Pere de Ribes"}
    assert po.resolver_destino({"tipo": "destino"}, "Al Parc Central.", None, conocidos)["texto"].startswith("¿A Parc Central?")
    assert po.resolver_destino({"tipo": "destino"}, "A Mataró.", None, conocidos) is None      # unknown: normal conversation
    assert po.resolver_destino({"tipo": "destino"}, "Sí.", None, conocidos) is None
    enviado = []
    assert po.resolver_destino({"tipo": "destino", "nombre": "Parc Central", "coords": "40.047,0.877"}, "Sí, vamos.",
                               enviado.append, conocidos) == "Rumbo a Parc Central. Te lo pongo en el navegador."
    assert enviado == ["40.047,0.877"]
    assert po.resolver_destino({"tipo": "destino", "nombre": "x", "coords": "1,2"}, "No.", enviado.append, conocidos).startswith("Vale")


def test_seat_offer_waits_while_a_question_is_open():
    from app import prex_ofertas as po
    po.ofrecer("prex", {"tipo": "destino"}, now=1000.0)
    assert po.alguna_viva(now=1010.0) and not po.alguna_viva(now=1000.0 + po.VIGENCIA_S + 1)
    po.olvidar("prex")


def test_stops_are_named_after_what_he_would_recognise():
    viajes = [{"e": [40.1197, 0.7400], "s": [0, 0], "t": i, "dir": "Carrer Major 1, 43400 Montblanc"} for i in range(3)]
    def overpass(q):
        return [{"type": "node", "lat": 40.1199, "lon": 0.7402, "tags": {"name": "INS Montblanc", "highway": "bus_stop"}},
                {"type": "node", "lat": 40.1198, "lon": 0.7401, "tags": {"name": "Basar", "shop": "variety_store"}},
                {"type": "way", "center": {"lat": 40.1200, "lon": 0.7404}, "tags": {"name": "Institut de Montblanc", "amenity": "school"}}]
    assert pi.nombrar_paradas(viajes, overpass) == [{"lat": 40.1197, "lon": 0.74, "nombre": "Institut de Montblanc"}]


def test_a_trip_split_on_the_way_is_one_trip():
    d = lambda s, e, a, b, dir_: {"starting_latitude": a[0], "starting_longitude": a[1], "ending_latitude": b[0],
                                  "ending_longitude": b[1], "started_at": s, "ended_at": e, "ending_location": dir_}
    casa, reus, barata = (40.13, 0.71), (40.14, 0.67), (40.21, 0.86)
    v = pi.actualizar_viajes([d(1000, 1600, casa, reus, "Carrer de la Mar 18, Reus"),
                              d(1630, 3000, reus, barata, "Carrer del Sol 3, Sant Cugat")], now=4000, overpass=lambda q: [])
    assert len(v) == 1 and v[0]["s"] == list(casa) and v[0]["e"] == list(barata) and "del Sol" in v[0]["dir"]


def test_al_parking_not_a_el_parking():
    assert pi.a_lugar("el parking de Vic") == "al parking de Vic"
    assert pi.a_lugar("Can Soler") == "a Can Soler"
    d = {"nombre": "el parking de Vic", "coords": "1,2"}
    assert "¿Vamos al parking de Vic?" in pi.textos_saludo(d, datetime(2026, 12, 12, 8).timestamp())["prex"]
