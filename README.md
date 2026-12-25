# KnightCorp OS: la app del móvil

La app de Android que une el móvil, el coche y tu asistente:

- El voicebox y el salpicadero, también en la pantalla del Tesla.
- Conversación por voz, y órdenes básicas aunque no haya conexión.
- Datos del coche por OBD y por PrexPilot, sin pasar por el servidor.
- Duplicar la pantalla del móvil en el navegador del Tesla.
- Si falla un camino hasta tu servidor, prueba el siguiente.

Parte de [**Castla**](https://castla.app), de Suprhimp (licencia Apache 2.0). Su presentación original sigue en [`README.en.md`](README.en.md) y en los demás idiomas.

## Compilar

Con JDK 17 y el SDK de Android:

```bash
./gradlew testReleaseUnitTest assembleRelease
```

Para firmarla con tu clave, indica dónde está con `PREX_KEYSTORE_PROPERTIES` (un fichero con `storeFile`, `storePassword`, `keyAlias` y `keyPassword`).
El modelo de voz sin conexión y `cloudflared` no caben en git: vienen con el instalador (`app-binarios`).
La dirección de tu servidor se pone en Ajustes; la app no lleva ninguna.

## English

The Android app that joins the phone, the car and your assistant:

- The voicebox and the dashboard, also on the Tesla's screen.
- Voice conversation, and basic commands even without a connection.
- Car data through OBD and PrexPilot, without going through the server.
- Mirroring the phone's screen in the Tesla's browser.
- If one path to your server fails, it tries the next.

It grew from [**Castla**](https://castla.app), by Suprhimp (Apache 2.0 licence). Its original introduction is still in [`README.en.md`](README.en.md) and in the
other languages.

To build it, with JDK 17 and the Android SDK:

```bash
./gradlew testReleaseUnitTest assembleRelease
```

To sign it with your key, say where it is with `PREX_KEYSTORE_PROPERTIES` (a file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`).
The offline voice model and `cloudflared` do not fit in git: they come with the installer (`app-binarios`).
Your server's address goes in Settings; the app comes with none.
