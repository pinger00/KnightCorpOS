import json


def test_bare_mark_order_is_saved_with_time(tmp_path, monkeypatch):
    """«PREX, marca»: saved at home with its time; questions about a brand are not marks."""
    from app import prex_realtime as r
    out = tmp_path / "marcas.jsonl"
    monkeypatch.setenv("PREX_MARCAS", str(out))
    assert r._trip_mark("PREX, marca.", "prex").startswith("Marcado, ")
    assert r._trip_mark("marca este momento", "karr")
    for q in ("¿Qué marca es?", "marca de coche", "la marca del coche es Tesla"):
        assert r._trip_mark(q, "prex") is None
    rows = [json.loads(l) for l in out.read_text().splitlines()]
    assert [x["perfil"] for x in rows] == ["prex", "karr"] and all("hora" in x and "t" in x for x in rows)
