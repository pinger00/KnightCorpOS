"""/api/salpicadero: Tessie data for the KITT dashboard panels. Read only, at most one Tessie read a minute."""
from app import prex_salpicadero as sp
from app.prex_commands import TessieError

STATE = {
    "state": "asleep",
    "charge_state": {"battery_level": 77, "battery_range": 150.0, "charging_state": "Disconnected", "charger_power": 0,
                     "timestamp": 1_762_600_000_000},
    "climate_state": {"inside_temp": 18.4, "outside_temp": 11.0, "timestamp": 1_762_600_005_000},
    "vehicle_state": {"locked": True, "sentry_mode": False, "odometer": 100_000.0, "df": 0, "pf": 0, "dr": 0, "pr": 0,
                      "ft": 0, "rt": 0, "timestamp": 1_762_600_003_000},
}
BATTERY = {"module_temp_min": 21.0, "module_temp_max": 24.5, "energy_remaining": 61.2}


def fake_tessie(monkeypatch, calls, fail=False):
    def request(method, path, params=None, command=False):
        calls.append((method, path))
        assert method == "GET" and not command, "the dashboard must never send a command"
        if fail:
            raise TessieError("No se pudo comunicar con Tessie (HTTP 502)")
        return {"/state": STATE, "/battery": BATTERY}[path]
    monkeypatch.setattr(sp, "_request", request)
    monkeypatch.setitem(sp._cache, "fetched", 0.0)
    monkeypatch.setitem(sp._cache, "tessie", None)
    monkeypatch.setitem(sp._cache, "error", None)


def test_requires_login(client):
    from app.main import app as flask_app
    assert flask_app.test_client().get("/api/salpicadero").status_code in (302, 401)


def test_tessie_values_in_km_with_the_cars_own_time(client, monkeypatch):
    calls = []
    fake_tessie(monkeypatch, calls)
    t = client.get("/api/salpicadero").get_json()["tessie"]
    assert t["batt"] == 77 and t["range"] == 241 and t["odo"] == 160_934   # miles -> km
    assert (t["cabin"], t["outside"], t["modMin"], t["modMax"], t["kwhLeft"]) == (18.4, 11.0, 21.0, 24.5, 61.2)
    assert t["locked"] is True and t["door"] is False and t["charging"] is False and t["chargeKw"] == 0
    assert t["at"] == 1_762_600_005 and t["online"] is False
    assert ("GET", "/state") in calls and ("GET", "/battery") in calls


def test_one_tessie_read_a_minute_however_many_screens_ask(monkeypatch):
    calls, clock = [], [1000.0]
    fake_tessie(monkeypatch, calls)
    for _ in range(5):
        sp.dashboard_data(now=lambda: clock[0])
    assert len(calls) == 2
    clock[0] += sp.REFRESH_S
    sp.dashboard_data(now=lambda: clock[0])
    assert len(calls) == 4


def test_a_tessie_failure_keeps_the_last_reading(monkeypatch):
    calls, clock = [], [1000.0]
    fake_tessie(monkeypatch, calls)
    first = sp.dashboard_data(now=lambda: clock[0])["tessie"]
    fake_tessie(monkeypatch, calls, fail=True)
    monkeypatch.setitem(sp._cache, "tessie", first)
    clock[0] += sp.REFRESH_S
    data = sp.dashboard_data(now=lambda: clock[0])
    assert data["tessie"] == first and "502" in data["error"]


def test_smt_frames_follow_the_car_model(monkeypatch):
    """The app sends its CarModel key; unknown or missing keys are the Tesla Model S legacy."""
    monkeypatch.setitem(sp._DECOD, "smt", sp.Traccion())
    trama = [[1000.0, 0x106, "00000000d4020000"]]
    for modelo in (None, "tesla-s-legacy", "coche-inventado"):
        body = {"tramas": trama} if modelo is None else {"modelo": modelo, "tramas": trama}
        reply, status = sp.recibir("smt", body)
        assert status == 200 and reply.get("ok") is not False
        assert isinstance(sp._DECOD["smt"], sp.MODELOS["tesla-s-legacy"])
