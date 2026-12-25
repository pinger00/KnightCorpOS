"""Login hardening, device pairing and session lifecycle."""
import time

import pytest

from app import prex_auth
from app.main import app

ORIGIN = {'Origin': 'http://localhost'}


@pytest.fixture
def anon():
    app.config['TESTING'] = True
    # No "with": the client fixture already holds a preserved context.
    return app.test_client()


def pair(c, **extra):
    return c.post('/api/pair', json={'password': 'test-only', 'name': 'P30 Pro', **extra})


# --- password login -------------------------------------------------------

def test_login_sets_valid_session(anon):
    r = anon.post('/login', data={'password': 'test-only'}, headers=ORIGIN)
    assert r.status_code == 302
    assert anon.get('/api/auth/status').status_code == 200


def test_login_throttles_per_client(anon):
    for _ in range(5):
        assert anon.post('/login', data={'password': 'bad'}).status_code == 401
    r = anon.post('/login', data={'password': 'test-only'})
    assert r.status_code == 429
    assert int(r.headers['Retry-After']) > 0


def test_throttle_uses_cf_connecting_ip_only_from_loopback(anon):
    for _ in range(5):
        anon.post('/login', data={'password': 'bad'}, headers={'CF-Connecting-IP': '203.0.113.7'})
    # A different tunnel client is unaffected by the attacker's lockout (from outside only a one-use code).
    r = anon.post('/login', data={'password': prex_auth.new_pair_code()}, headers={'CF-Connecting-IP': '198.51.100.9'})
    assert r.status_code == 302
    # A LAN peer cannot spoof its key with the header.
    for _ in range(5):
        anon.post('/login', data={'password': 'bad'}, headers={'CF-Connecting-IP': '1.2.3.4'},
                  environ_base={'REMOTE_ADDR': '192.168.1.50'})
    r = anon.post('/login', data={'password': 'test-only'}, headers={'CF-Connecting-IP': '5.6.7.8'},
                  environ_base={'REMOTE_ADDR': '192.168.1.50'})
    assert r.status_code == 429


def test_global_throttle_spaces_distributed_guessing():
    t = prex_auth.LoginThrottle(per_client=5, window=900, global_limit=3, global_interval=10)
    for i in range(3):
        t.failure(f'ip{i}', now=100 + i)
    assert t.retry_after('fresh', now=103) == 9
    assert t.retry_after('fresh', now=112.5) == 0
    assert t.retry_after('fresh', now=1100) == 0


def test_password_hash_is_supported(anon, monkeypatch):
    from werkzeug.security import generate_password_hash
    monkeypatch.setenv('ADMIN_PASSWORD_HASH', generate_password_hash('hash-only'))
    assert anon.post('/login', data={'password': 'test-only'}).status_code == 401
    assert anon.post('/login', data={'password': 'hash-only'}).status_code == 302


# --- sessions -------------------------------------------------------------

def test_legacy_session_without_timestamps_is_rejected(anon):
    with anon.session_transaction() as s:
        s['logged_in'] = True
    assert anon.get('/api/prex/status').status_code == 401


def test_idle_and_absolute_expiry(anon):
    now = int(time.time())
    with anon.session_transaction() as s:
        s.update(prex_auth.session_payload(now=now))
        s['seen'] = now - prex_auth.SESSION_IDLE_SECONDS - 1
    assert anon.get('/api/auth/status').status_code == 401
    with anon.session_transaction() as s:
        s.update(prex_auth.session_payload(now=now))
        s['iat'] = now - prex_auth.SESSION_MAX_SECONDS - 1
    assert anon.get('/api/auth/status').status_code == 401


def test_logout_and_revoke_all(client, anon):
    assert client.post('/api/auth/revoke-all').status_code == 200
    assert client.get('/api/auth/status').status_code == 401
    anon.post('/login', data={'password': 'test-only'}, headers=ORIGIN)
    anon.get('/logout')
    assert anon.get('/api/auth/status').status_code == 401


def test_cookie_secure_over_https_only(anon):
    r = anon.post('/login', data={'password': 'test-only'}, base_url='https://localhost',
                  headers={'Origin': 'https://localhost'})
    assert 'Secure' in r.headers['Set-Cookie']
    assert 'Strict-Transport-Security' in r.headers
    r = anon.post('/login', data={'password': 'test-only'}, headers=ORIGIN)
    assert 'Secure' not in r.headers['Set-Cookie']


# --- CSRF / Origin ---------------------------------------------------------

def test_state_change_requires_origin(client):
    del client.environ_base['HTTP_ORIGIN']
    assert client.post('/api/auth/revoke-all').status_code == 403
    assert client.post('/api/auth/revoke-all', headers={'Origin': 'https://evil.example'}).status_code == 403
    assert client.post('/api/auth/revoke-all', headers={'Origin': 'null'}).status_code == 403
    assert client.post('/api/auth/revoke-all', headers={'Referer': 'http://localhost/'}).status_code == 200


