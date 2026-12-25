"""Loopback verifier; expose only through an authenticated private transport."""
import base64
import hmac
import io
import json
import os
import threading
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from profiles import Profiles

MAX_BODY = 20 * 1024 * 1024  # Ten 45-second PCM16 WAVs, base64 plus JSON.
MAX_SECONDS = 45

class Encoder:
    def __init__(self, model_directory, device='cpu'):
        import torch
        from speechbrain.inference.classifiers import EncoderClassifier
        self.torch = torch
        # Require a pre-provisioned local model. No downloads or external services.
        required = ('hyperparams.yaml', 'embedding_model.ckpt', 'classifier.ckpt',
                    'mean_var_norm_emb.ckpt', 'label_encoder.txt')
        if not all(Path(model_directory, name).is_file() for name in required):
            raise ValueError('local ECAPA model missing')
        self.model = EncoderClassifier.from_hparams(source=model_directory,
            savedir=model_directory, overrides={'pretrained_path':str(Path(model_directory).resolve())},
            run_opts={'device':device})
        self.lock = threading.Lock()

    def encode(self, encoded):
        raw = base64.b64decode(encoded, validate=True)
        with wave.open(io.BytesIO(raw), 'rb') as audio:
            if (audio.getnchannels(), audio.getsampwidth(), audio.getframerate(),
                    audio.getcomptype()) != (1, 2, 16000, 'NONE'):
                raise ValueError('WAV must be mono PCM16 at 16000 Hz')
            frames = audio.getnframes()
            if not 2*16000 <= frames <= MAX_SECONDS*16000:
                raise ValueError('audio must contain 2 to 45 seconds')
            pcm = audio.readframes(frames)
            if len(pcm) != frames*2:
                raise ValueError('truncated audio')
        tensor = self.torch.frombuffer(bytearray(pcm), dtype=self.torch.int16).float()/32768.
        if tensor.square().mean().item() < 1e-8:
            raise ValueError('silent audio')
        with self.lock, self.torch.inference_mode():
            return self.model.encode_batch(tensor.unsqueeze(0)).reshape(-1).cpu().tolist()

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass  # Never log audio, names, tokens or voice scores.

    def reply(self, status, data):
        payload = json.dumps(data, allow_nan=False).encode()
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('Content-Length', str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_GET(self):
        if self.path != '/health':
            return self.reply(404, {'error':'route unavailable'})
        # Loopback-only readiness for PREX's supervisor. Never return identities.
        # Atomic profile replacement permits an approximate directory count without
        # waiting for enrollment/inference. Readiness must not block the supervisor.
        count = sum(1 for path in self.server.profiles.directory.glob('*.json')
                    if path.is_file() and not path.is_symlink()) if self.server.profiles else 0
        self.reply(200, {'ok': True, 'loaded': self.server.encoder is not None,
                         'threshold': self.server.threshold is not None, 'profiles': count})

    def do_POST(self):
        self.connection.settimeout(20)
        if not hmac.compare_digest(self.headers.get('X-Prex-Token', '').encode('utf-8'), self.server.token.encode('ascii')):
            self.close_connection = True
            return self.reply(401, {'error':'unauthorized'})
        try:
            size = int(self.headers.get('Content-Length', '0'))
            if self.headers.get('Transfer-Encoding') or not 0 < size <= MAX_BODY:
                self.close_connection = True
                return self.reply(413, {'error':'invalid body size'})
            if self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
                return self.reply(415, {'error':'application/json required'})
            body = json.loads(self.rfile.read(size))
            # A stateless laptop may implement /embed only, never /enroll or /verify.
            if self.path == '/embed':
                return self.reply(200, {'embedding':self.server.encoder.encode(body['audio'])})
            if self.server.profiles is None:
                return self.reply(404, {'error':'route unavailable'})
            with self.server.profile_lock:
                if self.path == '/enroll':
                    samples = body['audio']
                    if not isinstance(samples, list) or not 8 <= len(samples) <= 10:
                        raise ValueError('enrollment requires 8 to 10 phrases')
                    self.server.profiles.path(body['profile'])
                    result = self.server.profiles.enroll(body['profile'],
                        [self.server.encoder.encode(sample) for sample in samples])
                elif self.path == '/verify':
                    result = self.server.profiles.verify(self.server.encoder.encode(body['audio']),
                        self.server.threshold)
                elif self.path == '/delete':
                    self.server.profiles.delete(body['profile'])
                    result = {'deleted':True}
                else:
                    return self.reply(404, {'error':'route unavailable'})
            self.reply(200, result)
        except (ValueError, KeyError, TypeError, wave.Error, EOFError):
            self.reply(400, {'error':'invalid request or audio'})
        except Exception:
            self.reply(503, {'error':'verifier unavailable'})

def main():
    token = os.environ['PREX_VOICE_TOKEN']
    if len(token) < 32 or not token.isascii():
        raise ValueError('token must contain at least 32 ASCII characters')
    encoder = Encoder(os.environ['PREX_VOICE_MODEL_DIR'], os.getenv('PREX_VOICE_DEVICE','cpu'))
    remote_url = os.getenv('PREX_VOICE_REMOTE_URL')
    if remote_url:
        from fallback import RemoteFallback
        encoder = RemoteFallback(encoder, remote_url, os.environ['PREX_VOICE_REMOTE_TOKEN'])
    server = ThreadingHTTPServer(('127.0.0.1', int(os.getenv('PREX_VOICE_PORT','17498'))), Handler)
    server.token, server.encoder = token, encoder
    directory = os.getenv('PREX_VOICE_PROFILE_DIR')
    server.profiles = Profiles(directory) if directory else None
    server.profile_lock = threading.Lock()
    threshold = os.getenv('PREX_VOICE_THRESHOLD')
    server.threshold = float(threshold) if threshold else None
    if server.threshold is not None and not -1 <= server.threshold <= 1:
        raise ValueError('invalid threshold')
    server.serve_forever()

if __name__ == '__main__': main()
