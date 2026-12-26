# Compilar e instalar PrexPilot

Castellano · [English](BUILDING.md)

**Lo fácil:** la app ya compilada está en la [página de descargas](https://github.com/pinger00/KnightCorpOS/releases/tag/v1.0). Y el instalador, con el módulo de PrexPilot, prepara todo esto solo.

## A mano, en Linux

Hace falta:

- **JDK 11** para compilar. Para firmar, además, el JDK 17.
- **SDK de Android**: plataforma 31, build-tools 29.0.2 y 30.0.3, y NDK 21.1.6352462.
- `git`, `curl` y `python3`.

```bash
git clone --depth 1 -b prexpilot https://github.com/pinger00/KnightCorpOS.git prexpilot
cd prexpilot
herramientas/piezas.sh
export JAVA_HOME=/ruta/al/jdk-11 ANDROID_HOME=/ruta/al/sdk
RED=1 herramientas/compilar.sh
```

- `piezas.sh` baja las librerías que no caben en git (671 MB) y comprueba su huella.
- `RED=1` solo hace falta la primera vez, para que gradle baje lo suyo.
- El resultado queda en `salida/`.

## Firmarla

Android no instala una app sin firmar. Crea tu llave una vez y guárdala: sin ella no podrás actualizar la app que instales.

```bash
/ruta/al/jdk-17/bin/keytool -genkeypair -keystore mi-llave.jks -alias prexpilot -keyalg RSA -keysize 3072 -validity 10000
/ruta/al/sdk/build-tools/30.0.3/apksigner sign --ks mi-llave.jks --out PrexPilot.apk salida/PrexPilot-*-sin-firmar.apk
adb install -r PrexPilot.apk
```

Una app firmada con tu llave no actualiza la de la página de descargas: hay que desinstalar esa antes.

## Pruebas

`evals/todas.sh` pasa las pruebas sin coche ni móvil. Necesita la carpeta de herramientas que prepara el instalador; la batería de NAP usa además viajes grabados que no se publican.

## Reglas

- Un cambio, un commit. Se compila desde el commit.
- No se vuelven a usar capas ni scripts de gradle que sustituyan archivos.
