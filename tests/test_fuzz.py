"""Fuzz tests: random and hostile inputs must never crash PREX, hang a regex or trigger an action.

Deterministic (fixed seeds) so a failure can be reproduced. Run more iterations with
PREX_FUZZ_ROUNDS=20000 (default 400 per test, quick enough for every commit).
"""
import io
import json
import os
import random
import string
import time

import pytest

from app import prex_realtime as rt
from app import prex_voice

ROUNDS = int(os.getenv("PREX_FUZZ_ROUNDS", "400"))

# Words that appear in real orders, mixed with noise, accents, catalan and junk.
VOCAB = (
    "activa apaga para detén inicia abre cierra llama marca llévame busca dónde cuánta pon "
    "carga batería coche maletero puerta clima radar turbina fuel egt acc mpi música canción "
    "siguiente anterior hospital urgencias emergencia accidente ambulancia 112 uno dos supercargador "
    "restaurante farmacia en de cerca KITT KARR PREX Guardian Tesla sí no vale hola qué tal "
    "estàs truca obre tanca ¿ ? ! , . … — «» ñ ç à é í ò ú ü 🙂 ​ ́"
).split()


def random_text(rng):
    kind = rng.random()
    if kind < 0.45:
        return " ".join(rng.choice(VOCAB) for _ in range(rng.randint(0, 14)))
    if kind < 0.75:
        alphabet = string.printable + "áéíóúñçàèòüÁÉÍÓÚÑ¿¡«»€🙂​́\x00"
        return "".join(rng.choice(alphabet) for _ in range(rng.randint(0, 300)))
    if kind < 0.9:
        # Pathological repetitions, the classic regex-backtracking trigger.
        return (rng.choice(VOCAB) + rng.choice([" ", "", "  ", ",", "a"])) * rng.randint(50, 600)
    return "".join(chr(rng.randint(0, 0x2FFFF)) for _ in range(rng.randint(0, 80)))


DETECTORS = [
    rt._requires_vehicle_or_music_tool, rt._requires_web_tool, rt._is_emergency_call,
    rt._is_emergency_request, rt._is_turbine_activation, rt._is_turbine_deactivation,
    rt._direct_voicebox_button, rt._music_intent,
]


@pytest.mark.parametrize("detector", DETECTORS, ids=lambda f: f.__name__)
def test_detectors_never_crash_or_hang(detector):
    rng = random.Random(f"detectors-{detector.__name__}")
    for _ in range(ROUNDS):
        text = random_text(rng)
        start = time.perf_counter()
        detector(text)  # must not raise
        assert time.perf_counter() - start < 0.25, f"{detector.__name__} slow on {text[:80]!r}"


# Ordinary conversation that must NEVER be taken for an order (car, emergency, 112).
BENIGN = [
    "hola qué tal estás", "cuéntame un chiste", "el hospital de Bellvitge es grande",
    "el accidente de la película fue increíble", "vamos a ver", "la carga de trabajo es enorme",
    "qué es la energía oscura", "háblame de KITT", "qué opinas de los coches eléctricos",
    "mi madre trabajó de enfermera", "ayer llamé a mi hermano", "el número uno dos tres",
    "me gusta la música de los ochenta", "la puerta de Alcalá", "el clima en Marte",
]


@pytest.mark.parametrize("text", BENIGN)
def test_benign_conversation_triggers_no_action(text):
    assert not rt._is_emergency_call(text)
    assert not rt._is_emergency_request(text)
    assert not rt._is_turbine_activation(text)


def test_emergency_call_needs_explicit_order():
    rng = random.Random("emergency-call")
    calls = ("llama", "llamar", "marca", "marcar", "truca", "trucar")
    for _ in range(ROUNDS):
        words = [rng.choice(VOCAB) for _ in range(rng.randint(0, 10))]
        text = " ".join(words)
        if rt._is_emergency_call(text):
            plain = rt.unicodedata.normalize("NFKD", text.lower()).encode("ascii", "ignore").decode()
            assert any(c in plain.split() for c in calls), text


def _auth_client(tmp_path, monkeypatch):
    from app.main import app
    from app.prex_auth import session_payload
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path))
    app.config["TESTING"] = True
    client = app.test_client()
    client.environ_base["HTTP_ORIGIN"] = "http://localhost"
    with client.session_transaction() as session:
        session.update(session_payload())
    return client


