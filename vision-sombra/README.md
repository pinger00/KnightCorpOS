# Visión original para el puente en sombra

> **English:** keeps the 1,576 original outputs of the 0.11.1 vision model with their timestamps and checks, on the PC, that NAP's native parser reads them bit for bit.
> It is not connected to the phone or to the car. The details below are in Spanish.

Candidato separado de la136 instalada. Conserva las1.576 salidas originales de visión0.11.1 y sus marcas, sin pasar por la envoltura F2 que rellena la metadata con−10. No incorpora inferencia, Android, transporte, servicios NAP ni actuación. No se ha instalado ni conectado al modelo del teléfono.

## Piezas y propiedad

- `java/ai/flow/modeld/PublishedVisionSnapshot.java`: almacén de un único resultado. El dueño activa un contexto y obtiene un token ANTES del trabajo con `begin(frameId,captureNs,observedNs,wideReal,inputGeneration,inputCameraContext)`. Los dos últimos argumentos proceden de la entrada preparada y deben coincidir con el contexto activo: no se heredan silenciosamente del almacén. Al terminar, `record` toma una copia privada y finita; vuelve a validar token, contexto, orden y edad antes de confirmar. La copia/escaneo no mantienen el bloqueo del almacén. Se exige que el trabajador no modifique simultáneamente el array que está copiando.
- La publicación queda fechada con el reloj monotónico al confirmar la copia; no al empezar. Una pausa o activación de contexto invalida tokens y tickets anteriores. La secuencia de exportación sigue aumentando incluso después de una activación nueva.
- `json` solo formatea cuando lo invoca un lector externo. Comprueba vigencia antes y después y rechaza un ticket sustituido o un reloj que retrocede durante la operación. No garantiza lo que ocurra DESPUÉS de devolver bytes: el transporte/consumidor necesitan sus propias comprobaciones de época y edad.
- `activate`, `record`, `latest` y `json` comparten el mismo control de reloj monotónico. Un retroceso invalida el almacén y los tokens; recuperar el reloj o llamar a activate no lo rearma. Hace falta otra instancia y una nueva sesión de productor emparejada por el dueño externo. Los tiempos de observación/captura aportados como datos no se toman como lecturas actuales del reloj.
- `vision_contract.py`: formato estricto y decoder nativo fijado por SHA. Rechaza campos ausentes/desconocidos/duplicados, esquema/checkpoint equivocados, números fuera de rango y declaración de aptitud física. **No es un consumidor vivo**: la sesión emparejada, época vigente, reloj, cadencia y caducidad deben verificarse fuera de este decoder. No poner el decoder directamente detrás de un socket como si resolviera esas condiciones.
- `replay_vision.py`: Java→JSON→Python→parser nativo usando salidas reales guardadas; compara todos los bits float32 y todos los arrays decodificados con la lectura directa según el layout original. Compila Java en un temporal y exige salida de resultados nueva.

El código de red nativo no se importa: solo las definiciones puras seleccionadas por AST. `native-sources.json` fija parser y constantes. El manifiesto/layout externos son entradas explícitas del replay, no módulos importados desde outputs.

## Contrato

Esquema `prex-vision1576-0.11.1-v1`, checkpoint `6a7d09ad-bcc9-43bc-916d-29287e60cee2/200`. Identidad: sesión, época de exportación, generación, contexto de cámara, secuencia, frame y timestamp de captura. Tiempos de observación/inicio/fin/publicación son `java_nanoTime`; `capture_ns` declara una fuente distinta y no se usa como edad local. `wide_input` distingue cámara real de entrada sintética. Exportar ángulos de gran angular no demuestra que correspondan a una cámara física real.

El transporte debe incorporar también el manifiesto de versión de app/geométría y salud; este candidato todavía no lo completa. No sustituir datos ausentes con ceros ni interpretar probabilidades de meta como pedales medidos, activación o seguridad. No crea `modelV2`, `cameraOdometry`, estado de maniobra o FCW. Estos últimos requieren contexto y, según el campo, historia/cadencia.

`capture_clock_verified=false` y `control_ready=false` son obligatorios. No hay cambio de frecuencia de modelo ni envío/copia de imágenes.

## Integración posterior, todavía pendiente

1. Coordinar fuente base y reservar la app/teléfono antes de editar o instalar. La136 y la rama de limpieza siguen separadas de esta carpeta.
2. Crear token con el contexto de la entrada preparada antes de inferencia. Copiar el `v11Out` original de una ejecución satisfactoria antes de reutilizarlo. Vincular pausa, cambio de óptica/calibración, recreación del modelo y generación a invalidación del almacén; una ejecución antigua no puede adoptar una generación nueva al acabar.
3. El código actual puede reiniciar la generación DESPUÉS de inferencia al ejecutar `CaptureClock.accept`. Resolver explícitamente ese borde al integrar: invalidar trabajo/token anterior, conservar el reinicio original y esperar otra entrada del contexto correcto. No desplazar el reset para acomodar la exportación ni inventar un emparejamiento con una política distinta.
4. Hacer el formato/transporte fuera del hilo del modelo; medir cuánto cuesta la copia y el formato EN EL TELÉFONO, con protección térmica. Esta implementación standalone no aporta esa medida ni prueba menos calor.
5. Integrar validación de sesión/época, relojes y salud para ambos flujos; política y odometría conservan sus identidades independientes. Completar estimadores/reset reconocido/avisos/vigilancia. No esperar al siguiente dibujo para publicar política.

## Pruebas PC

Usar el JDK existente en `../jdk-11.0.32.1+1` y Python/Numpy existente en `../deps/nap-openpilot/.venv`.

    ../jdk-11.0.32.1+1/bin/javac -d /tmp/vision-test-classes \
      java/ai/flow/modeld/PublishedVisionSnapshot.java \
      tests/VisionSnapshotTest.java tests/VisionRoundTrip.java
    ../jdk-11.0.32.1+1/bin/java -cp /tmp/vision-test-classes VisionSnapshotTest
    ../deps/nap-openpilot/.venv/bin/python -m unittest discover -s tests -v

La suite Java tiene62comprobaciones de propiedad de arrays, orden, tiempos/edad, caducidad durante copia/formato, tokens de otra instancia, pausa, contexto y reloj. Incluye contexto de entrada nuevo SIN activate y retroceso en latest/record/json sin autorrearme; escenarios independientes no hacen retroceder el reloj de una instancia viva para preparar otra fixture. Python tiene10pruebas de contrato, precisión float32, unidades, metadata original y procedencia nativa. No son pruebas de conducción.

    ../deps/nap-openpilot/.venv/bin/python replay_vision.py \
      --manifest /ruta/vision-heads-reales.json \
      --layout /ruta/modern-output-slices.json \
      --java-home ../jdk-11.0.32.1+1 \
      --output /ruta/resultado-nuevo.json

En el replay solo valores raw, timestamp y época del fichero son originales. FrameID, sesión, contexto/mode y tiempos de etapas Java son fixtures declaradas. Una igualdad de bits no acredita tiempo de captura, calibración, calidad de trayectoria ni temperatura. El tamaño JSON medido incluye esas fixtures; no es el tráfico total del transporte definitivo.
