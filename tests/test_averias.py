import json
import time

from app import prex_averias as pa
from guardian.tessie_mcp.storage import HistoryStore

DIA = 86400


def _db(tmp_path, avisos):
    p = tmp_path / "g.sqlite3"
    HistoryStore(str(p))
    import sqlite3
    with sqlite3.connect(p) as c:
        for cod, dias, msgs, impacto in avisos:
            t = int(time.time() - dias * DIA)
            c.execute("INSERT INTO alert_events VALUES(?,?,?,?,?,?)", ("V", t, cod, json.dumps(
                {"name": cod, "timestamp": t, "customer_facing_messages": msgs, "impact": impacto}), t, t))
    return p


def test_solo_tecnicos_del_ultimo_ano_y_por_gravedad(tmp_path):
    p = _db(tmp_path, [("SEC_w001_key1BatteryLow", 200, ["Key fob battery low"], None), ("BMS_f080_X", 5, ["Service is required"], "no carga"),
                       ("DI_w124_cruiseFault", 5, ["Cruise control disabled"], None), ("MCU_u007_DoorOpen", 1, ["Door open"], None),
                       ("THC_w0105_coolantBottleLowLevel", 460, ["Vehicle coolant is low"], None)])
    a = pa.averias(p)
    assert [(x["codigo"], x["nivel"]) for x in a["lista"]] == [("BMS_f080_X", "crit"), ("DI_w124_cruiseFault", "warn"), ("SEC_w001_key1BatteryLow", "ok")]
    assert a["antiguas"] == 1 and a["lista"][0]["texto"] == "Batería de alta tensión: requiere revisión" and a["lista"][2]["texto"] == "Pila de la llave baja"


def test_marcar_deshacer_y_reabrir_si_vuelve(tmp_path):
    p = _db(tmp_path, [("DI_w124_cruiseFault", 5, ["Cruise control disabled"], None)])
    assert pa.marcar("DI_w124_cruiseFault", True, p) and pa.averias(p)["lista"] == []
    assert pa.marcar("DI_w124_cruiseFault", False, p) and len(pa.averias(p)["lista"]) == 1
    assert pa.marcar("NO_EXISTE", True, p) is False
    HistoryStore(str(p)).resolve_alert("V", "DI_w124_cruiseFault", "", resolved_at=int(time.time() - 6 * DIA))
    assert len(pa.averias(p)["lista"]) == 1      # salió después de darlo por resuelto: vuelve a estar pendiente


def test_sin_base_no_rompe(tmp_path):
    assert pa.averias(tmp_path / "no.sqlite3") is None


def test_ruta(tmp_path, monkeypatch):
    from flask import Flask
    p = _db(tmp_path, [("DI_w124_cruiseFault", 5, ["x"], None)])
    monkeypatch.setattr(pa, "_db_path", lambda: p); monkeypatch.setitem(pa._cache, "value", None)
    app = Flask("t"); pa.register_averias_routes(app); c = app.test_client()
    assert c.post("/api/salpicadero/averias/DI_w124_cruiseFault", json={}).status_code == 400
    assert c.post("/api/salpicadero/averias/OTRO", json={"resuelto": True}).status_code == 404
    r = c.post("/api/salpicadero/averias/DI_w124_cruiseFault", json={"resuelto": True})
    assert r.status_code == 200 and r.get_json()["averias"]["lista"] == []
    pa._cache.update(at=0.0, value=None)


def test_guardian_tiene_vuelta_al_voicebox(monkeypatch):
    from flask import Flask
    from app import prex_integration as pi

    class R:
        ok, status_code, content, headers = True, 200, b'<html><body><script src="/static/g.js"></script></body></html>', {"Content-Type": "text/html"}
    monkeypatch.setattr(pi.requests, "request", lambda *a, **k: R)
    app = Flask("t")
    nombre = next(n for n in dir(pi) if n.startswith("register_"))
    getattr(pi, nombre)(app)
    h = app.test_client().get("/guardian/").get_data(as_text=True)
    assert '<a href="/"' in h and "VOICEBOX" in h and '"/guardian/static/g.js"' in h


def test_quien_solo_tiene_obd_sin_tessie(tmp_path, monkeypatch):
    from app import prex_celdas, prex_diagnostico
    p = tmp_path / "nueva.sqlite3"
    monkeypatch.setattr(prex_diagnostico, "_db_path", lambda: p); monkeypatch.delenv("VIN", raising=False)
    for k in range(6):
        prex_celdas._guardar({"v": [3.8] * 95 + [3.76], "soc": 60}, time.time() - (6 - k) * 86400)
    a = pa.averias(p)
    assert a["lista"] == [] and a["celdas"]["peor"] == 96 and a["celdas"]["lecturas"] == 6
    assert any("celda 96 (módulo 16)" in v["texto"] for v in a["vigilancia"])