def test_voice_endpoints_reject_garbage_without_500(tmp_path, monkeypatch):
    monkeypatch.setattr(prex_voice, "SAMPLES", tmp_path / "voice-samples")
    calls = []
    monkeypatch.setattr(prex_voice, "_call", lambda path, body, timeout=60: calls.append(path) or {"scores": []})
    client = _auth_client(tmp_path, monkeypatch)
    rng = random.Random("voice-endpoints")
    for _ in range(min(ROUNDS, 120)):
        group = rng.choice(["registro", "alex", "otra", "replay", "../etc", "", "x" * 300, "alex\x00"])
        index = rng.choice(["1", "8", "0", "-1", "99999", "abc", "", "1.5"])
        payload = bytes(rng.randint(0, 255) for _ in range(rng.randint(0, 2048)))
        response = client.post("/api/voz/muestra", data={"grupo": group, "indice": index,
                                                         "file": (io.BytesIO(payload), "x.webm")},
                               content_type="multipart/form-data")
        assert response.status_code in (200, 400, 503), (group, index, response.status_code)
    for action in ("registrar", "calibrar", "borrar-audios", "../../x", "%00", "a" * 500):
        response = client.post(f"/api/voz/{action}")
        assert response.status_code in (200, 400, 404, 503)
    # Nothing outside the samples folder was ever written.
    assert not any(p.name == "etc" for p in tmp_path.rglob("*"))


def test_voice_play_route_only_serves_evaluation_clips(tmp_path, monkeypatch):
    monkeypatch.setattr(prex_voice, "SAMPLES", tmp_path / "voice-samples")
    client = _auth_client(tmp_path, monkeypatch)
    for path in ("/api/voz/muestra/alex/0", "/api/voz/muestra/alex/11", "/api/voz/muestra/registro/1",
                 "/api/voz/muestra/alex/..%2f..%2fetc", "/api/voz/muestra/alex/-1"):
        assert client.get(path).status_code in (404, 405)


def test_memory_actions_fuzz_without_500(tmp_path, monkeypatch):
    from app import prex_memory
    # The «sleep»/«wake» actions start background work; here only the HTTP handling is fuzzed.
    monkeypatch.setattr(prex_memory, "run_sleep", lambda *a, **k: {})
    monkeypatch.setattr(prex_memory, "wake_up", lambda *a, **k: None)
    client = _auth_client(tmp_path, monkeypatch)
    rng = random.Random("memory-actions")
    actions = ["restore", "trash", "edit", "erase", "sleep", "wake", "x", "../", "a" * 200]
    for _ in range(min(ROUNDS, 150)):
        body = {rng.choice(["id", "profile", "text", "value", "zz"]): rng.choice(
            [None, 0, -1, 2**63, "1", "prex", "kitt", "../../etc/passwd", "🙂" * 50, [], {}, True, 1.5])
            for _ in range(rng.randint(0, 4))}
        response = client.post(f"/api/memoria/{rng.choice(actions)}", data=json.dumps(body),
                               content_type="application/json")
        assert response.status_code < 500, (body, response.status_code)


def test_unauthenticated_requests_are_refused(tmp_path, monkeypatch):
    from app.main import app
    monkeypatch.setenv("PREX_DATA_DIR", str(tmp_path))
    client = app.test_client()
    client.environ_base["HTTP_ORIGIN"] = "http://localhost"
    for method, path in (("GET", "/api/voz/estado"), ("POST", "/api/voz/registrar"), ("GET", "/api/memoria"),
                         ("POST", "/api/local-stt"), ("POST", "/api/lmstudio/chat"), ("GET", "/voz")):
        response = client.open(path, method=method)
        assert response.status_code in (301, 302, 401, 403), (path, response.status_code)


def test_cross_origin_posts_are_refused(tmp_path, monkeypatch):
    client = _auth_client(tmp_path, monkeypatch)
    client.environ_base["HTTP_ORIGIN"] = "https://evil.example"
    response = client.post("/api/voz/borrar-audios")
    assert response.status_code == 403


