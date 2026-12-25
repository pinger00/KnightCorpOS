def test_sensitive_pages_require_login():
    from app.main import app
    with app.test_client() as c:
        assert c.get('/audio-diagnostics').status_code == 302
        assert c.get('/integraciones').status_code == 302
        assert c.get('/api/prex/status').status_code == 401


def test_path_traversal_static_and_audio_are_rejected(client):
    assert client.get('/static/../prex_config.py').status_code in {404, 308}
    assert client.get('/audio/../prex_config.py').status_code in {404, 308}
    assert client.get('/audio/temp/../K1.mp3').status_code in {404, 308}


def test_login_does_not_echo_password():
    from app.main import app
    with app.test_client() as c:
        r = c.post('/login', data={'password': 'super-secret-password'})
        assert r.status_code == 401
        assert b'super-secret-password' not in r.data


def test_security_headers_present(client):
    r = client.get('/')
    assert r.headers['X-Content-Type-Options'] == 'nosniff'
    assert r.headers['Referrer-Policy'] == 'same-origin'
    assert r.headers['X-Frame-Options'] == 'SAMEORIGIN'


def test_command_logs_require_login():
    from app.main import app
    with app.test_client() as c:
        for path in ('/api/voicebox/unrecognized-commands', '/api/voicebox/unrecognized-commands.csv'):
            assert c.get(path).status_code == 401
