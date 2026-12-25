from app import prex_utils


class DummyResponse:
    status_code = 200
    text = '{}'
    content = b'audio'
    def json(self):
        return {'results': []}


def test_find_nearby_places_does_not_log_api_key(monkeypatch, caplog):
    calls = []
    monkeypatch.setattr(prex_utils, 'google_places_api_key', 'SECRET_GOOGLE_KEY')
    def fake_get(url, timeout=None):
        calls.append((url, timeout))
        return DummyResponse()
    monkeypatch.setattr(prex_utils.requests, 'get', fake_get)
    prex_utils.find_nearby_places(1, 2, 'cafetería')
    assert calls and calls[0][1] == (3, 20)
    assert 'SECRET_GOOGLE_KEY' not in caplog.text
    assert 'key=SECRET_GOOGLE_KEY' in calls[0][0]


def test_timezone_helpers_use_timeouts(monkeypatch):
    calls = []
    def fake_get(url, timeout=None):
        calls.append(timeout)
        return DummyResponse()
    monkeypatch.setattr(prex_utils.requests, 'get', fake_get)
    prex_utils.get_timezone_by_location(1, 2)
    prex_utils.get_current_time('Europe/Andorra')
    assert calls == [(3, 20), (3, 20)]