def test_reenrolling_rescores_and_never_mixes_profiles(tmp_path, monkeypatch):
    """Scores from an earlier enrolment must not survive a new one."""
    monkeypatch.setattr(prex_voice, "SAMPLES", tmp_path / "voice-samples")
    version = {"n": 1}
    def fake_call(path, body, timeout=60):
        if path == "/enroll":
            version["n"] += 1
            return {}
        return {"scores": [{"profile": "alex", "similarity": version["n"] / 10}]}
    monkeypatch.setattr(prex_voice, "_call", fake_call)
    for group, n in (("registro", 8), ("alex", 2)):
        (tmp_path / "voice-samples" / group).mkdir(parents=True, exist_ok=True)
        for i in range(1, n + 1):
            (tmp_path / "voice-samples" / group / f"{i:02d}.wav").write_bytes(b"RIFF" + b"\0" * 64000)
    prex_voice._scores_file().write_text(json.dumps([{"group": "alex", "index": 1, "label": "genuine",
                                                       "similarity": 0.99, "used_for_enrollment": False}]))
    prex_voice.enroll()
    scores = json.loads(prex_voice._scores_file().read_text())
    assert {s["similarity"] for s in scores} == {0.2}  # all against the new profile, none stale
    assert len(scores) == 2
    prex_voice.delete_audio()
    assert not prex_voice._scores_file().exists()


@pytest.mark.parametrize("text", [
    "No quiero llamar al 112", "no llames al 112", "no hace falta llamar a emergencias",
    "No es una emergencia", "¿Qué significa infarto?", "qué es una ambulancia",
    "no vamos a urgencias", "en la serie llamaban a una ambulancia",
    # Real (Madrid): both sent a Zaragoza hospital to the car.
    "Vamos a estar cerca del hospital Carlos Tercero, entonces cosas que hay por ahí.",
    "No, no, no. No estamos yendo a ninguna emergencia. Solamente vamos a quedarnos cerca del Hospital Carlos III de "
    "Madrid. Entonces, por eso te digo que ¿qué hay cerca de ese hospital?",
    "vamos al hospital Carlos III", "busca restaurantes cerca del hospital",
])
def test_negations_and_questions_never_act(text):
    """None of these may dial 112 or start the hospital navigation."""
    assert not rt._is_emergency_call(text)
    assert not rt._is_emergency_request(text)


@pytest.mark.parametrize("text", ["Llama al 112", "llama a una ambulancia", "Llévame a urgencias",
                                  "he tenido un accidente", "necesito un hospital", "me encuentro mal",
                                  "llévame al hospital", "llévame al hospital más cercano", "vamos al hospital ya",
                                  "busca un hospital", "dónde hay un hospital"])
def test_real_emergencies_still_act(text):
    assert rt._is_emergency_call(text) or rt._is_emergency_request(text)


def test_failed_rescore_leaves_no_stale_scores(tmp_path, monkeypatch):
    monkeypatch.setattr(prex_voice, "SAMPLES", tmp_path / "voice-samples")
    def flaky(path, body, timeout=60):
        if path == "/verify":
            raise prex_voice.requests.Timeout("simulated")
        return {}
    monkeypatch.setattr(prex_voice, "_call", flaky)
    for group, n in (("registro", 8), ("alex", 1)):
        (tmp_path / "voice-samples" / group).mkdir(parents=True, exist_ok=True)
        for i in range(1, n + 1):
            (tmp_path / "voice-samples" / group / f"{i:02d}.wav").write_bytes(b"RIFF" + b"\0" * 64000)
    prex_voice._scores_file().write_text(json.dumps([{"label": "genuine", "similarity": 0.9}]))
    with pytest.raises(prex_voice.requests.Timeout):
        prex_voice.enroll()
    assert not prex_voice._scores_file().exists()


def test_same_name_chargers_do_not_crash(monkeypatch):
    from app import prex_places
    stations = [{"nombre": "Iberdrola", "operador": "Iberdrola", "supercargador_tesla": False,
                 "latitude": 41.1, "longitude": 2.1, "distancia_km": 1.0},
                {"nombre": "Iberdrola", "operador": "Iberdrola", "supercargador_tesla": False,
                 "latitude": 41.2, "longitude": 2.2, "distancia_km": 3.0}]
    monkeypatch.setattr(prex_places, "_search_places", lambda q: {"sitios": stations, "frase": ""})
    sent = []
    monkeypatch.setattr(prex_places, "_share_in_background", lambda value: sent.append(value))
    # A category («punto de recarga»): the nearest one, read back for a «sí», nothing sent yet.
    r = prex_places.navigate_to_place("punto de recarga")
    assert r["confirmar"]["valor"] == "41.1,2.1" and sent == []
    # A proper name with two places: ask, never crash on missing fields.
    result = prex_places.navigate_to_place("Iberdrola en Montblanc")
    assert result["enviado"] is False and "Hay varios" in result["frase"]


