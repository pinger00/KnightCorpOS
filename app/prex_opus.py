"""Opus for the streamed voice: ~64 kbit/s instead of 768 kbit/s of raw 48 kHz PCM.

Each Opus packet (20 ms) is sent as a 2-byte big-endian length followed by the packet,
so the Voicebox can split the stream without a container and decode it with WebCodecs.
"""
import struct

OPUS_RATES = {8000, 12000, 16000, 24000, 48000}
BITRATE = 64000   # At 32k KITT sounded odd in the car; 64k sounds right in the car


def opus_available():
    try:
        import av
        av.codec.Codec("libopus", "w")
        return True
    except Exception:
        return False


def opus_packets(pcm_pieces, rate, bitrate=BITRATE):
    """Encode pieces of 16-bit mono PCM (any size) into length-prefixed Opus packets."""
    import av
    import numpy as np

    encoder = av.CodecContext.create("libopus", "w")
    encoder.sample_rate = rate
    encoder.layout = "mono"
    encoder.format = "s16"
    encoder.bit_rate = bitrate
    encoder.open()
    frame_size = encoder.frame_size
    frame_bytes = frame_size * 2
    pending = bytearray()
    pts = 0

    def encode(samples):
        nonlocal pts
        frame = av.AudioFrame.from_ndarray(samples.reshape(1, -1), format="s16", layout="mono")
        frame.sample_rate = rate
        frame.pts = pts
        pts += frame_size
        return [struct.pack(">H", p.size) + bytes(p) for p in encoder.encode(frame)]

    for piece in pcm_pieces:
        pending += piece
        whole = len(pending) - len(pending) % frame_bytes
        if not whole:
            continue
        out = []
        for start in range(0, whole, frame_bytes):
            out += encode(np.frombuffer(pending, dtype="<i2", count=frame_size, offset=start))
        del pending[:whole]
        if out:
            yield b"".join(out)
    tail = []
    if len(pending) >= 2:
        last = np.zeros(frame_size, dtype="<i2")
        usable = np.frombuffer(pending, dtype="<i2", count=len(pending) // 2)
        last[:len(usable)] = usable
        tail += encode(last)
    tail += [struct.pack(">H", p.size) + bytes(p) for p in encoder.encode(None)]
    if tail:
        yield b"".join(tail)
