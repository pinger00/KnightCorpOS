import sys
import socket
import stat
import os
import subprocess
import pytest
import run


def test_secret_persists_with_private_permissions(tmp_path,monkeypatch):
    monkeypatch.delenv('PREX_SESSION_SECRET',raising=False)
    first=run.session_secret(tmp_path)
    assert first==run.session_secret(tmp_path) and len(first)==64
    assert stat.S_IMODE((tmp_path/'.session-secret').stat().st_mode)==0o600


def test_occupied_port_is_reported_without_stopping_service():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0));sock.listen()
        with pytest.raises(RuntimeError,match='ocupado'):
            run.ensure_available('127.0.0.1',sock.getsockname()[1])
        assert sock.fileno()!=-1


def test_guardian_demo_is_separate_and_read_only(tmp_path,monkeypatch):
    monkeypatch.setenv('GUARDIAN_URL','http://127.0.0.1:8787')
    monkeypatch.setenv('TESSIE_MOCK','true');monkeypatch.setenv('TESSIE_TOKEN','test-secret')
    env=run.guardian_environment(tmp_path)
    assert 'TESSIE_TOKEN' not in env
    assert env['CONTROL_ENABLED']==env['CAPTURE_ENABLED']=='false'
    assert env['TESSIE_DB_PATH']==str(tmp_path/'guardian.sqlite3')


def test_guardian_managed_rejects_nonlocal_url(tmp_path, monkeypatch):
    monkeypatch.setenv('GUARDIAN_URL', 'https://example.com')
    with pytest.raises(RuntimeError, match='modo gestionado'):
        run.guardian_environment(tmp_path)


def test_guardian_real_passes_tessie_key_as_token(tmp_path, monkeypatch):
    monkeypatch.setenv('GUARDIAN_URL', 'http://127.0.0.1:8787')
    monkeypatch.setenv('TESSIE_MOCK', 'false')
    monkeypatch.setenv('TESSIE_API_KEY', 'real-secret-for-env-only')
    env = run.guardian_environment(tmp_path)
    assert env['TESSIE_TOKEN'] == 'real-secret-for-env-only'
    assert env['CONTROL_ENABLED'] == env['CAPTURE_ENABLED'] == 'false'


def test_selfcheck_script_exists_and_runs_expected_checks():
    script = run.ROOT / 'scripts' / 'prex_selfcheck.sh'
    text = script.read_text()
    assert script.exists()
    assert 'pytest tests -q' in text
    assert 'node --test tests/test_voicebox.cjs' in text
    assert 'node --check app/static/realtime.js' in text



def test_env_example_documents_runtime_variables():
    example = (run.ROOT / '.env.example').read_text()
    required = {
        'ADMIN_PASSWORD', 'PREX_SESSION_SECRET', 'PREX_HOST', 'PREX_PORT',
        'PREX_DEFAULT_LANGUAGE', 'PREX_LOCAL_TIMEZONE', 'PREX_TIME_USE_CAR_LOCATION', 'PREX_DATA_DIR', 'PREX_COOKIE_SECURE',
        'PREX_TLS_CERT', 'PREX_TLS_KEY', 'PREX_STARTUP_CHECKS',
        'LMSTUDIO_URL', 'LMSTUDIO_MODEL', 'LMSTUDIO_REASONING_BUDGET',
        'PREX_VISION_TO_LM', 'PREX_VISION_MODEL',
        'VOXCPM_URL', 'VOXCPM_DISCOVERY', 'PREX_VOXCPM_CFG',
        'PREX_TTS_MANAGED', 'PREX_VOXCPM_PORT', 'PREX_VOXCPM_MODEL',
        'PREX_VOXCPM_CACHE', 'PREX_VOXCPM_COMPILE', 'PREX_VOICE_REFERENCE_ROOT',
        'FASTER_WHISPER_URL', 'FASTER_WHISPER_PYTHON', 'PREX_STT_PROVIDER',
        'PREX_WHISPER_MODEL', 'PREX_WHISPER_DEVICE', 'PREX_WHISPER_COMPUTE',
        'PREX_WHISPER_THREADS', 'PREX_WHISPER_INITIAL_PROMPT',
        'OPENAI_API_KEY', 'OPENAI_REALTIME_MODEL', 'OPENAI_REALTIME_VOICE',
        'OPENAI_TRANSCRIBE_MODEL', 'OPENAI_TEXT_MODEL',
        'TESSIE_API_KEY', 'VIN', 'CONTROL_ENABLED', 'GUARDIAN_URL',
        'GUARDIAN_ENABLED', 'GUARDIAN_MANAGED', 'TESSIE_MOCK',
        'ATLAS_ROOT', 'ATLAS_REMEMBER', 'PREX_ENABLE_CLASSIC_ROUTES',
        'ELEVEN_LABS_API_KEY', 'VOICE_ID', 'VOICE_ID1', 'VOICE_ID2', 'VOICE_ID3',
        'GOOGLE_PLACES_API_KEY', 'TIMEZONEDB_API_KEY',
    }
    for key in sorted(required):
        assert f'{key}=' in example



def test_unrecognized_commands_cli_script_exists():
    script = run.ROOT / 'scripts' / 'prex_unrecognized_commands.py'
    text = script.read_text()
    assert script.exists()
    assert 'recent_unrecognized_commands' in text
    assert '--limit' in text
    assert '--markdown' in text


def test_unrecognized_commands_cli_runs_directly(tmp_path):
    env = os.environ.copy()
    env['PREX_DATA_DIR'] = str(tmp_path)
    result = subprocess.run(
        [sys.executable, str(run.ROOT / 'scripts' / 'prex_unrecognized_commands.py'), '--limit', '1'],
        cwd=run.ROOT,
        env=env,
        text=True,
        capture_output=True,
        timeout=10,
    )
    assert result.returncode == 0
    assert 'No hay comandos no reconocidos registrados.' in result.stdout
    assert result.stderr == ''