@pytest.mark.parametrize("text", ["D" + "ö" * 60, "aaaaaaaaah", "¿?!!..,,;;", "... ... ..."])
def test_noise_transcriptions_are_discarded(text):
    assert rt._stt_hallucination_reason(text, {}) is not None


@pytest.mark.parametrize("text", ["siguiente canción", "5, 4, 3, 2, 1, 0, empezamos", "vale, 1302", "Activa turbina"])
def test_real_phrases_are_kept(text):
    assert rt._stt_hallucination_reason(text, {"speech_duration": 2.0, "avg_logprob": -0.3, "no_speech_prob": 0.0}) is None


def test_place_category_detection():
    from app import prex_places as p
    assert p._category_filter('restaurantes cercanos') and p._category_filter('una farmacia cerca')
    assert p._category_filter('Can Sunyol') is None
    assert p._category_filter('restaurante Can Pineda') is None


def test_category_same_street(monkeypatch):
    from app import prex_places as p
    monkeypatch.setattr(p, "_request", lambda *a, **k: {"latitude": 41.0, "longitude": 1.0, "address": "Camí De La Font, 43400 Montblanc"})
    rows = [p._place_row(41.0, 1.0, "Lejos", 41.02, 1.0, "Carrer Major 3"), p._place_row(41.0, 1.0, "Aquí", 41.004, 1.0, "Camí de la Font")]
    monkeypatch.setattr(p, "nearby_category", lambda lat, lon, tags: sorted(rows, key=lambda r: r["distancia_km"]))
    assert "Aquí" in p.search_places("restaurantes en esta misma calle")["frase"]
    assert p._category_filter("bares en esta calle")


def test_place_reviews_extracts_scores(monkeypatch):
    from app import prex_places as p
    monkeypatch.setattr(p, "_request", lambda *a, **k: {"address": "Camí, 43400 Montblanc, Barcelona"})
    seen = {}
    def fake(q):
        seen["q"] = q
        return {"resultados": [
            {"titulo": "Bar X ★4.4 | Opiniones", "resumen": "acogedor", "url": "https://pos.do/x"},
            {"titulo": "Bar X", "resumen": "tiene una puntuación de 4.3 sobre 5, basada en 199 usuarios", "url": "https://www.todobares.com/x"},
            {"titulo": "BAR X - 65 opiniones", "resumen": "Tripadvisor", "url": "https://www.tripadvisor.es/x"},
            {"titulo": "BAR X - 63 opiniones", "resumen": "Tripadvisor", "url": "https://www.tripadvisor.com.mx/x"}]}
    monkeypatch.setattr(p, "search_web", fake)
    r = p.place_reviews("Bar X")
    assert seen["q"] == "Bar X Montblanc opiniones"
    assert [x["nota"] for x in r["puntuaciones"]] == [4.4, 4.3, None]
    assert r["puntuaciones"][1]["opiniones"] == 199 and len(r["puntuaciones"]) == 3


def test_voice_campaign_old_verify_cannot_overwrite_new_enrolment(monkeypatch, tmp_path):
    """A /verify in flight against the old profile may finish after enroll()."""
    import threading
    from app import prex_voice as v
    monkeypatch.setattr(v, "SAMPLES", tmp_path)
    monkeypatch.setattr(v, "GROUPS", {"registro": (None, 2), "alex": ("genuine", 1)})
    (tmp_path / "registro").mkdir()
    for i in (1, 2):
        (tmp_path / "registro" / f"{i:02d}.wav").write_bytes(b"x")
    started, resume = threading.Event(), threading.Event()

    def call(route, body, **kw):
        if route == "/enroll":
            return {}
        if threading.current_thread().name == "old":
            started.set()
            assert resume.wait(5)
            return {"scores": [{"profile": "alex", "similarity": 0.1}]}
        return {"scores": [{"profile": "alex", "similarity": 0.9}]}
    monkeypatch.setattr(v, "_call", call)
    monkeypatch.setattr(v, "_to_wav", lambda raw: raw)
    monkeypatch.setattr(v, "_duration", lambda wav: 3)
    old = threading.Thread(target=v.save_sample, args=("alex", 1, b"x"), name="old")
    old.start()
    assert started.wait(3)
    new = threading.Thread(target=v.enroll)
    new.start()
    new.join(0.3)
    assert new.is_alive()          # waits for the sample in flight
    resume.set()
    old.join(5)
    new.join(5)
    assert [s["similarity"] for s in v._load_scores()] == [0.9]


