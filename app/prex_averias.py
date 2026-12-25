"""Averías del coche para el panel 4. Los avisos técnicos que el propio coche ha dado en el último año y nadie ha dado
por resueltos, de la base local de Guardián, y marcarlos desde el panel con dos toques. Guardián ya los reabre solo
si vuelven a salir. Los de más de un año siguen en Guardián; aquí solo se dice cuántos hay. Solo lee y anota en casa:
nada va al coche."""
import json
import sqlite3
import threading
import time

from app.prex_diagnostico import _db_path

REFRESCO_S = 60
_lock = threading.Lock()
_cache = {"at": 0.0, "value": None}



def _leer(db=None):
    path = db or _db_path()
    con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        filas = con.execute("SELECT vin, payload FROM alert_events").fetchall()
        res = {c: {"resolved_at": t, "note": n} for c, t, n in con.execute("SELECT code, resolved_at, note FROM alert_resolutions")}
    finally:
        con.close()
    return [json.loads(p) for _, p in filas], res, (filas[-1][0] if filas else None)


def _vigilancia(db=None):
    """Lo que Guardián vigila con las lecturas propias: celdas (con cualquier lector OBD) y capacidad (Tessie)."""
    from guardian.tessie_mcp.cells import analyze_cells, capacity_finding, cell_findings
    from guardian.tessie_mcp.diagnostics import finding
    con = sqlite3.connect(f"file:{db or _db_path()}?mode=ro", uri=True)
    try:
        q = "SELECT captured_at, source, payload FROM snapshots WHERE source=? AND captured_at>? ORDER BY captured_at"
        cargas = con.execute("SELECT captured_at, json_extract(payload,'$.charge_state.charging_state'), json_extract(payload,'$.charge_state.fast_charger_present'), "
                             "json_extract(payload,'$.charge_state.battery_level') FROM snapshots WHERE source='state' AND captured_at>?", (time.time() - 120 * 86400,))
        h = [{"captured_at": t, "source": "state", "payload": {"charge_state": {"charging_state": e, "fast_charger_present": bool(r), "battery_level": b}}}
             for t, e, r, b in cargas]
        h += [{"captured_at": t, "source": s, "payload": json.loads(p)} for fuente, dias in (("cells", 400), ("battery", 95))
             for t, s, p in con.execute(q, (fuente, time.time() - dias * 86400))]
    finally:
        con.close()
    c = analyze_cells(h)
    nivel = {"rojo": "crit", "ámbar": "warn"}
    return {"vigilancia": [{"nivel": nivel.get(f["nivel"], "ok"), "texto": f["hecho_observado"]} for f in cell_findings(c, finding) + capacity_finding(h, finding)],
            "celdas": {"lecturas": c["samples"], "delta": c["last"]["delta"], "peor": c["worst"], "modulo": c["module"], "pendiente": c["balance_pending"], "fecha": c["last"]["at"]} if c["available"] else None}


def _nivel(g):
    """Grave solo si es de los últimos 30 días y el coche dice que puede dejarte tirado; ámbar hasta 90; luego, solo dato."""
    grave = g["serious"]
    if g["status"] in ("recent", "recent_recurrent"):
        return "crit" if grave else "warn"
    return "warn" if g["status"] == "watch" else "ok"


def averias(db=None, now=time.time):
    """{"lista": [{codigo, texto, nivel, veces, ultima, consejo}], "antiguas": n}, o None si no se puede leer."""
    with _lock:
        if db is None and _cache["value"] is not None and now() - _cache["at"] < REFRESCO_S:
            return _cache["value"]
        try:
            from guardian.tessie_mcp.alerts import analyze_alerts, short_text
            filas, res, _ = _leer(db)
            grupos = analyze_alerts({"results": filas}, resolutions=res)["groups"]
        except Exception:
            return _cache["value"] if db is None else None
        pend = [g for g in grupos if not g["driver_notice"] and not g["resolution"].get("confirmed")]
        out = {"lista": [{"codigo": g["code"], "texto": short_text(g), "nivel": _nivel(g),
                          "veces": g["occurrences"], "ultima": g["last_seen"], "consejo": g["recommendation"]}
                         for g in pend if g["status"] != "historical"],
               **_vigilancia(db),
               "antiguas": sum(g["status"] == "historical" for g in pend)}
        orden = {"crit": 0, "warn": 1, "ok": 2}
        out["lista"].sort(key=lambda a: (orden[a["nivel"]], -(a["ultima"] or 0)))
        if db is None:
            _cache.update(at=now(), value=out)
        return out


def marcar(codigo, resuelto, db=None):
    """Da por resuelto un aviso, o lo devuelve a pendiente. False si ese aviso no existe."""
    from guardian.tessie_mcp.storage import HistoryStore
    filas, _, vin = _leer(db)
    if not vin or codigo not in {str(f.get("name") or f.get("code")) for f in filas}:
        return False
    store = HistoryStore(str(db or _db_path()))
    if resuelto:
        store.resolve_alert(vin, codigo, "Marcado como resuelto desde el panel del voicebox. No es una comprobación del coche.")
    else:
        store.reopen_alert(vin, codigo)
    with _lock:
        _cache["at"] = 0.0
    return True


def register_averias_routes(app):
    from flask import jsonify, request

    @app.post("/api/salpicadero/averias/<codigo>")
    def salpicadero_averia(codigo):
        body = request.get_json(silent=True)
        if not isinstance(body, dict) or not isinstance(body.get("resuelto"), bool):
            return jsonify({"ok": False, "error": "Falta «resuelto»"}), 400
        try:
            ok = marcar(codigo, body["resuelto"])
        except sqlite3.Error:
            return jsonify({"ok": False, "error": "Guardián no pudo guardarlo"}), 503
        if not ok:
            return jsonify({"ok": False, "error": "Aviso desconocido"}), 404
        return jsonify({"ok": True, "averias": averias()})
