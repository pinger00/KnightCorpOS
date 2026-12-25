"""Radar and speed-limit warnings."""
from app import prex_avisos_ruta as a

SCT = """(ETRS89)

Via         PK          Velocitat   X           Y
A-2         445,35      120         288075,4643 4601625,063
"""


def test_sct_file_is_read_and_converted():
    rows = a.parse_sct(SCT)
    assert len(rows) == 1 and rows[0]["via"] == "A-2" and rows[0]["limite"] == 120
    assert abs(rows[0]["lat"] - 41.5382) < 0.001 and abs(rows[0]["lon"] - 0.4595) < 0.001   # west of Lleida, on the A-2


def _watch(radars, limit=lambda *x: None, speed=100.0, heading=0.0, lat=41.0, lon=2.0, age=0.5):
    said, clock = [], [1000.0]
    snap = lambda: {"lat": {"v": lat, "age": age}, "lon": {"v": lon, "age": age},
                    "heading": {"v": heading, "age": age}, "speed": {"v": speed, "age": age}}
    w = a.Watcher(snap, lambda: radars, limit=limit, say=said.append, clock=lambda: clock[0])
    return w, said, clock


def test_radar_ahead_is_said_once_and_behind_never():
    ahead = {"lat": 41.0054, "lon": 2.0, "limite": 80, "tipo": "fijo"}     # ~600 m north
    behind = {"lat": 40.9946, "lon": 2.0, "limite": 80, "tipo": "fijo"}
    w, said, clock = _watch([ahead, behind], heading=0.0)
    w.tick(); clock[0] += 5; w.tick()
    assert said == ["Radar fijo a 600 metros, límite 80."]


def test_nothing_without_a_fresh_position():
    w, said, _ = _watch([{"lat": 41.0054, "lon": 2.0, "limite": 80}], age=30)
    w.tick()
    assert said == []


def test_speeding_needs_a_clear_margin_for_a_few_seconds():
    w, said, clock = _watch([], limit=lambda *x: 60, speed=94)
    for _ in range(6):
        w.tick(); clock[0] += 1
    assert said == ["Límite 60, vas a 94."]
    w2, said2, clock2 = _watch([], limit=lambda *x: 60, speed=63)      # within the margin: silent
    for _ in range(6):
        w2.tick(); clock2[0] += 1
    assert said2 == []


def test_queue_hands_out_only_new_and_recent():
    a._queue.clear()
    a.announce("uno", now=120.0); a.announce("dos", now=150.0)
    got = a.pending(0, now=170.0)
    assert [x["texto"] for x in got] == ["uno", "dos"]
    assert [x["texto"] for x in a.pending(got[0]["id"], now=170.0)] == ["dos"]
    assert a.pending(0, now=300.0) == []


def test_limit_takes_the_nearest_aligned_way(monkeypatch):
    """A slip road with 80 a few metres away must not win over the motorway the car is on (replay)."""
    import app.prex_places as places
    motorway = {"tags": {"maxspeed": "120"}, "geometry": [{"lat": 41.0, "lon": 2.0}, {"lat": 41.01, "lon": 2.0}]}
    slip = {"tags": {"maxspeed": "80"}, "geometry": [{"lat": 41.0, "lon": 2.00015}, {"lat": 41.01, "lon": 2.0003}]}
    monkeypatch.setattr(places, "_overpass", lambda q, t, mirrors=True: [slip, motorway])
    a._limit_cache.update(at=0.0, pos=None, value=None)
    assert a.road_limit(41.005, 2.0, 0.0, now=1.0) == 120


def test_a_listener_is_known_from_the_voicebox_asking():
    a._last_poll["at"] = 0.0
    assert not a.listener_present(now=100.0)
    a.pending(0, now=100.0)
    assert a.listener_present(now=105.0) and not a.listener_present(now=120.0)


