# Compilar e instalar PrexPilot

Castellano · [English](BUILDING.md)

Este repositorio es la **fuente única** de la app.

## Requisitos (fuera de git)

Todo vive en `~/Documents/KnightOS/prexpilot-build/`:
- JDK 11, para compilar, y JDK 17, para `apksigner`.
- SDK de Android con build-tools 30.0.3.
- `gradle-home/`, la caché de gradle, porque se compila sin conexión.
- `flowpilot/gradlew`.
- `prexpilot.keystore`, el almacén de claves para firmar.

La contraseña de firma está en `~/.config/prexpilot/firma.pass` (permisos 600, nunca en git).

Los binarios grandes (modelos y librerías de más de 2 MB) no están en git. Están en `BINARIOS.sha256` con su huella.

## Compilar

```
herramientas/compilar.sh
```

Solo compila si no hay cambios sin commit. Genera `salida/PrexPilot-<commit>.apk` y muestra su sha256.

## Instalar en el P30

1. `adb install -r salida/PrexPilot-<commit>.apk`.
2. Comprobar que el sha256 de `pm path` coincide.

## Reglas

- Un cambio, un commit. Se compila desde el commit.
- No se vuelven a usar capas ni scripts de gradle que sustituyan archivos.