# --- device pairing --------------------------------------------------------

def test_pairing_flow_bearer_and_revocation(anon, client):
    r = pair(anon)
    assert r.status_code == 201
    token, device_id = r.json['token'], r.json['device_id']
    assert token not in (prex_auth.store.path().read_text())

    auth = {'Authorization': f'Bearer {token}'}
    assert anon.get('/api/prex/status', headers=auth).status_code != 401
    assert [d['id'] for d in client.get('/api/auth/devices').json['devices']] == [device_id]
    # Bearer requests carry no ambient credentials, so no Origin is needed.
    assert anon.delete(f'/api/auth/devices/{device_id}', headers=auth).status_code == 200
    token = pair(anon).json['token']
    auth = {'Authorization': f'Bearer {token}'}
    device_id = client.get('/api/auth/devices').json['devices'][0]['id']
    assert client.delete(f'/api/auth/devices/{device_id}').status_code == 200
    assert anon.get('/api/auth/status', headers=auth).status_code == 401


def test_device_token_exchanged_for_webview_session(anon, client):
    token = pair(anon).json['token']
    webview = app.test_client()
    r = webview.post('/auth/device', data={'token': token, 'next': '//evil.example'}, headers={'Origin': 'null'})
    assert r.status_code == 302 and r.headers['Location'] == '/'
    assert webview.get('/api/auth/status').json['device']
    device_id = client.get('/api/auth/devices').json['devices'][0]['id']
    client.delete(f'/api/auth/devices/{device_id}')
    assert webview.get('/api/auth/status').status_code == 401


def test_pairing_wrong_password_is_throttled(anon):
    for _ in range(5):
        assert pair(anon, password='bad').status_code == 401
    assert pair(anon).status_code == 429


def test_invalid_bearer_rejected(anon):
    assert anon.get('/api/auth/status', headers={'Authorization': 'Bearer nope'}).status_code == 401


def test_device_limit(anon, monkeypatch):
    monkeypatch.setattr(prex_auth, 'MAX_DEVICES', 2)
    assert pair(anon).status_code == 201
    assert pair(anon).status_code == 201
    assert pair(anon).status_code == 409


# --- Guardian proxy --------------------------------------------------------

@pytest.mark.parametrize('path', ['api/control', 'api/./control', 'api/x/../control', 'api//control',
                                  'api/control/', 'api/shutdown', 'api/%2e/control'])
def test_guardian_blocked_paths(client, monkeypatch, path):
    import requests
    monkeypatch.setattr(requests, 'request', lambda *a, **k: pytest.fail('reached Guardian'))
    assert client.post('/guardian/' + path, json={}).status_code in {400, 403, 404, 308}



# --- no password from the internet, one-use codes instead -------------------------------------------

TUNNEL = {'CF-Connecting-IP': '203.0.113.50', 'CF-Ray': '8f00aa-MAD'}


@pytest.mark.parametrize('headers', [TUNNEL, {'CF-Ray': 'x'}, {'X-Forwarded-For': '203.0.113.5'}])
def test_password_refused_from_internet(anon, headers):
    r = anon.post('/login', data={'password': 'test-only'}, headers=headers)
    assert r.status_code == 401
    r = anon.post('/api/pair', json={'password': 'test-only', 'name': 'x'}, headers=headers)
    assert r.status_code == 401 and 'código' in r.get_json()['error']


def test_password_still_works_on_this_pc(anon):
    assert anon.post('/login', data={'password': 'test-only'}).status_code == 302


def test_one_use_code_pairs_from_internet_once(anon):
    code = prex_auth.new_pair_code()
    assert len(code) == 11 and code[5] == '-'
    r = anon.post('/api/pair', json={'password': code.lower().replace('-', ' '), 'name': 'KnightCorp OS'},
                  headers=TUNNEL)
    assert r.status_code == 201 and len(r.get_json()['token']) >= 40
    r = anon.post('/api/pair', json={'password': code, 'name': 'otra vez'}, headers=TUNNEL)
    assert r.status_code == 401


def test_one_use_code_expires(anon):
    code = prex_auth.new_pair_code(now=time.time() - prex_auth.PAIR_CODE_SECONDS - 1)
    assert anon.post('/api/pair', json={'password': code, 'name': 'x'}, headers=TUNNEL).status_code == 401


def test_codes_are_stored_hashed():
    code = prex_auth.new_pair_code()
    stored = prex_auth._codes_path().read_text()
    assert prex_auth._normal_code(code) not in stored
