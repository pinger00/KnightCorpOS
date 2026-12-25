# PREX 1.1.16 — teléfono y PC

Este paquete reúne la app Android PREX (fork de Castla), el servidor PREX Linux
y el relay HTTPS. Descomprime en una carpeta permanente: `PREX` es el lanzador
del PC y `android/PREX.apk` es la aplicación del teléfono. No es un ejecutable
universal para Android, Windows y Linux. El instalador del PC es para Linux
con systemd de usuario, Python 3.11+, Node.js 18+ y Tailscale.

## Primer arranque en otro PC

1. Conecta el PC y el teléfono a tu propia red Tailscale. Instala Shizuku en el
   teléfono y concédele a PREX los permisos que solicite para control táctil.
2. En la carpeta descomprimida ejecuta `bash PREX --install --stt`.
   Necesita Internet y espacio para dependencias/modelos. El instalador heredado
   de voz utiliza PyTorch CUDA 12.4: otras GPU o equipos sin NVIDIA requieren
   ajustar esa dependencia. Instala LM Studio y carga un modelo apropiado.
3. Copia `pc/.env.example` a `pc/.env`, define una contraseña ADMIN_PASSWORD
   propia y configura los proveedores/modelos. No copies las claves de otro
   equipo. Los pesos, memorias, sesiones, credenciales y voces privadas no se
   incluyen. Para voz personalizada aporta tus propias referencias y configura
   `PREX_VOICE_REFERENCE_ROOT`.
4. Instala `android/PREX.apk` en el teléfono. Actualiza la versión anterior
   conservando su identificador interno; no la desinstales para actualizar.
5. Ejecuta `bash PREX --configure --phone-ip 100.x.y.z` con la IP **Tailscale del
   teléfono**, no la IP LAN. Detecta el dominio del nuevo PC. También admite
   `--public-host nombre-pc.nombre-red.ts.net`. La configuración se guarda
   localmente en `~/.config/prex/connection.json`; no está fijada dentro del APK.
6. Ejecuta los comandos que imprime para activar el servicio. Al mover la
   carpeta después de instalar, repite la configuración para actualizar rutas.

## Dos direcciones diferentes

- **Servidor PREX privado:** `https://nombre-pc.nombre-red.ts.net`. Se configura
  en Ajustes → Servidor PREX del teléfono. El botón **Abrir PREX** abre ese
  servidor en el navegador del teléfono. El PC debe tener Tailscale Serve
  dirigido al PREX local. En un PC nuevo, revisa `tailscale serve status`
  antes de configurar `tailscale serve --bg --https=443 http://127.0.0.1:8443`;
  no sobrescribas un servicio que ya ocupe ese puerto.
- **Duplicación pública para Tesla:**
  `https://nombre-pc.nombre-red.ts.net:10000/?profile=tesla-mcu2`.
  Configura una frase de acceso en la app. Inicia el relay y publica sólo éste
  con `tailscale funnel --bg --https=10000 http://127.0.0.1:19090`.
  Tailscale puede pedir habilitar Funnel en su consola. Guarda esa URL en la app
  (perfil Tesla MCU2) y en favoritos del Tesla. **Nunca publiques el puerto 443
  privado mediante Funnel.**

En uso: abre PREX en el móvil, inicia duplicación, pulsa **Abrir PREX** y abre
el favorito en el Tesla. El teléfono mantiene Tailscale conectado. PC y teléfono
deben estar encendidos. Cerrar la ventana del servidor no para el relay del
usuario; para pararlo usa `systemctl --user stop castla-relay.service`.

La URL pertenece al PC y a la red Tailscale, no a la marca de la app. Cambiar el
nombre del PC/red o trasladarlo a otra red puede cambiarla. Para una dirección
propia independiente hará falta gestionar un dominio y una entrada HTTPS aparte.

## Alcance comprobado

Se han probado compilación, ajustes persistentes, URL configurable, autenticación,
negociación MJPEG y relay con pruebas automáticas. La instalación completa en un
segundo PC y el acceso público desde el MCU2 siguen necesitando prueba real.
Funnel limita el ancho de banda; no se garantiza MJPEG 1080p a 30 fps por 4G.
Documentación: https://tailscale.com/docs/features/tailscale-funnel

El APK de prueba está firmado con la misma clave de desarrollo que las versiones
locales anteriores; la clave privada no se distribuye. Las futuras versiones
deben mantener esa firma para actualizar sin perder datos. Las actualizaciones
automáticas del Castla original están desactivadas en este fork.

`source/` contiene el código de la app, relay e instalador; `pc/` contiene el
código del servidor. Se conservan las licencias originales. `BUILD.json` registra
las versiones y exclusiones. `SHA256SUMS` permite comprobar los archivos.
