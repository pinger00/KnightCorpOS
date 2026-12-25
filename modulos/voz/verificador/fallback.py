"""Stateless remote embedding with CPU fallback; no profiles leave the PC."""
import ipaddress
import json
import threading
import time
from urllib.parse import urlsplit
from urllib.request import Request, build_opener, HTTPRedirectHandler, ProxyHandler
from profiles import unit


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, message, headers, new_url):
        raise ValueError('inference redirects refused')


class RemoteFallback:
    def __init__(self, local, url, token, timeout=3., retry_seconds=60., opener=None):
        parsed = urlsplit(url)
        if parsed.scheme not in ('http', 'https') or parsed.username or parsed.password:
            raise ValueError('invalid private inference URL')
        # Explicit IP only: no DNS resolution to a public endpoint.
        address = ipaddress.ip_address(parsed.hostname or '')
        if address not in ipaddress.ip_network('100.64.0.0/10'):
            raise ValueError('remote inference must use a Tailscale IPv4 address')
        if parsed.path not in ('', '/') or parsed.query or parsed.fragment:
            raise ValueError('URL must specify only host and port')
        if not token.isascii() or len(token) < 32:
            raise ValueError('invalid remote token')
        if not 0 < timeout <= 10 or retry_seconds < 1:
            raise ValueError('invalid fallback timing')
        self.local, self.url, self.token = local, url.rstrip('/')+'/embed', token
        self.timeout, self.retry_seconds = timeout, retry_seconds
        self.opener = opener or build_opener(ProxyHandler({}), NoRedirect()).open
        self.retry_at = 0.
        self.lock = threading.Lock()

    def encode(self, audio):
        # Serialize requests; bound one network attempt and avoid repeated outage stalls.
        with self.lock:
            if time.monotonic() >= self.retry_at:
                try:
                    body = json.dumps({'audio':audio}).encode()
                    request = Request(self.url, data=body, method='POST', headers={
                        'X-Prex-Token':self.token, 'Content-Type':'application/json'})
                    with self.opener(request, timeout=self.timeout) as response:
                        raw = response.read(65537)
                    if len(raw) > 65536:
                        raise ValueError('oversized inference response')
                    embedding = json.loads(raw)['embedding']
                    # Validate but preserve magnitude for the local API's consistency.
                    unit(embedding)
                    return [float(x) for x in embedding]
                except Exception:
                    self.retry_at = time.monotonic() + self.retry_seconds
            return self.local.encode(audio)