def test_spoken_distances_are_metric():
    from app.prex_places import _spoken_km
    assert _spoken_km(0.4) == "400 metros" and _spoken_km(0.02) == "50 metros"
    assert _spoken_km(2.2) == "2,2 kilómetros" and _spoken_km(5.0) == "5 kilómetros"


def test_emergency_hospitals_keep_untagged_and_drop_primary_care(monkeypatch):
    from app import prex_places as p
    elements = [
        {"lat": 40.17, "lon": 0.73, "tags": {"name": "Santa Tecla", "amenity": "hospital"}},
        {"lat": 40.14, "lon": 0.70, "tags": {"name": "Centre d'Atenció Primària Montblanc", "amenity": "hospital"}},
        {"lat": 40.06, "lon": 0.84, "tags": {"name": "Hospital Joan XXIII", "amenity": "hospital", "emergency": "yes"}},
        {"lat": 40.15, "lon": 0.75, "tags": {"name": "Clínica sin urgencias", "amenity": "hospital", "emergency": "no"}},
    ]
    monkeypatch.setattr(p, "_overpass", lambda *a, **k: elements)
    h = p.emergency_hospitals(40.13, 0.72)
    assert [x["nombre"] for x in h] == ["Santa Tecla", "Hospital Joan XXIII"]
    assert h[0]["urgencias"] is None and p.nearest_confirmed_emergency(h)["nombre"] == "Hospital Joan XXIII"


def test_road_distances_order_by_time_and_fall_back_to_straight_line(monkeypatch):
    from app import prex_places as p
    rows = [p._place_row(39.7, 1.0, "Cerca en recta", 39.71, 1.0), p._place_row(39.7, 1.0, "Más rápido", 39.72, 1.0)]
    class R:
        def json(self): return {"distances": [[0, 16000, 7000]], "durations": [[0, 1080, 540]]}
    monkeypatch.setattr(p.requests, "get", lambda *a, **k: R())
    out = p.with_road(39.7, 1.0, [dict(r) for r in rows])
    assert out[0]["nombre"] == "Más rápido" and "por carretera (9 min sin tráfico)" in p._distance_said(out[0])
    def down(*a, **k): raise p.requests.ConnectionError("x")
    monkeypatch.setattr(p.requests, "get", down)
    assert "en línea recta" in p._distance_said(p.with_road(39.7, 1.0, [dict(r) for r in rows])[0])


def test_map_fixes_parse_and_apply():
    from app import prex_map_fixes as f
    from app.prex_places import _distance_m
    assert f.parse_request("Apunta que el hospital de Igualada tiene urgencias") == ("hospital de igualada", "urgencias")
    assert f.parse_request("Anota que el CAP de Montblanc es un CAP") == ("cap de montblanc", "cap")
    assert f.parse_request("apunta que la clínica X no tiene urgencias")[1] == "sin_urgencias"
    assert f.parse_request("Apunta que mañana hay revisión") is None
    f.add({"nombre": "Santa Tecla", "latitude": 40.17, "longitude": 0.73}, "urgencias", "x")
    rows = f.apply([{"nombre": "Santa Tecla", "latitude": 40.1701, "longitude": 0.7301, "urgencias": None},
                    {"nombre": "Lejos", "latitude": 40.3, "longitude": 0.7}], _distance_m)
    assert rows[0]["urgencias"] is True and "urgencias" not in rows[1]


def test_external_lookups_can_be_switched_off(monkeypatch):
    from app import prex_places as p
    monkeypatch.setenv("PREX_LUGARES_EXTERNOS", "false")
    monkeypatch.delenv("PREX_OVERPASS_URL", raising=False)
    monkeypatch.delenv("PREX_NOMINATIM_URL", raising=False)
    monkeypatch.delenv("PREX_OSRM_URL", raising=False)
    calls = []
    monkeypatch.setattr(p.requests, "get", lambda *a, **k: calls.append(a) or (_ for _ in ()).throw(AssertionError("salió fuera")))
    monkeypatch.setattr(p.requests, "post", lambda *a, **k: calls.append(a) or (_ for _ in ()).throw(AssertionError("salió fuera")))
    import pytest
    with pytest.raises(p.requests.ConnectionError):
        p._overpass("[out:json];", 2)
    with pytest.raises(p.requests.ConnectionError):
        p._nominatim_get({"q": "x"})
    assert p.with_road(41, 1, [p._place_row(41, 1, "x", 41.01, 1)])[0].get("carretera_km") is None
    assert calls == []


