# Consumidor del puente en sombra

> **English:** takes one complete plan from the phone and works out the action with NAP's native functions, on the PC and only for comparison. It is not meant for
> driving: every event it produces has `valid=false` and every action `control_ready=false`. The details below are in Spanish.

Recibe una política completa del P30 y calcula la acción con las funciones nativas de NAP, sin esperar al siguiente ciclo de visión ni a la pantalla. Es una pieza del puente: **no es el transporte definitivo ni una integración completa para conducir**. Todo Event producido tiene valid=false y toda acción control_ready=false.

Este directorio es la fuente versionada. No hace falta nada más para importar estos módulos ni ejecutar sus pruebas.

## Comportamiento

- Un solo resultado pendiente; no acumula una cola de planes antiguos.
- Una acción ya calculada sigue disponible, con su edad real, mientras la nueva espera dentro de la incertidumbre de reloj. Si la anterior caduca, devuelve ausencia de acción.
- Una renovación del emparejamiento de relojes se valida bajo el mismo bloqueo que el consumo. Exige sesión correcta, vigencia, incertidumbre acotada y coherencia con el intervalo anterior todavía válido.
- Además, todas las renovaciones deben ser compatibles con el emparejamiento inicial y un presupuesto acumulado de deriva. El mero solapamiento entre pares sucesivos permite desplazar la referencia indefinidamente. El cálculo usa enteros, incluso con offsets próximos a int64.
- Una sincronización caducada, un reloj que retrocede, un cambio de origen/contexto o datos inválidos cierran el consumidor. Una renovación no lo rearma.
- Entrada y renovación no esperan a que termine el cálculo nativo. Antes de publicar su resultado se vuelve a comprobar su vigencia y que no haya sido sustituido.
- Las relecturas actualizan checked_ns y edad. Conservan identidad, observación, publicación y consumed_ns originales, sin volver a aplicar el suavizado.
- conversion_clock conserva el emparejamiento usado al confirmar la primera conversión; checked_clock y clock_revision describen la lectura actual. No tomar el emparejamiento global después del cálculo para reconstruir aquella primera medida.
- Velocidad reciente y contexto de acción válido se exigen también para acciones de caché. received_ns debe ser la recepción original del dato de velocidad, no la hora de consulta.
- La conversión carga solo las funciones nativas seleccionadas mediante AST. native-sources.json fija sus fuentes directas y esquemas; un cambio exige revisión explícita de los pines.

Los límites locales500ms, de reloj10ms y de deriva200ppm por defecto siguen siendo experimentales, no garantías medidas de los dispositivos. max_clock_drift_ppm permite un entero0..1000;0 conserva el intervalo inicial sin expansión por deriva. La edad óptica, el contexto completo de maniobra/pose/salud, el protocolo de reset reconocido y el transporte final siguen fuera de esta pieza. El Event parcial de pruebas no sustituye a modelV2 completo ni habilita un controlador.

## Pruebas

Desde este directorio, usando el entorno existente de NAP:

    ../deps/nap-openpilot/.venv/bin/python -m unittest discover -s tests -v

57 pruebas: contrato/conversión original, conservación de caché, actualización de reloj entre hilos, caducidad durante cálculo, rechazo de renovaciones contradictorias/caducadas, deriva acumulada, preservación del primer motivo de cierre, procedencia de tiempos, contexto inválido en caché y modificación de fuentes nativas. Incluye rechazo de ancla retrospectiva, emparejamiento/reloj inválidos al construir y regresión entre construcción y primer paquete. No suman repeticiones de las mismas pruebas.

## Reproducir una grabación

    ../deps/nap-openpilot/.venv/bin/python replay_recording.py \
      --wire /ruta/wire.jsonl \
      --host /ruta/host-resultados.json \
      --output /ruta/nuevo-resultado.json

La salida debe ser nueva. El ensayo utiliza paquetes y pares de relojes reales guardados, pero la agenda de consultas a100Hz es hipotética. Sus resultados no son nuevas mediciones físicas de latencia. Velocidad25m/s y demora lateral son las condiciones explícitas del banco original, no lecturas del vehículo durante la reproducción.

La demora reproduce el campo Float32 steerActuatorDelay=0.1 de CarParams antes de sumarle0.05. Usar un literal Python0.15 da diferencias pequeñas de redondeo; no atribuirlas al puente.

## Renovación del reloj

Usar renew_clock_bounds(nuevos_limites) y comprobar su resultado. La asignación mapping=... del receptor histórico también pasa por el mismo validador; una renovación rechazada por esa vía lanza ValueError. No escribir _mapping directamente.

ClockBounds no sincroniza relojes: el transporte debe aportar límites explícitos, su origen y su periodo de validez. El instante de llegada del paquete no demuestra el instante de captura.

El instante temporal del ancla se mide con el reloj local EN EL CONSTRUCTOR y queda en `clock_anchor_accepted_ns`. La deriva se acumula desde esa lectura, NO desde `valid_from_ns` declarado: un intervalo que diga «válido desde el arranque» no acredita haber sido medido entonces. El constructor exige reloj válido y pairing vigente; no espera al primer paquete para aceptar una referencia vieja. La nueva exigencia hace que construcciones antes de iniciar el reloj de una fixture fallen deliberadamente.