def test_the_phones_gps_alone_feeds_the_radar_warnings(monkeypatch):
    """Day to day only the OBD is plugged in (no position on that bus); the app sends the phone's GPS as source
    «gps», in the body PhoneGpsUplink.body builds, and the radar watcher works from it alone."""
    from app import prex_salpicadero as s
    from app.prex_salpicadero_fusion import Fusion
    clock = [2000.0]
    monkeypatch.setattr(s, "FUSION", Fusion(now=lambda: clock[0]))
    body = {"campos": {"lat": 41.0, "lon": 2.0, "gpsAcc": 4.2, "gpsSpeed": 100.0, "heading": 0.0},
            "t": 1999.5, "ahora": 2000.0}
    assert s.recibir("gps", body, now=lambda: clock[0]) == ({"ok": True, "campos": 5}, 200)
    said = []
    w = a.Watcher(lambda: s.FUSION.foto()["campos"], lambda: [{"lat": 41.0054, "lon": 2.0, "limite": 80, "tipo": "fijo"}],
                  limit=lambda *x: None, say=said.append, clock=lambda: clock[0])
    w.tick()
    assert said == ["Radar fijo a 600 metros, límite 80."]
    clock[0] += 12          # the phone stops sending: the position expires and nothing more is said
    assert "lat" not in s.FUSION.foto()["campos"]


def _way(points, **tags):
    return {"tags": {"highway": "primary", **tags}, "geometry": [{"lat": la, "lon": lo} for la, lo in points]}


def test_radar_direction_from_the_carriageway_it_stands_on():
    from app import prex_avisos_ruta as a
    north = _way([(41.0, 2.0), (41.01, 2.0)], oneway="yes")             # x = 0 m, northbound
    south = _way([(41.01, 2.0003), (41.0, 2.0003)], oneway="yes")       # x ≈ 25 m, southbound
    assert a.radar_direction(41.005, 2.00002, [north, south]) == 0.0    # on the northbound carriageway
    assert a.radar_direction(41.005, 2.00028, [north, south]) == 180.0
    assert a.radar_direction(41.005, 2.00015, [north, south]) is None   # halfway: can't tell
    assert a.radar_direction(41.005, 2.0, [_way([(41.0, 2.0), (41.01, 2.0)])]) is None   # two-way road
    assert a.radar_direction(41.005, 2.0, [_way([(41.01, 2.0), (41.0, 2.0)], oneway="-1")]) == 0.0


def test_radar_on_the_other_carriageway_is_not_said():
    from app import prex_avisos_ruta as a
    said = []
    snap = lambda: {k: {"v": v, "age": 0.5} for k, v in {"lat": 41.0, "lon": 2.0, "heading": 0.0, "speed": 100.0}.items()}
    radars = [{"lat": 41.004, "lon": 2.0, "limite": 100, "tipo": "fijo", "rumbo": 180.0},
              {"lat": 41.005, "lon": 2.0, "limite": 90, "tipo": "fijo", "rumbo": 0.0},
              {"lat": 41.006, "lon": 2.0, "limite": 80, "tipo": "fijo", "rumbo": None}]
    a.Watcher(snap, lambda: radars, limit=lambda *x: None, say=said.append, clock=lambda: 0.0).tick()
    assert said == ["Radar fijo a 600 metros, límite 90.", "Radar fijo a 700 metros, límite 80."]


def test_fill_directions_saves_once_and_retries_failures(monkeypatch, tmp_path):
    from app import prex_avisos_ruta as a
    monkeypatch.setattr(a, "DATA", tmp_path)
    monkeypatch.setattr(a, "SENTIDOS", tmp_path / "sentidos.json")
    calls = []
    def overpass(q, timeout, mirrors):
        calls.append(q)
        if "41.5" in q:
            raise RuntimeError("down")
        return [_way([(41.0, 2.0), (41.01, 2.0)], oneway="yes")]
    rs = [{"lat": 41.005, "lon": 2.0}, {"lat": 41.5, "lon": 2.0}]
    known = a.fill_directions(rs, overpass, pause=0)
    assert known == {"41.00500,2.00000": 0.0}
    a.fill_directions(rs, overpass, pause=0)
    assert len(calls) == 3        # the known one is not asked again; the failed one is