def test_opening_hours_reader():
    from datetime import datetime
    from app.prex_hours import is_open
    tue_10, tue_15, sun_11 = datetime(2026, 10, 13, 10, 0), datetime(2026, 10, 13, 15, 0), datetime(2026, 10, 18, 11, 0)
    rule = "Mo-Fr 09:00-14:00,17:00-20:00; Sa 10:00-14:00"
    assert is_open(rule, tue_10) is True and is_open(rule, tue_15) is False and is_open(rule, sun_11) is False
    assert is_open("24/7", sun_11) is True
    assert is_open("Mo-Su 20:00-02:00", datetime(2026, 10, 13, 1, 0)) is True
    assert is_open(None) is None and is_open("sunrise-sunset") is None and is_open("Mo-Fr 09:00-14:00; PH off", tue_10) is True


def test_misheard_town_is_matched_to_nearby_towns(monkeypatch):
    from app import prex_places as p
    monkeypatch.setattr(p, "nearby_town_names", lambda: ["Terrassa", "Igualada", "Rubí", "Sabadell"])
    assert p._fix_town("Taller Nou en Terraza") == "Taller Nou en Terrassa"
    assert p._fix_town("restaurante en Igualad") == "restaurante en Igualada"
    assert p._fix_town("Can Pineda en Sitges") == "Can Pineda en Sitges"
    assert p._fix_town("farmacia") == "farmacia"


def test_navigate_to_place_uses_full_rows(monkeypatch):
    from app import prex_places as p
    sent = []
    monkeypatch.setattr(p, "_share_in_background", lambda v: sent.append(v))
    row = {**p._place_row(41.0, 1.0, "Taller Nou", 41.56, 2.01, "Carrer Major 19", "Terrassa"), "carretera_km": 36.6, "minutos": 33}
    monkeypatch.setattr(p, "_search_places", lambda q: {"sitios": [row], "frase": ""})
    r = p.navigate_to_place("Taller Nou Terrassa")
    # Read back with the full row (road distance) and sent only after «sí».
    assert r["confirmar"]["valor"] == "41.56,2.01" and sent == [] and "36,6 kilómetros por carretera" in r["frase"]


def test_fonts_can_be_used_from_the_tesla_light_cast():
    from app.main import app
    c = app.test_client()
    r = c.get("/static/salpicadero/fonts/DSEG7Classic-Bold.woff2", headers={"Origin": "https://otro.example"})
    assert r.status_code == 200 and r.headers.get("Access-Control-Allow-Origin") == "*"
    r = c.get("/static/style.css")
    assert "Access-Control-Allow-Origin" not in r.headers


def test_dar_is_not_radar():
    """Real: «Vale, y no hay para. No puedes hacer dar feedback.» switched the radar off."""
    assert not rt._is_radar_deactivation("Vale, y no hay para. No puedes hacer dar feedback.")
    assert rt._is_radar_deactivation("para el radar") and rt._is_radar_deactivation("desactiva el rada")


def test_static_requires_login_except_login_assets():
    """Auditoría: /static servía sin sesión la música personal, scripts viejos y voces."""
    from app.main import app
    c = app.test_client()
    assert c.get("/static/login_styles.css").status_code == 200
    assert c.get("/static/plano.jpg").status_code == 200   # fondo de la página de entrada
    for f in ("style.css", "wallpaper-ligero.webp", "salpicadero/salpicadero.css"):   # copia ligera del Tesla
        assert c.get("/static/" + f).status_code == 200, f
    assert c.get("/static/salpicadero/fonts/DSEG7Classic-Bold.woff2").status_code == 200
    for ruta in ("/static/script_old.js", "/static/private/silenton.mp3", "/static/audio/sin-red/kitt.wav",
                 "/static/salpicadero/fonts/../../script.js"):
        assert c.get(ruta).status_code in (302, 401, 404), ruta


