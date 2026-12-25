# Crucero adaptativo rápido (2.18)

Modo rápido (Opciones «1 · …rápido», fichero
/sdcard/flowpilot/crucero-rapido): la ley planea la bajada con 0,2 m/s² en vez de 0,4 (empieza el doble de lejos) y los
toques para bajar van a 2/s desde el primero (sin esperar 10 toques con efecto). Toque = ±1 km/h (suave).

Toque profundo descartado (prexpilot-build/evals/crucero-toque-profundo): suave aislado = −1 en 38 de 40; profundo
mantenido ≈ 2 km/h/s (igual que 2 toques/s); profundo corto aislado: solo 4 casos (−5, +6, +6 y uno −6 al subir).

SimCamion (NapCrucero real; coche sigue a la fijada con la retención medida, 0,5 m/s² a 90+). Distancia mínima:
110→85 desde 250 m: normal 29 m, rápido 48 m · 120→85: 24 / 48 · 120→90 visto a 120 m: 21 / 49 · 100→80: 31 / 43.
Hueco buscado ~50 m. Sin «frena tú» en ninguno. Prueba automática: SimCamion test (run.sh).

## Revisado con las grabaciones
- La cámara ve al de delante hasta ~100–108 m (coches nuevos aparecen a 70 m de mediana, máx 107).
- Con la fijada por debajo, el coche decelera 0,35–0,65 m/s² (mediana ~0,5) a cualquier velocidad (decel.py → decel.txt,
  sin freno ni pie). Por debajo de 70 casi todo lo grabado es cuesta abajo. La tabla de retención
  (soltar el pedal sin crucero) NO vale para el crucero.
- SimCamion repetido con esto (cámara 100 m, 0,5 m/s²), distancia mínima normal / rápido:
  110→85: 28 / 49 m · 100→80: 30 / 44 · 90→80: 44 / 45 · 120→90: 1 m (choque) / 29 m · 120→85: choque / 4 m (frena el conductor).
  Con cámara a 70 m: 110→85 rápido 20 m; 120→85 y 120→90 no llegan en ningún modo.
- Regla práctica: hasta ~25–30 km/h más rápido que el camión, el rápido baja solo; con más diferencia, reduce parte
  y suena «frena tú». Física: perder Δv a 0,5 m/s² necesita Δv²/1 m (35 km/h → 95 m) + hueco 50 m.

## English summary

Fast mode of the adaptive cruise: it plans the slowdown at 0.2 m/s² instead of 0.4, so it starts twice as far away, and presses the cruise stalk twice a second
from the first press. In the simulator (`SimCamion`), coming up behind a slower lorry, the smallest gap goes from 28 to 49 m (110→85 km/h) and from 30 to 44 m
(100→80). Recordings show that the camera sees the car ahead up to about 100 m and that the car slows at about 0.5 m/s² on cruise. Rule of thumb: up to
25–30 km/h faster than the vehicle ahead, it slows down on its own; with a bigger difference **you have to brake**.
