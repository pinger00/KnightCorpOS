# Par temporal experimental 

Candidato aislado, desactivado por defecto. No autoriza conducción, conexión al vehículo ni transmisión.

## Problema

FrameCadence limita antes de preparar. A sensor ~19,8 Hz y red limitada a12 Hz,
el historial de imágenes preparadas pierde fotogramas que necesita el par de
200 ms. La tolerancia antigua75 ms admite entonces pares de151 ms. La red
recibe una base temporal distinta de la esperada; no se arregla multiplicando
la velocidad de salida porque las características internas también cambian.

## Candidato

Desactivado por defecto. Solo para un futuro banco reservado con **una cámara
física y dos recortes**, mediante `par-temporal-200ms-prueba` en la carpeta de
opciones `/sdcard/flowpilot`. Se lee al arrancar el proceso; este cambio no crea
esa opción en ningún teléfono. Su presencia no fuerza12 Hz: se conserva la
admisión térmica/configurada existente.

1. Busca un par preparado dentro de200±25 ms, de la misma cámara/época/matrices.
2. Si falta, toma una lectura protegida de la imagen RAW anterior del anillo
   existente. Prepara ambos recortes con las matrices actuales, una sola vez,
   y suelta esa lectura antes de preparar la imagen actual.
3. Prepara la actual y empaqueta ambas; reutiliza ese historial en siguientes
   inferencias. Nunca interpola píxeles, escala salidas ni sustituye el par
   ausente por uno de150/250 ms o una imagen negra.
4. Si no hay pasado admisible, no ejecuta visión con esa entrada. La caducidad
   normal del plan sigue aplicándose; el candidato no extiende su vigencia.

El lector conserva propiedad del anillo original aunque cambie el global.
Una secuencia de publicación, independiente del reloj/ID de cámara, impide
seleccionar una publicación futura o reutilizar imágenes de antes de un reset
con marcas de tiempo coincidentes. Los cambios de época/fuente/reloj vacían el
historial y fijan un comienzo nuevo. Un cambio de matriz vacía las preparadas,
pero permite volver a preparar RAW del mismo contexto con la nueva geometría.

No está resuelto el protocolo para **gran angular física**. Si se activa esta
opción experimental con esa entrada, se descarta la entrada y se registra
`unsupported`; no se vuelve silenciosamente al algoritmo antiguo. Tampoco se
soporta aquí una entrada sin lectura protegida o sin reloj de captura.

## Coste y límites

- Caché acotada a16 parejas de recortes y600 ms; reciclaje con dueño explícito.
  Puede consumir más memoria que el historial antiguo. No es una optimización
  térmica demostrada.
- A20 capturas y12 inferencias por segundo, el banco de cadencia estable necesita
  aproximadamente20 preparaciones de ambos recortes por segundo. Se ahorra red
  respecto a20 inferencias, pero se prepara más que en el modo antiguo de12.
- Las dos grabaciones densas tienen huecos. La admisión estricta pierde algunas
  entradas antes admitidas con intervalo incorrecto. No se garantiza12 FPS.
- No se cambian límites térmicos, modelos, calibrador, estado de control o CAN.
- `frames.jsonl` añade `narrow_previous_ns`, `wide_previous_ns` y
  `temporal_support`, también para el modo antiguo. `-1` significa desconocido/
  imagen cero. Son las identidades elegidas para empaquetar, no el fotograma
  preparado inmediatamente anterior. No se guardan por separado los píxeles
  RAW recuperados: el volcado puede no contener todo el pasado necesario para
  repetir esa nueva inferencia. Su identificación temporal sí queda registrada.
- Los contadores `PREX_TEMPORAL_SUPPORT` son acumulados del proceso: recuperadas,
  reutilizadas, ausentes, no soportadas y tiempo adicional de preparación.
  `PREX_TEMPORAL_WAIT` identifica la causa aun cuando no se pueda ejecutar
  ninguna inferencia; se limita a un mensaje cada5 s.

## Validación de PC

`sh evals/temporal-pairing/run.sh` usa las clases reales, buffers directos y locks:
propiedad ante escritor concurrente, cambio del anillo global, relojes solapados,
publicaciones futuras, límites de caché, reciclaje, matrices/épocas y cadencia12.
Comprueba también el volcado real de caja negra al dar la vuelta al anillo y
la compatibilidad de la sobrecarga antigua (campos desconocidos).
