# Compilar la app · Building the app

La app ya compilada está en la [página de descargas](https://github.com/pinger00/KnightCorpOS/releases/tag/v1.0). Para compilarla tú, con JDK 17 y el SDK de Android (plataforma 35):

The built app is on the [downloads page](https://github.com/pinger00/KnightCorpOS/releases/tag/v1.0). To build it yourself, with JDK 17 and the Android SDK (platform 35):

```bash
mkdir knightcorp && cd knightcorp
git clone --depth 1 -b knightos-app https://github.com/pinger00/KnightCorpOS.git app
cd app
herramientas/piezas.sh
export JAVA_HOME=/ruta/al/jdk-17 ANDROID_HOME=/ruta/al/sdk
./gradlew testReleaseUnitTest assembleRelease
```

`piezas.sh` trae la voz sin conexión, el túnel y, en `../server`, las pantallas del voicebox. Sin ellas la compilación se para y dice qué falta.

`piezas.sh` fetches the offline voice, the tunnel and, in `../server`, the voicebox screens. Without them the build stops and says what is missing.

Android no instala una app sin firmar: con `PREX_KEYSTORE_PROPERTIES` se indica tu llave (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). / Android will not install an unsigned app: point `PREX_KEYSTORE_PROPERTIES` at your key.
