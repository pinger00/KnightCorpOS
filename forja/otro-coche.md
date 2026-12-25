# Añadir otro vehículo

Para la IA que trabaja en la Forja. Hay dos trabajos distintos; pregunta cuál quiere la persona y no los mezcles.

## 1. Que el asistente lea los datos de otro coche

Velocidad, batería, marcha, temperaturas… en el salpicadero. Solo se escucha: nunca se envía nada al coche.
Lo propio de cada coche está en dos sitios, con la misma clave (por ejemplo `tesla-model-3`):

1. `app/`: un fichero nuevo junto a `CarModel.kt` (`app/src/main/java/com/castla/mirror/prex/`), con un `CarModel` (qué mensajes se
   escuchan) y sus `CarDecoder` (cómo se convierten en datos). Se añade a `CarModels.ALL`. Con dos o más coches, los ajustes de la app
   enseñan sola la lista para elegir.
2. `server/`: el mismo decodificador en Python, en `MODELOS` de `app/prex_salpicadero_fuentes.py`. Sin él, el servidor trataría sus
   mensajes como los del Tesla de serie.

Usa los nombres y unidades que ya existen (`speedShown` en km/h, `batt` en %, `packV`, `gear`…): míralos en `Traccion` y `Chasis`. Lo que
un coche no da, se deja sin poner; el salpicadero ya lo admite. No inventes un valor ni lo rellenes con cero.

De dónde sale cada mensaje, por este orden:
- Una grabación del coche de la persona. Pídesela y que la deje en `grabaciones/`, junto a las copias del código. Es lo único que demuestra algo.
- Si es un Model S o X anterior al rediseño de 2021, `/forja/programa/coches/tesla.json`: qué mensajes lleva cada versión, según Tinkla y comma.ai, y
  cuáles usa el salpicadero. Casi todos coinciden con el Model S de serie, así que lo normal es no tener que cambiar nada: primero comprueba con una
  grabación. Lo que cambia en el Raven está en `coches/tesla-raven.dbc`.
- Las tablas de `prexpilot/opendbc/`, que traen muchas marcas. Sirven de pista: el mismo mensaje cambia entre años y versiones.

Pruebas: un fichero de prueba por decodificador, en Kotlin (como `CarModelTest.kt`) y en Python (como `tests/test_salpicadero_fuentes.py`), con mensajes
reales y el valor que marcaba el coche. Sin grabación, di que el coche está **sin comprobar** y escríbelo en `years`.

En coches que no son Tesla, Tessie no funciona: Guardián y las órdenes al coche se quedan sin datos. La conversación, la memoria, la ruta y la música, sí van.

## 2. Que PrexPilot conduzca otro coche

**Peligro de muerte.** Un error mueve el volante, no lo suelta o anula una protección. Díselo a la persona antes de empezar, con estas palabras o más
claras: es investigación y desarrollo, no apto para carretera abierta, solo en circuito cerrado, con las manos en el volante y bajo su responsabilidad.
Si aun así quiere, ayúdale bien:

- Mejor en ficheros nuevos que cambiando los del Model S, que están probados. Si hay que cambiar esos, dilo y explica por qué.
- Nunca copies de un coche a otro la fuerza, los giros ni los tiempos. Cada límite, con su fuente; si no la hay, el valor más prudente y dicho.
- La panda necesita su propio programa de seguridad para ese modelo: qué mensajes deja pasar, con qué límites y cuándo corta. Mira los de
  `prexpilot/panda/board/safety/` y sus pruebas en `prexpilot/panda/tests/safety/`. Escribe las pruebas antes que el código.
- Tiene que soltar siempre: con la palanca, con más fuerza del conductor, si falta un mensaje, si falla el móvil y si se desconecta un cable.
- Orden de las pruebas: simulador; panda en la mesa, sin coche; coche parado y levantado; circuito cerrado y vacío, despacio. No saltes ninguna.
- Si openpilot ya admite ese coche (Model 3 y Model Y, y muchas marcas), dilo: es mejor camino que empezar de cero.
- Los Model S con Autopilot tuvieron su propio código en openpilot hasta la versión 0.9.7, y los S y X con Autopilot 1 y 2 en Tinkla. Su dirección se maneja de
  otra manera que la del Model S sin Autopilot: parte de ese código, no del nuestro.

## Al terminar

Di qué está comprobado con datos del coche y qué es una suposición. Añade el coche a la tabla de compatibilidad de los tres `README` y del manual del `instalador/`.
