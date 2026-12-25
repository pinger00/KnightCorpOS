"""Bounded threaded WSGI entry point for the launcher."""
import os
from waitress import serve
from app.main import app

if __name__ == '__main__':
    serve(app,host=os.getenv('PREX_HOST','127.0.0.1'),port=int(os.getenv('PREX_PORT','8443')),
          threads=8,channel_timeout=180,max_request_body_size=25*1024*1024,
          # Streamed speech (/api/local-tts/stream): send audio as it arrives, not in 18 KB batches.
          send_bytes=4096,
          clear_untrusted_proxy_headers=True,
          # cloudflared runs on this machine: trust only its scheme header so
          # the session cookie is marked Secure behind the tunnel.
          trusted_proxy=os.getenv('PREX_TRUSTED_PROXY','127.0.0.1'),
          trusted_proxy_headers={'x-forwarded-proto'})
