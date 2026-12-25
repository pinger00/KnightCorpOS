# PrexPilot: workbench

[Castellano](README.md) · English

What goes with PrexPilot's code (`nap-java/`, in its own branch):

- `viajes/`: when the phone is connected by USB, it copies the trip's data and writes a report (`prexpilot-viaje-auto` service).
- `mnn-jni/`: the C++ bridge to MNN, which runs the models on the phone.
- `calibracion/`: a board and a program to calibrate the cameras.
- `puente-sombra/` and `vision-sombra/`: on the PC, they compare what the phone decides with the reference.

The installer also puts the JDK, the Android SDK and the models here. To build: `nap-java/BUILDING.md`.
