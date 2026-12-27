# KnightCorp Móvil

*[English below](#english)*

El asistente de Knight OS (PREX, KITT y KARR) **sin ordenador en casa**: el móvil hace de servidor y la inteligencia está en la nube.

**Beta 0.10.** Oído, cerebro y voz están probados en un móvil real con Groq, OpenAI y ElevenLabs. La pantalla del Tesla, el OBD, las órdenes al coche, Inworld y Grok están sin probar en esta versión.

- **Descargar:** [KnightCorp-Movil-0.10.apk](https://github.com/pinger00/KnightCorpOS/releases/download/movil-0.10/KnightCorp-Movil-0.10.apk) (113 MB). Android 8 o posterior, ARM de 64 bits.
- **Para empezar** basta una clave de Groq, que es gratis con un tope de uso. En los ajustes, cada sección tiene un «?» con los pasos y los enlaces.
- Se instala al lado de KnightCorp OS, sin tocarla.

## Dónde está cada pieza

| Pieza | Puede ir en |
|---|---|
| Oído y cerebro | Groq, OpenAI, Grok o tu PC con Knight OS |
| Voz | la incluida (sin internet), OpenAI, Inworld, ElevenLabs o tu PC |
| Datos del coche | Tessie, OBD y PrexPilot (de PrexPilot solo lee, no le da órdenes) |

Cada proveedor recibe lo que le toca de la conversación. Nosotros no recibimos nada. Las claves se guardan cifradas en el móvil.

## Compilar

Con JDK 17 y el SDK de Android (plataforma 35), en Linux o macOS:

```bash
git clone --depth 1 -b solo-movil https://github.com/pinger00/KnightCorpOS.git solo-movil
cd solo-movil/app
herramientas/piezas.sh
export JAVA_HOME=/ruta/al/jdk-17 ANDROID_HOME=/ruta/al/sdk
./gradlew testDebugUnitTest assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/`. Para la versión final, `assembleRelease` con tu firma en `PREX_KEYSTORE_PROPERTIES`.

## Para portarlo a otro sistema

La pantalla es una página web (`server/app`) y no sabe quién la sirve. La app lleva dentro un servidor pequeño en `127.0.0.1` que contesta a sus rutas `/api/…`. Portarlo es rehacer ese servidor; la página se queda igual.

Todo está en `app/app/src/main/java/com/castla/mirror/movil/`:

| Fichero | Qué hace |
|---|---|
| `MiniPrex.kt` | El servidor interno: sesión y rutas. **Empieza por aquí** |
| `Plantilla.kt` | Rellena las variables de la página |
| `Nube.kt` | Groq, OpenAI, Grok y ElevenLabs |
| `VozOpenAI.kt`, `VozInworld.kt`, `VozIncluida.kt`, `VozAndroid.kt` | Las voces. La incluida usa Piper con sherpa-onnx |
| `Personalidad.kt`, `assets/movil/personalidad.json` | Quién es cada uno, y su historia |
| `Tessie.kt`, `Ordenes.kt`, `Mandos.kt` | Datos del coche y órdenes, con sus reglas |
| `MovilSettings.kt`, `AjustesMovil.kt`, `Guia.kt` | Ajustes, claves y guías |
| `Pc.kt` | El Knight OS de casa, si lo hay |

`MiniPrexTest.kt` prueba el servidor entero contra una nube simulada: sirve de especificación de cada ruta.

Lo propio de Android es enviar la imagen al Tesla, el OBD por Bluetooth y el almacén de claves.

Parte de [Castla](https://castla.app), de Suprhimp (Apache 2.0): ver `app/LICENSE` y `app/NOTICE`.

## English

The Knight OS assistant (PREX, KITT and KARR) **without a computer at home**: the phone is the server and the intelligence is in the cloud.

**Beta 0.10.** Hearing, brain and voice are tested on a real phone with Groq, OpenAI and ElevenLabs. The Tesla screen, OBD, car commands, Inworld and Grok are untested in this version.

- **Download:** [KnightCorp-Movil-0.10.apk](https://github.com/pinger00/KnightCorpOS/releases/download/movil-0.10/KnightCorp-Movil-0.10.apk) (113 MB). Android 8 or later, 64-bit ARM.
- **To start** you only need a Groq key, free up to a usage cap. Every settings section has a «?» with steps and links.
- **To build it**, follow the commands above, on Linux or macOS.
- **To port it:** the screen is a web page (`server/app`) that does not know who serves it. The app runs a small server on `127.0.0.1` that answers its `/api/…` routes. Rebuild that server and keep the page. Start with `MiniPrex.kt`; `MiniPrexTest.kt` tests it all against a simulated cloud and works as the specification of each route. Sending the picture to the Tesla, Bluetooth OBD and the key store are Android-specific.
