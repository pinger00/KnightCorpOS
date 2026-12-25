# PrexPilot: banco de trabajo

Castellano · [English](README.en.md)

Lo que acompaña al código de PrexPilot (`nap-java/`, en su propio repositorio):

- `viajes/`: al conectar el móvil por USB, copia los datos del viaje y hace un informe (servicio `prexpilot-viaje-auto`).
- `mnn-jni/`: el puente en C++ con MNN, que ejecuta los modelos en el móvil.
- `calibracion/`: tablero y programa para calibrar las cámaras.
- `puente-sombra/` y `vision-sombra/`: comparan en el PC lo que decide el móvil con la referencia.

El instalador deja aquí también el JDK, el SDK de Android y los modelos. Para compilar: `nap-java/COMPILAR.md`.
