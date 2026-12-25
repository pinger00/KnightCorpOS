import os
import pytest

import tempfile
os.environ['PREX_RUNTIME_LOG'] = os.path.join(tempfile.mkdtemp(prefix='prex-tests-'), 'prex-runtime.log')
os.environ['PREX_CORPUS'] = os.path.join(os.path.dirname(os.environ['PREX_RUNTIME_LOG']), 'frases.jsonl')   # Never the driver's real phrases
os.environ['PREX_CASA'] = os.path.join(os.path.dirname(__file__), 'casa.json')   # a made-up home, never the real one
os.environ['PREX_STARTUP_CHECKS'] = 'false'
os.environ['PREX_TTS_PREWARM'] = 'false'
os.environ['PREX_MEMORY_BACKGROUND'] = 'false'
os.environ['PREX_MEMORY_AUTO'] = 'false'
os.environ['ADMIN_PASSWORD'] = 'test-only'
os.environ['PREX_SESSION_SECRET'] = 'test-only'
os.environ['PREX_STT_PARAKEET'] = 'false'   # tests that want it patch prex_parakeet
os.environ['PREX_STT_DEBUG_DIR'] = ''   # Tests must not drop fake recordings among the driver's real ones
os.environ['PREX_LMSTUDIO_MANAGED'] = 'false'   # a test seeing «no model» must never make the real LM Studio load one
os.environ['PREX_MAPAS_AUTO'] = 'false'   # do not look for this home's own maps
os.environ['PREX_AVISOS_RUTA'] = 'false'   # no background road-warning thread (and no downloads) in tests

from app.main import app  # loads the real .env (python-dotenv does not override what is set above)

# The real .env now stores ADMIN_PASSWORD_HASH, which verify_password prefers: tests use their own.
os.environ.pop('ADMIN_PASSWORD_HASH', None)
from app.prex_auth import session_payload, throttle


@pytest.fixture(autouse=True)
def no_shared_gpu_changes(monkeypatch):
    # A fuzz test once called /api/memoria/sleep and the real sleep unloaded LM Studio's day model
    # and stopped VoxCPM2. No test may load/unload models or suspend the voice.
    from app import prex_memory
    monkeypatch.setattr(prex_memory, '_load_sleep_model', lambda *a, **k: False)
    monkeypatch.setattr(prex_memory, '_release_sleep_model', lambda *a, **k: None)

    def no_real_model(*a, **k):
        raise RuntimeError('tests must not call the real LM Studio')
    from app import prex_realtime
    monkeypatch.setattr(prex_realtime, '_lmstudio_completion', no_real_model)


@pytest.fixture(autouse=True)
def no_background_guardian(monkeypatch):
    # The real .env is loaded: without this, Guardian refreshes would reach Tessie from the tests.
    from app import prex_integration
    monkeypatch.setattr(prex_integration, 'refresh_guardian', lambda force=False: None)
    # Nor may Atlas queries reach the live recall service: tests use their own documents.
    monkeypatch.delenv('ATLAS_SERVICE_URL', raising=False)


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv('PREX_DATA_DIR', str(tmp_path))
    monkeypatch.delenv('ATLAS_ROOT', raising=False)
    from app import prex_realtime as rt
    monkeypatch.setenv('PREX_TIME_USE_CAR_LOCATION', 'true')
    monkeypatch.setattr(rt, 'get_car_location', lambda: {})
    app.config['TESTING'] = True
    with app.test_client() as client:
        # Browsers send Origin on same-origin POSTs; PREX rejects them without it.
        client.environ_base['HTTP_ORIGIN'] = 'http://localhost'
        with client.session_transaction() as session:
            session.update(session_payload())
        yield client


@pytest.fixture(autouse=True)
def fresh_auth_state(tmp_path, monkeypatch):
    monkeypatch.setenv('PREX_DATA_DIR', str(tmp_path))
    throttle.reset()
    yield
    throttle.reset()


@pytest.fixture(autouse=True)
def _isolated_safety_incidents(monkeypatch, tmp_path):
    """Tests must never read or close the driver's real safety incidents."""
    from app import prex_safety
    monkeypatch.setattr(prex_safety, "FILE", tmp_path / "incidencias.json")


@pytest.fixture(autouse=True)
def _isolated_safety_said(monkeypatch, tmp_path):
    """Nor the record of which warnings were already said."""
    import app.prex_realtime as rt
    monkeypatch.setattr(rt, "_SAFETY_SAID_FILE", tmp_path / "avisos_dichos.json")
    rt._safety_announced.clear()


@pytest.fixture(autouse=True)
def _isolated_map_fixes(monkeypatch, tmp_path):
    from app import prex_map_fixes
    monkeypatch.setattr(prex_map_fixes, "FILE", tmp_path / "correcciones.json")


@pytest.fixture(autouse=True)
def no_real_development_folder(tmp_path, monkeypatch):
    # Tests must never write PREX_NOTA/PREX_FEEDBACK into the real shared chat (two test notes
    # «Explica BMS_w010…» reached PREX-competicion/chat.txt through a route test).
    import app.prex_development as dev
    root = tmp_path / 'prex-competicion'
    root.mkdir(exist_ok=True)
    (root / 'chat.txt').touch()
    monkeypatch.setattr(dev, 'ROOT', root)
    dev._pending_note.clear()
    yield
    dev._pending_note.clear()


@pytest.fixture(autouse=True)
def _sin_escribir_en_los_datos_reales(monkeypatch, tmp_path):
    """A test that feeds CAN or OBD frames must not write the real trip file nor cell readings in Guardian's base."""
    from app import prex_celdas, prex_ultimo_viaje
    monkeypatch.setattr(prex_celdas.CELDAS, "guardar", lambda *a: None)
    monkeypatch.setattr(prex_ultimo_viaje.VIVO, "path", tmp_path / "viaje_vivo.json")
