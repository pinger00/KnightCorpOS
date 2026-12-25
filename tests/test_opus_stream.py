import struct

import numpy as np
import pytest

from app.prex_opus import opus_available, opus_packets

pytestmark = pytest.mark.skipif(not opus_available(), reason="PyAV sin libopus")
RATE = 48000


def speechlike(seconds=1.5):
    t = np.arange(int(RATE * seconds)) / RATE
    tone = sum(np.sin(2 * np.pi * f * t) / k for k, f in enumerate((180, 360, 540, 900, 2200), 1))
    envelope = 0.5 + 0.5 * np.sin(2 * np.pi * 3 * t)
    return (tone * envelope * 6000).astype("<i2")


def split_packets(stream):
    packets, at = [], 0
    while at < len(stream):
        size = struct.unpack(">H", stream[at:at + 2])[0]
        packets.append(stream[at + 2:at + 2 + size])
        at += 2 + size
    assert at == len(stream)
    return packets


def decode(packets):
    import av
    decoder = av.CodecContext.create("libopus", "r")
    decoder.sample_rate = RATE
    decoder.layout = "mono"
    out = []
    for data in packets:
        for frame in decoder.decode(av.Packet(data)):
            out.append(frame.to_ndarray().reshape(-1))
    return np.concatenate(out)


def test_odd_network_pieces_round_trip_with_same_length_and_shape():
    pcm = speechlike().tobytes()
    pieces = [pcm[i:i + 4097] for i in range(0, len(pcm), 4097)]   # odd sizes, split samples
    stream = b"".join(opus_packets(iter(pieces), RATE))
    packets = split_packets(stream)
    decoded = decode(packets)
    original = np.frombuffer(pcm, dtype="<i2").astype(np.float32) / 32768
    assert abs(len(decoded) - len(original)) <= 2 * 960
    # Opus delays its output by its pre-skip; compare after aligning it.
    best = max(np.corrcoef(original[2000:60000], decoded[2000 + lag:60000 + lag])[0, 1] for lag in range(0, 400, 4))
    assert best > 0.9


def test_bitrate_is_far_below_raw_pcm():
    pcm = speechlike(3).tobytes()
    stream = b"".join(opus_packets(iter([pcm]), RATE))
    assert len(stream) * 8 / 3 < 100000         # Raw PCM is 768 kbit/s; 64k (~90 kbit/s measured with overhead)
    assert len(stream) < len(pcm) / 8


def test_empty_and_tiny_input():
    split_packets(b"".join(opus_packets(iter([]), RATE)))   # well-formed even with no audio
    stream = b"".join(opus_packets(iter([b"\x01\x00\x02"]), RATE))
    assert split_packets(stream)


class FakeUpstream:
    ok = True
    status_code = 200
    headers = {"X-Sample-Rate": "48000"}

    def __init__(self, pcm):
        self.pcm, self.closed = pcm, False

    def iter_content(self, chunk_size):
        for i in range(0, len(self.pcm), chunk_size):
            yield self.pcm[i:i + chunk_size]

    def close(self):
        self.closed = True


@pytest.fixture
def voice(monkeypatch, tmp_path):
    from app import prex_realtime as rt
    reference = tmp_path / "ref.wav"
    reference.write_bytes(b"RIFF")
    pcm = speechlike(1).tobytes()
    upstreams = []

    def post(*a, **k):
        upstreams.append(FakeUpstream(pcm))
        return upstreams[-1]

    monkeypatch.setattr(rt, "_find_voxcpm_url", lambda: "http://voxcpm")
    monkeypatch.setattr(rt, "_local_reference", lambda profile: reference)
    monkeypatch.setattr(rt, "_voxcpm_payload", lambda text, profile: {})
    monkeypatch.setattr(rt.requests, "post", post)
    return pcm, upstreams


def test_stream_sends_opus_only_when_asked(client, voice):
    pcm, upstreams = voice
    raw = client.post("/api/local-tts/stream", json={"text": "Hola"})
    assert raw.headers["X-Codec"] == "pcm" and raw.data == pcm
    opus = client.post("/api/local-tts/stream", json={"text": "Hola", "codec": "opus"})
    assert opus.headers["X-Codec"] == "opus" and opus.headers["X-Sample-Rate"] == "48000"
    assert len(opus.data) < len(pcm) / 6 and split_packets(opus.data)   # 64k
    assert all(u.closed for u in upstreams)
    # The generation lock is released after each stream, so a third request is not refused as busy.
    assert client.post("/api/local-tts/stream", json={"text": "Otra", "codec": "opus"}).status_code == 200
