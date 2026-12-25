from app import prex_stt_stream as st


def span(a_ms, b_ms):
    return {"start": a_ms * 16, "end": b_ms * 16}


def test_ends_after_silence_following_the_voice():
    assert not st.decide([span(400, 2000)], 2900, 380)["ended"]           # 900 ms of silence: still listening (the driver pauses 0.8-0.9 s mid-sentence)
    assert st.decide([span(400, 2000)], 3000, 380) == {"heard_ms": 3000, "voice_ms": 1600, "ended": True,
                                                        "reason": "fin de frase"}
    assert not st.decide([span(400, 2000), span(2300, 3100)], 3500, 380)["ended"]   # a pause, then more words


def test_no_decision_before_the_voicebox_hears_a_start_and_noise_ends_as_no_voice():
    assert st.decide([span(100, 900)], 5000, -1)["reason"] == "sin inicio de voz"
    assert not st.decide([], 1200, 300)["ended"]
    assert st.decide([], 1900, 300)["reason"] == "sin voz"
    assert st.decide([span(100, 600)], 3600, 2000)["reason"] == "sin voz"   # the only voice was long before


def test_recording_needs_every_chunk(monkeypatch):
    st.reset_for_tests()
    monkeypatch.setattr(st, "_decode", lambda data: [0.0] * 16000)
    monkeypatch.setattr(st, "_spans", lambda audio: [])
    st.add_chunk("a", 0, b"head", -1)
    st.add_chunk("a", 2, b"tail", 200)
    assert st.recording("a", 3) is None                 # chunk 1 lost: the voicebox uploads the file instead
    for seq, data in enumerate([b"h", b"e", b"y"]):
        st.add_chunk("b", seq, data, 100)
    assert st.recording("b", 3) == b"hey" and st.recording("b", 3) is None


def test_streamed_recording_reaches_whisper(client, monkeypatch):
    st.reset_for_tests()
    monkeypatch.setattr(st, "_decode", lambda data: [0.0] * 16000)
    monkeypatch.setattr(st, "_spans", lambda audio: [])
    for seq in range(2):
        r = client.post("/api/stt-stream", data=b"x" * 600, headers={"X-Stream": "s1", "X-Seq": str(seq), "X-Onset": "-1"})
        assert r.status_code == 200 and r.json["ended"] is False
    assert client.post("/api/local-stt", data={"stream_id": "s1", "chunks": "3"}).status_code == 409
    for seq in range(3):
        client.post("/api/stt-stream", data=b"x" * 600, headers={"X-Stream": "s2", "X-Seq": str(seq), "X-Onset": "-1"})
    seen = {}
    from app import prex_realtime as rt
    monkeypatch.setattr(rt, "_whisper_remote_ok", False)   # never the laptop's real Whisper
    monkeypatch.setattr(rt, "_ensure_faster_whisper", lambda: seen.setdefault("whisper", True) and False)
    client.post("/api/local-stt", data={"stream_id": "s2", "chunks": "3", "provider": "local"})
    assert seen.get("whisper")      # the 1800 bytes got past the upload checks to the transcriber


def test_early_transcription_only_if_no_voice_came_after(monkeypatch):
    """At 0.6 s of silence Parakeet starts early; voice after that throws it away."""
    from app import prex_stt_stream as st
    st.reset_for_tests()
    heard = {"ms": 0}
    monkeypatch.setattr(st, "_decode", lambda data: [0.0] * (heard["ms"] * 16))
    voice = [{"start": 0, "end": 800 * 16}]
    monkeypatch.setattr(st, "_spans", lambda audio: list(voice))
    calls = []
    monkeypatch.setattr(st, "speculate", lambda data: calls.append(len(data)) or ("Hola", True))
    heard["ms"] = 1000
    st.add_chunk("a", 0, b"x", 0)                 # 0.2 s of silence: nothing yet
    assert st.take_speculation("a") is None
    heard["ms"] = 1500
    st.add_chunk("a", 1, b"y", 0)                 # 0.7 s: starts early
    assert st.take_speculation("a").result(timeout=2) == ("Hola", True)
    voice.append({"start": 1600 * 16, "end": 2000 * 16})
    heard["ms"] = 2100
    st.add_chunk("a", 2, b"z", 0)                 # The driver went on: the early one no longer counts
    assert st.take_speculation("a") is None
    assert calls == [2]
    st.reset_for_tests()
