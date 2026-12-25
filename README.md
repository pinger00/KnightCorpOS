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
