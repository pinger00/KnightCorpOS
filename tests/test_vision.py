from app import prex_vision as vision


def test_vision_status_is_clean_when_kinect_missing(monkeypatch):
    monkeypatch.setattr(vision, '_lsusb_text', lambda: '')
    status = vision._status_payload()
    assert status['detected'] is False
    assert status['ok'] is False
    assert status['helper']['message'] == 'Kinect no detectado'


def test_kinect_led_missing_device_fails_cleanly(monkeypatch):
    monkeypatch.setattr(vision, '_kinect_parts', lambda: [])
    ok, payload = vision.set_led('green')
    assert ok is False
    assert payload['error'] == 'Kinect no detectado'


def test_kinect_tilt_clamps_angle_and_uses_helper(monkeypatch):
    calls = []
    monkeypatch.setattr(vision, '_kinect_parts', lambda: [{'id':'045e:02ae','label':'Xbox NUI Camera'}])
    monkeypatch.setattr(vision, '_ensure_control_helper', lambda: (True, 'ok'))
    def fake_run(cmd, timeout=4):
        calls.append(cmd)
        return 0, '{"ok":true,"tilt":30}'
    monkeypatch.setattr(vision, '_run', fake_run)
    ok, payload = vision.set_tilt(99)
    assert ok is True
    assert payload['tilt'] == 30
    assert calls[-1][-1] == '30'
