# How the login is protected

[Castellano: the full review](SEGURIDAD_LOGIN.md) · English

The server is meant to sit behind an HTTPS tunnel with its own login as the only door.

- **Closed by default**: without a session you only reach the login page, its files and the health check.
- **Limited attempts** (`LoginThrottle` in `app/prex_auth.py`): 5 failures per client in 15 minutes and, after 30 failures overall, one attempt every
  10 seconds. The client is told apart by `CF-Connecting-IP`, and only when the connection comes from this same computer; IPv6 is grouped by /64.
- **Pairing a phone**: `POST /api/pair` swaps the password for a 256-bit token, shown once; only its SHA-256 is stored. It can be revoked with
  `DELETE /api/auth/devices/<id>`. At most 10 devices.
- **Cookies**: `HttpOnly`, `SameSite=Strict`, and `Secure` whenever the request arrives over HTTPS, plus HSTS.
- **Sessions** end after 12 hours without use and after 7 days at most. `/logout` closes yours; `POST /api/auth/revoke-all` closes them all.
- **Password**: compared in constant time; use `ADMIN_PASSWORD_HASH` (scrypt) so that it is not kept in clear text. Choose 20 or more random characters, or
  a phrase of five or more words.
- **Requests that change something** are rejected without an `Origin` or `Referer` from the same site.
- **Guardian** only listens on this computer, and its control and shutdown routes are blocked.

`cloudflared` must run **on the same computer** as the server; on another machine, all clients would share one attempt limit.

Tests: `tests/test_auth.py`.
