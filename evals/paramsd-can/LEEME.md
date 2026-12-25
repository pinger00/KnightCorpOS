# paramsd con el giro del coche (2.15)

NAP (openpilot) no lee el giro del coche: su DBC preap solo saca driverBrakeStatus de 0x20A y paramsd usa el giróscopo del
dispositivo. En el Model S la misma trama 0x20A lleva ESP_yawRate (DBC de BogGyver), a 50 Hz, en el bus 0 que ya grabamos.

ParamsdReplay.java reproduce NapParams con el CAN grabado (volante, velocidad y giro del coche) y contra_gps.py mide el error
del desvío frente al que pide el GPS en rectas >50 km/h (media de 9 ventanas). Mediana |error|, rápido / medio:

| Viaje | móvil (lo que pasó) | coche, cero rápido 2,5 s | coche, cero lento (2.15) |
|---|---|---|---|
| A | 0,44 / 0,22 | 0,43 / 0,18 | 0,40 / 0,13 |
| B | **1,52 / 1,63** | 0,16 / 0,17 | 0,18 / 0,08 |
| C | 0,68 / 0,36 | 0,28 / 0,27 | 0,30 / 0,19 |
| D | 0,23 / 0,31 | 0,26 / 0,33 | 0,21 / 0,31 |

El rápido (el que aplica NAP) sigue moviéndose ±0,2–0,4°: es la carretera (peralte, viento), no el sensor. Lo que se gana es
que ya no se dispara cuando Android recalibra el giróscopo del móvil (viajes B y C).
Uso: ParamsdReplay can.csv [desvío inicial]; ALFA = aprendizaje del cero parado; CADA_S = csv por segundo para contra_gps.py.

## Con qué desvío empieza el viaje (2.16, opción A)
Reproducido cada viaje arrancando en +0,12 / +0,51 / +0,89. El rápido (el que aplica NAP) olvida el +0,89 (|dif| < 0,1°) a los
11–114 s de empezar a moverse (0,1–0,7 km), casi siempre antes de pasar de 50 km/h: en rectas >50 km/h el error es el mismo.
El medio (el que se guarda) tarda 5–38 min. A partir de 2.16 cada viaje empieza en la referencia (calibra o +0,12).

## En centímetros con cada modelo (centimetros.py → centimetros.txt)
Error del desvío rápido frente al GPS en cada recta >50 km/h, pasado a desplazamiento estable con la ganancia de cada modelo
por velocidad. Solo cuenta lo que se debe al desvío del volante (no curvas, ni cómo traza el modelo). Mediana (p90):
móvil antes → coche 2.16: viaje C 71 (174) → 18 (79) cm con 0.11.1, 42 → 10 con Scarab; B 67 → 8 / 38 → 4;
A 27 → 26 / 15 → 15; D 10 → 9 / 6 → 5.

Con Scarab conduciendo a 55–60 km/h: móvil 14/17/7 cm → coche 2.16 7/2/7 cm.

## English summary

The steering offset is worked out from the car's own yaw rate (`ESP_yawRate`, CAN frame 0x20A) instead of the phone's gyroscope. `ParamsdReplay.java` replays
recorded trips and `contra_gps.py` compares the result with the offset the GPS asks for on straights above 50 km/h. In the table (median error in degrees, fast /
medium estimate), the first column is the phone and the last one is what is used now: the big errors when Android recalibrates the gyroscope (trips B and C)
disappear. Each trip starts from the calibrated reference. In centimetres, trip C goes from 71 to 18 with 0.11.1 and from 42 to 10 with Scarab.
