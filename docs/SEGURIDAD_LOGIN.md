# Revisión de seguridad del login web de PREX (base ae7c31f)

Castellano · [English: how it works today](LOGIN_SECURITY.md)

Alcance: `app/prex_auth.py`, `app/main.py`,
`app/serve.py`, `run.py`, proxy de Guardian (`app/prex_integration.py`).
Objetivo: decidir si se puede publicar `prex.tu-dominio.example` (Cloudflare → PC :8543)
con **solo el login de PREX**.

**Veredicto inicial: todavía no.** Había que corregir antes los puntos 1, 2 y 3.

**Estado: corregidos 1–7.** Ver "Correcciones aplicadas" al final.

## Lo que ya está bien
- Denegación por defecto: `before_request` exige sesión salvo `login`, `static`, `favicon`, `health`.
- Cookie `HttpOnly` + `SameSite=Strict`; secreto de sesión persistente generado por `run.py`.
- Comprobación de `Origin` en POST/PUT/DELETE/PATCH cuando la cabecera existe.
- Waitress con `clear_untrusted_proxy_headers=True`; `MAX_CONTENT_LENGTH` de 25 MB.
- No se registran contraseñas ni datos del formulario.
- Guardian escucha solo en loopback y `run.py` fuerza `CONTROL_ENABLED=false`.

## Hallazgos

| # | Gravedad | Hallazgo | Corrección en mi copia |
|---|---|---|---|
| 1 | **Crítica** (al publicar) | `/login` no tiene ningún límite de intentos: fuerza bruta ilimitada desde Internet contra una única contraseña. | Límite por cliente (IP de `CF-Connecting-IP` **solo** si la conexión llega de loopback) + límite global con retardo creciente, sin bloquear del todo al dueño. Opcional: regla de rate limiting en Cloudflare. |
| 2 | Alta | `PREX_COOKIE_SECURE` vale `false` por defecto (y en la instalación actual). Detrás del túnel HTTPS la cookie debe ser `Secure`. | `Secure` obligatorio cuando se sirva por túnel; prefijo `__Host-`. |
| 3 | Alta | Sesiones sin caducidad ni revocación: la cookie firmada es válida para siempre y no hay logout. Una cookie robada no se puede invalidar salvo cambiando el secreto. | Caducidad (p. ej. 12 h de inactividad / 7 días máx.), `/logout`, contador de generación para "cerrar todas las sesiones". |
| 4 | Media | Contraseña guardada en claro en `.env` y comparada con `==` (no constante en tiempo). | `hmac.compare_digest`; guardar hash scrypt en lugar de la contraseña. Recomendar ≥ 20 caracteres aleatorios o frase de 5+ palabras. |
| 5 | Media (post-login) | Proxy de Guardian: el bloqueo de `api/control` es por igualdad exacta y se salta con `api/./control` (`requests` normaliza el `.` y llega a `/api/control`). También deja pasar `api/shutdown` y `api/connection` (POST/DELETE: cambiar o borrar el token de Tessie). Impacto hoy bajo porque `CONTROL_ENABLED=false`. | Lista blanca de rutas de solo lectura (GET) en vez de lista negra. |
| 6 | Baja | Si falta `Origin`, el POST se acepta; la protección CSRF depende solo de `SameSite=Strict`. | Exigir `Origin` o `Referer` del mismo host en peticiones que cambian estado. |
| 7 | Baja | Sin `Strict-Transport-Security` ni `Content-Security-Policy`. | HSTS cuando se sirva por HTTPS; CSP básica. |

## Fuera de alcance / pendiente
- Revisar si algún fichero de `app/static/` (público sin sesión) no debería serlo.
- Cloudflare Access delante del login: opcional: los puntos 1–3 lo hacen innecesario para uso personal, pero seguiría siendo la mejor defensa en profundidad.

## Correcciones aplicadas

- **Límite de intentos** (`LoginThrottle` en `app/prex_auth.py`): 5 fallos por cliente en 15 min y, a partir de
  30 fallos globales, un intento cada 10 s. La clave de cliente es `CF-Connecting-IP` solo si el par TCP es
  loopback (cloudflared local); IPv6 agrupado por /64. Se aplica a `/login`, `/api/pair` y `/auth/device`.
- **Emparejamiento de dispositivos** (para la app): `POST /api/pair` cambia la contraseña por un token de 256 bits
  (se muestra una sola vez; en disco solo su SHA-256, `data/auth.json` con permisos 0600). La app lo usa como
  `Authorization: Bearer` o lo canjea en `POST /auth/device` por una sesión para el WebView. Revocación en
  `DELETE /api/auth/devices/<id>`; máximo 10 dispositivos.
- **Cookie `Secure`** automática cuando la petición llega por HTTPS (waitress confía en `X-Forwarded-Proto` solo
  desde `PREX_TRUSTED_PROXY`, por defecto 127.0.0.1) + HSTS.
- **Sesiones**: caducan a las 12 h sin uso y a los 7 días como máximo; `/logout`; `POST /api/auth/revoke-all`
  cierra todas; revocar un dispositivo cierra sus sesiones. Las cookies antiguas sin marca de tiempo se rechazan.
- **Contraseña**: `hmac.compare_digest`; admite `ADMIN_PASSWORD_HASH` (scrypt de werkzeug).
- **Proxy de Guardian**: rechaza segmentos `.`, `..` y vacíos; bloquea `api/control` y `api/shutdown`.
- **CSRF**: con sesión por cookie, un POST/PUT/DELETE/PATCH sin `Origin` ni `Referer` se rechaza.

Requisito operativo: el `cloudflared` de `prex.tu-dominio.example` debe correr **en el PC**; si corriera en
otra máquina, todos los clientes compartirían clave de límite.

Pruebas: `tests/test_auth.py` (22 casos) + suite completa (147 en verde) + prueba manual con waitress en :8543
simulando cabeceras del túnel.
