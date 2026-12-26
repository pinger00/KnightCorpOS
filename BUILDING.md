# Building and installing PrexPilot

[Castellano](COMPILAR.md) · English

**The easy way:** the built app is on the [downloads page](https://github.com/pinger00/KnightCorpOS/releases/tag/v1.0). The installer, with the PrexPilot module, also sets all of this up for you.

## By hand, on Linux

You need:

- **JDK 11** to build. To sign, JDK 17 as well.
- **Android SDK**: platform 31, build-tools 29.0.2 and 30.0.3, and NDK 21.1.6352462.
- `git`, `curl` and `python3`.

```bash
git clone --depth 1 -b prexpilot https://github.com/pinger00/KnightCorpOS.git prexpilot
cd prexpilot
herramientas/piezas.sh
export JAVA_HOME=/path/to/jdk-11 ANDROID_HOME=/path/to/sdk
RED=1 herramientas/compilar.sh
```

- `piezas.sh` downloads the libraries that do not fit in git (671 MB) and checks their fingerprint.
- `RED=1` is only needed the first time, so that gradle can download its own dependencies.
- The result is left in `salida/`.

## Signing it

Android will not install an unsigned app. Create your key once and keep it: without it you cannot update the app you install.

```bash
/path/to/jdk-17/bin/keytool -genkeypair -keystore my-key.jks -alias prexpilot -keyalg RSA -keysize 3072 -validity 10000
/path/to/sdk/build-tools/30.0.3/apksigner sign --ks my-key.jks --out PrexPilot.apk salida/PrexPilot-*-sin-firmar.apk
adb install -r PrexPilot.apk
```

An app signed with your key cannot update the one from the downloads page: uninstall that one first.

## Tests

`evals/todas.sh` runs the tests without a car or a phone. It needs the tools folder the installer sets up; the NAP suite also uses recorded trips that are not published.

## Rules

- One change, one commit. Build from the commit.
- No layers or gradle scripts that replace files.
