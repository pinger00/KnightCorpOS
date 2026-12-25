"""Traffic: Trànsit's incidents and the car's own route."""
from app import prex_trafico as t
from app import prex_avisos_ruta as a

XML = """<?xml version="1.0" encoding="UTF-8"?><d2LogicalModel xmlns="http://datex2.eu/schema/1_0/1_0"
 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><payloadPublication>
<situation><situationRecord xsi:type="_0:AbnormalTraffic" id="A1" xmlns:_0="http://datex2.eu/schema/1_0/1_0">
 <validity><validityStatus>active</validityStatus></validity>
 <groupOfLocations><from><pointCoordinates><latitude>41.02</latitude><longitude>2.0</longitude></pointCoordinates>
 <name><descriptor><value>IGUALADA</value></descriptor><tpegDescriptorType>townName</tpegDescriptorType></name></from>
 <referencePoint><roadNumber>AP-7</roadNumber></referencePoint></groupOfLocations></situationRecord>
<situationRecord xsi:type="_0:MaintenanceWorks" id="W1" xmlns:_0="http://datex2.eu/schema/1_0/1_0">
 <validity><validityStatus>active</validityStatus></validity><impact><impactOnTraffic>freeFlow</impactOnTraffic></impact>
 <groupOfLocations><from><pointCoordinates><latitude>41.01</latitude><longitude>2.0</longitude></pointCoordinates></from></groupOfLocations></situationRecord>
</situation></payloadPublication></d2LogicalModel>"""


def test_queues_kept_plain_works_dropped():
    rows = t.parse_incidents(XML)
    assert [(r["id"], r["tipo"], r["carretera"], r["pueblo"]) for r in rows] == [("A1", "Retención", "AP-7", "Igualada")]


def test_incident_ahead_is_said_once():
    rows = t.parse_incidents(XML)
    said, clock = [], [0.0]
    snap = lambda: {k: {"v": v, "age": 0.5} for k, v in {"lat": 41.0, "lon": 2.0, "heading": 0.0, "speed": 100.0}.items()}
    w = a.Watcher(snap, lambda: [], say=said.append, clock=lambda: clock[0], incidents=lambda: rows)
    w.tick(); clock[0] += 60; w.tick()
    assert said == ["Retención en la AP-7, Igualada a 2 kilómetros."]


def test_car_route_from_tessie():
    st = {"drive_state": {"active_route_minutes_to_arrival": 25.4, "active_route_traffic_minutes_delay": 8.2,
                          "active_route_miles_to_arrival": 10, "active_route_destination": "Sant Boi"}}
    r = t.route_from_state(st)
    assert r["minutos"] == 25 and r["retraso"] == 8 and r["km"] == 16.1
    assert t.route_said(r) == "Llegas a Sant Boi en 25 minutos con 8 de retraso por tráfico."
    assert t.route_from_state({"drive_state": {}}) is None


def test_incident_on_route_in_minutes_and_reminded_before_reaching_it():
    geo = ([(41.0 + k * 0.001, 2.0) for k in range(101)],            # ~11 km straight north
           [k * 111.0 for k in range(101)], [k * 4.0 for k in range(101)])   # 400 s without traffic
    rows = t.parse_incidents(XML)                                      # queue at 41.02 (~2.2 km ahead)
    found = t.on_route(rows, geo, minutes_total=13.3)                 # the car says 800 s: times doubled
    assert len(found) == 1 and abs(found[0][0] - 2220) < 1 and abs(found[0][1] - 2.67) < 0.05
    said = []
    w = t.RouteWatch(said.append)
    w.check([(9000, 12.0, rows[0])], 0)
    w.check([(5000, 6.0, rows[0])], 60)
    w.check([(2000, 2.5, rows[0])], 120)
    assert said == ["Retención en la AP-7, Igualada en tu ruta: llegarás en unos 12 minutos, a 9 kilómetros.",
                    "Retención en la AP-7, Igualada en unos 2 minutos. Ve reduciendo."]


def _directed(bound, towards):
    return XML.replace('<referencePoint><roadNumber>AP-7</roadNumber></referencePoint>',
                       f'<referencePoint><roadNumber>AP-7</roadNumber><directionBound>{bound}</directionBound>'
                       f'<referencePointExtension><ExtendedReferencePoint><directionNamed>{towards}</directionNamed>'
                       '</ExtendedReferencePoint></referencePointExtension></referencePoint>')


def test_queue_on_the_other_direction_is_not_said():
    snap = lambda: {k: {"v": v, "age": 0.5} for k, v in {"lat": 41.0, "lon": 2.0, "heading": 0.0, "speed": 100.0}.items()}
    for bound, expected in (("southBound", []), ("northBound", ["Retención en la AP-7 sentido Girona, Igualada a 2 kilómetros."])):
        rows = t.parse_incidents(_directed(bound, "GIRONA"))
        said = []
        a.Watcher(snap, lambda: [], limit=lambda *x: None, say=said.append, clock=lambda: 0.0, incidents=lambda: rows).tick()
        assert said == expected, bound


def test_route_skips_queues_on_the_other_direction():
    pts = [(41.0 + i * 0.001, 2.0) for i in range(40)]          # route heading north
    geo = (pts, [i * 111.0 for i in range(40)], [i * 4.0 for i in range(40)])
    assert t.on_route(t.parse_incidents(_directed("southBound", "X")), geo) == []
    assert [inc["id"] for _, _, inc in t.on_route(t.parse_incidents(_directed("northBound", "X")), geo)] == ["A1"]


def test_many_incidents_are_grouped_by_road_nearest_first():
    inc = lambda i, tipo, road, town, hacia="": {"id": i, "tipo": tipo, "carretera": road, "pueblo": town, "hacia": hacia, "puntos": []}
    close = [(2000, inc("1", "Retención", "AP-7", "Igualada", "Tarragona")),
             (3500, inc("2", "Retención", "AP-7", "Castellbisbal", "Tarragona")),
             (4000, inc("3", "Accidente", "B-23", "Sant Feliu De Llobregat")),
             (6000, inc("4", "Retención", "A-2", "Sant Joan Despí", "Lleida")),
             (9000, inc("5", "Retención", "C-32", "Gavà")),
             (9500, inc("6", "Retención", "C-32", "Castelldefels"))]
    assert t.grouped(close) == ("En la AP-7 sentido Tarragona, a 2 km: retenciones en Igualada y Castellbisbal; "
                                "en la B-23, a 4 km: accidente en Sant Feliu De Llobregat; "
                                "en la A-2 sentido Lleida, a 6 km: retención en Sant Joan Despí; "
                                "y 2 incidencias más algo más lejos.")


def test_one_road_without_the_car_position_says_no_distance():
    rows = [{"id": "1", "tipo": "Retención", "carretera": "AP-7", "pueblo": "Igualada", "hacia": "Girona", "puntos": [(41.4, 1.9)]},
            {"id": "2", "tipo": "Retención", "carretera": "B-23", "pueblo": "Valls", "hacia": "", "puntos": [(41.4, 2.0)]}]
    assert t.road_sentence(rows, "ap7") == "En la AP-7 sentido Girona: retención en Igualada."
    assert t.road_sentence(rows, "C-32") == "Trànsit no da retenciones ni incidencias en la C-32 ahora mismo."