def test_rejections_are_logged_once_per_minute(caplog):
    """Auditoría: lo rechazado deja rastro, sin inundar el registro con un barrido."""
    import logging
    from app import prex_auth
    from app.main import app
    prex_auth._rechazos_vistos.clear()
    c = app.test_client()
    with caplog.at_level(logging.WARNING):
        for _ in range(5):
            assert c.get("/api/auth/devices").status_code == 401
        assert c.get("/api/auth/status", headers={"Authorization": "Bearer nada"}).status_code == 401
    lineas = [r.getMessage() for r in caplog.records if "rechazado" in r.getMessage()]
    assert sum("sin sesión" in l and "/api/auth/devices" in l for l in lineas) == 1
    assert any("token no válido" in l for l in lineas)
    assert not any("nada" in l for l in lineas)   # nunca el token


def test_calentar_once_per_minute_and_validated(monkeypatch):
    """Al abrir la voicebox se calienta el modelo y la voz del perfil, como mucho una vez por minuto."""
    from app import prex_realtime as rt
    from app.main import app
    lanzados = []
    monkeypatch.setattr(rt.threading, "Thread", lambda **kw: type("T", (), {"start": lambda self: lanzados.append(kw["name"])})())
    rt._calentado.clear()
    assert rt.calentar_perfil(app, "kitt") is True
    assert rt.calentar_perfil(app, "kitt") is False
    assert rt.calentar_perfil(app, "karr") is True
    assert lanzados == ["prex-calentar", "prex-calentar"]
    assert "REGLAS OBLIGATORIAS" in rt.RESPONSE_RULE_BREVE


def test_calentar_requires_login():
    from app.main import app
    c = app.test_client()
    assert c.post("/api/calentar", json={"profile": "kitt"}).status_code in (401, 403)


def test_trampa_bloquea_al_escaner(tmp_path, monkeypatch):
    """El conductor: quien pida un .env falso queda bloqueado; nunca este PC, la tailnet ni quien trae sesión/token."""
    import json
    from app import prex_trampa, prex_auth
    from app.main import app
    monkeypatch.setattr(prex_trampa, "DIR", tmp_path)
    monkeypatch.setattr(prex_trampa, "_bloqueadas", None)
    c = app.test_client()
    fuera = {"CF-Connecting-IP": "31.13.1.7", "CF-Ray": "x"}
    otro = {"CF-Connecting-IP": "45.155.205.9", "CF-Ray": "y"}
    assert c.get("/static/style.css", headers=fuera).status_code == 200
    r = c.get("/.env", headers=fuera)
    assert r.status_code == 200 and b"DB_PASSWORD" in r.data and "no-store" in r.headers["Cache-Control"]
    assert c.get("/static/style.css", headers=fuera).status_code == 403
    assert c.get("/login", headers=fuera).status_code == 403
    assert c.get("/static/style.css", headers=otro).status_code == 200      # los demás, como siempre
    assert c.get("/wp-login.php", headers=otro).status_code == 404
    assert c.get("/login", headers=otro).status_code == 403
    # Con token válido entra aunque su IP esté bloqueada (CGNAT del móvil compartida con un escáner).
    monkeypatch.setattr(prex_auth.store, "device_for_token", lambda t: "movil" if t == "bueno" else None)
    assert c.get("/api/auth/status", headers={**fuera, "Authorization": "Bearer bueno"}).status_code == 200
    # Nunca se bloquea la tailnet ni este PC.
    assert c.get("/.git/config", headers={"CF-Connecting-IP": "100.64.0.51", "CF-Ray": "z"}).status_code == 404
    assert c.get("/.env").status_code == 200
    assert set(json.loads((tmp_path / "bloqueadas.json").read_text())) == {"31.13.1.7", "45.155.205.9"}
    filas = [json.loads(l) for l in (tmp_path / "trampa.jsonl").read_text().splitlines()]
    assert [f["ruta"] for f in filas] == ["/.env", "/wp-login.php", "/.git/config", "/.env"]
    assert prex_trampa.desbloquear("31.13.1.7")
    assert c.get("/static/style.css", headers=fuera).status_code == 200
    # Las rutas reales no son trampa.
    for ruta in ("/", "/login", "/static/style.css", "/api/auth/status", "/comando", "/guardian/", "/sw-prex.js"):
        assert not prex_trampa.es_trampa(ruta), ruta
