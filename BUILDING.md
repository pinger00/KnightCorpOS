# Building and installing PrexPilot

[Castellano](COMPILAR.md) · English

This repository is the app's **only source**.

## What you need (outside git)

Everything lives in `~/Documents/KnightOS/prexpilot-build/`; the installer can put it there:

- JDK 11, to build, and JDK 17, for `apksigner`.
- The Android SDK with build-tools 30.0.3.
- `gradle-home/`, gradle's cache, because it builds offline.
- `flowpilot/gradlew`.
- `prexpilot.keystore`, the keystore you sign with.

The signing password goes in `~/.config/prexpilot/firma.pass` (permissions 600, never in git).

The large binaries (models and libraries over 2 MB) are not in git. They are listed in `BINARIOS.sha256` with their fingerprints.

## Building

```
herramientas/compilar.sh
```

It only builds if there are no uncommitted changes. It creates `salida/PrexPilot-<commit>.apk` and prints its sha256.

## Installing it on the car's phone

1. `adb install -r salida/PrexPilot-<commit>.apk`.
2. Check that the sha256 of the file given by `pm path` matches.

## Rules

- One change, one commit. Build from the commit.
- No layers or gradle scripts that replace files.
