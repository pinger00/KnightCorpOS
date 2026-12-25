# PREX: acceso HTTPS para Tesla MCU2

Entrada prevista para guardar en favoritos:

`https://nombre-pc.nombre-red.ts.net:10000/?profile=tesla-mcu2`

Esta URL solo estará disponible después de instalar el servicio y activar
Funnel. El puerto 10000 está separado del PREX privado en HTTPS 443 y de su
servidor local en 8443. Hace falta probar esta URL en el MCU2 real: las pruebas
de escritorio no confirman que el navegador Tesla acepte ese puerto ni su
rendimiento por 4G.

## Recorrido y requisitos

MCU2 HTTPS/WSS → Tailscale Funnel → PC / relay local → Tailscale → Castla en
`100.x.y.z:9090`. El teléfono sigue abriendo PREX por su conexión Tailscale.
El PC y el teléfono deben estar encendidos y conectados. El tráfico público
usa TLS; el salto PC–teléfono está cifrado por Tailscale. El HTTP entre Funnel
y el relay está limitado al loopback del PC.

Funnel proporciona dominio y certificado, sin comprar un dominio. Tiene
límites de ancho de banda que no se pueden configurar: la fluidez de MJPEG
1080p debe medirse en el coche. Documentación oficial:
https://tailscale.com/docs/features/tailscale-funnel

El relay solo reenvía a un teléfono fijo; no es un proxy abierto. Cada nueva
petición comprueba que Castla anuncie autenticación obligatoria y
`authVersion >= 2`. Versiones antiguas, teléfonos sin conexión y autenticación
desactivada dan 503. Los streams abiertos se cierran si falla esta comprobación.
La frase y la sesión se verifican en Castla. El relay no guarda contraseñas.
Los intentos de autenticación se limitan también en el teléfono. El proxy
descarta cabeceras de IP falsificables y cookies ajenas a Castla.

## Instalación portable

Requiere Linux con systemd de usuario, Node.js 18+ y Python 3.11+. Indica la IP
Tailscale del teléfono. El instalador detecta el dominio del PC conectado; puedes
indicar --public-host nombre-pc.nombre-red.ts.net. Guarda la configuración local
en ~/.config/prex/connection.json. La unidad mantiene el nombre castla-relay
para actualizar instalaciones existentes. Guía conjunta: ../prex-package/LEEME.md.

No se publica ningún puerto al instalar. Las direcciones mostradas son ejemplos.

Revisar la unidad concreta antes de instalar:

```sh
python3 tools/mcu2-relay/install-service.py --phone-ip 100.x.y.z
```

Instalar y arrancar el servicio del usuario:

```sh
python3 tools/mcu2-relay/install-service.py --phone-ip 100.x.y.z --install
systemctl --user daemon-reload
systemctl --user enable --now castla-relay.service
```

El servicio escucha únicamente en `127.0.0.1:19090`. Antes de publicar,
comprobar el teléfono con Castla 1.1.14 o posterior y una frase configurada:

```sh
curl -i -H 'Host: nombre-pc.nombre-red.ts.net:10000' http://127.0.0.1:19090/api/auth/status
```

Guardar primero la configuración actual y revisar que el puerto 10000 esté
libre en `tailscale serve status --json`. La configuración conocida de PREX
es `https://nombre-pc.nombre-red.ts.net:443` → `http://127.0.0.1:8443`.

```sh
tailscale serve status --json > /tmp/castla-serve-before.json
tailscale funnel --bg --https=10000 http://127.0.0.1:19090
tailscale funnel status
```

Si Funnel aún no está habilitado en la cuenta, su CLI devuelve una página de
autorización. Ese paso debe completarse para tener una URL pública. No usar
`funnel reset` ni cambiar el puerto 443: afectarían a PREX.

En Castla, guardar la URL pública anterior y activar el perfil Tesla MCU2.
Para conectar: iniciar Castla, abrir el favorito en el MCU2, elegir las palabras
mostradas en el teléfono y pulsar el botón de inicio. Las palabras solo se
muestran en el teléfono; no deben copiarse a registros.

## Pruebas y parada

```sh
node --test tools/mcu2-relay/relay.test.mjs
tailscale funnel --https=10000 off
systemctl --user stop castla-relay.service
```

Las pruebas automáticas cubren autenticación desactivada/antigua, cabeceras y
cookies, host/target inválidos, cuerpo excesivo, rechazos WebSocket, transporte
binario secundario y cierre de streams al perder la protección. No sustituyen
la prueba de vídeo, audio y tacto en el MCU2.
