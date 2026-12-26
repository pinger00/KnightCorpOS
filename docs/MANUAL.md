# Knight OS: manual

## Qué es cada pieza

| Pieza | Qué hace | Qué pide |
|---|---|---|
| **KnightCorp Core** | PREX, el asistente de tu coche: conversación, memoria, avisos y Guardián | Linux o Windows 10/11 de 64 bits, 8 GB de memoria |
| **Cerebro local** | la inteligencia de PREX en tu equipo, sin cuotas | gráfica NVIDIA de 6 GB o más |
| **Cerebro en la nube** | PREX piensa por internet, con OpenAI o con Claude, de pago por uso | una de las dos claves |
| **Voz clonada** | las voces de KITT, KARR y PREX | gráfica NVIDIA de 6 GB o más |
| **Modelos de noche** | de madrugada ordenan la memoria y repasan los avisos | gráfica de 12 GB y 32 GB de memoria |
| **Mapas propios** | direcciones, radares, límites y rutas de tu zona | 8 GB de memoria |
| **Oído** | entiende la voz para un PREX que está en otro equipo | mejor con gráfica |
| **PrexPilot** | la ayuda a la conducción, en un móvil dentro del coche | móvil Android de 64 bits (probado en Huawei P30 Pro) |
| **La Forja** | el código y las herramientas para adaptarlo todo a tu coche | saber programar |

Con 12 GB de gráfica caben a la vez el cerebro y la voz.

## Requisitos

### El ordenador

| | Mínimo | Recomendado |
|---|---|---|
| Procesador | 64 bits (x86), 4 hilos | 8 hilos o más |
| Memoria | 8 GB | 16 GB; 32 GB para los modelos de noche |
| Gráfica | ninguna, si piensa y habla por internet (basta la clave de OpenAI; con la de Claude además, tiene memoria). Sin la de OpenAI, contesta por escrito. Con la voz en otro ordenador tuyo y clave de OpenAI, si ese ordenador lleva más de 2 minutos sin responder (o no responde al empezar), habla con OpenAI, que recibe el texto. Para que nunca salga de casa, no pongas esa clave | NVIDIA de 12 GB: cerebro y voz a la vez |
| Sistema | Debian 13 o Ubuntu; Windows 10 (versión 2004) u 11 | Debian 13, el comprobado |

- La gráfica tiene que ser **NVIDIA**, con 6 GB para el cerebro y otros 6 para la voz. Las de AMD e Intel no valen. Puede estar en otro equipo tuyo.
- **Windows:** la virtualización activada en la BIOS (la necesita WSL2) y el controlador normal de NVIDIA.
- **Disco:** sistema 3 GB, asistente 12, cerebro 8, voz 8, oído 6, mapas 6, Forja 14 y modelos de noche 34. Todo junto, unos 90 GB.
- El ordenador tiene que estar **encendido y con internet** mientras conduces: el asistente vive en él.

### El móvil del asistente

- Android 8 o posterior, de 64 bits (ARM), con micrófono y datos móviles. No hay app para iPhone.
- **Tailscale** instalado y activo, con la misma cuenta que el ordenador.
- Para verlo en la pantalla del Tesla: compartir internet desde el móvil (punto de acceso).
- Para WhatsApp: WhatsApp o WhatsApp Business en ese mismo móvil.

### Los datos del coche

Uno de los dos, o ninguno: una cuenta de **Tessie** (de pago), o un lector **OBD ELM327 de Bluetooth** que se empareje en los ajustes de Android.

### PrexPilot

| Pieza | Hace falta |
|---|---|
| Coche | Tesla Model S de 2012 a 2014 **sin Autopilot**, con el control de crucero funcionando |
| Conector OBD | Con los pines 1 y 9. Antes de junio de 2013 no suelen estar: hace falta un cable al conector de diagnóstico, montado por alguien cualificado |
| Panda | Red Panda, la probada. Las White, Grey y Black no están probadas |
| Cableado | El que une la panda con los pines 1 y 9 |
| Móvil aparte | Android 8 o posterior, ARM de 64 bits, con OpenCL, USB OTG, cámara, giroscopio y GPS; 20 GB libres (6 como mínimo). Probado en Huawei P30 Pro |
| Montaje | Soporte fijo en el parabrisas y corriente |
| Dirección | La versión del programa que PrexPilot conoce. El asistente la lee, y si es otra, se para |

Antes de comprar nada, abre **Conocer mi coche**: comprueba tu ordenador, tu móvil, tu panda y tu coche.

## Lista de piezas y dónde comprarlas

Hay muchas piezas parecidas que no sirven: mira la columna de la derecha. **En calidad de Afiliado de Amazon, obtengo ingresos por las compras adscritas que cumplen los requisitos aplicables.**

### Para el asistente

| Pieza | Dónde | En qué fijarse |
|---|---|---|
| Tarjeta gráfica NVIDIA RTX 3060 de **12 GB**, o superior (opcional) | [Amazon: la que usamos](https://link.amazon/B06OsK4oW) | Para que piense y hable en tu ordenador, sin cuotas. Que ponga **12 GB**: también hay una 3060 de 8 GB, y ahí no caben el cerebro y la voz a la vez. Mira antes que quepa en la caja y que la fuente llegue: NVIDIA recomienda 550 W |
| Lector OBD por Bluetooth (opcional) | [Amazon: Nexas NexLink](https://www.amazon.es/s?k=nexas+nexlink+obd2+bluetooth&tag=knightcorpos-21) · [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) | El NexLink es el probado. Solo Model S y X hasta 2021 |
| Cable del conector de diagnóstico del Model S/X a OBD2 | [Amazon](https://www.amazon.es/s?k=tesla+model+s+x+obd2+cable+diagnostico&tag=knightcorpos-21) | El mismo que pide Scan My Tesla. Cambia según el año del coche: díselo al vendedor |

### Para PrexPilot

Si puedes, elige antes un **comma four**: [por qué, y el arnés de cada coche](EMPIEZA-AQUI.md#si-puedes-mejor-un-comma-four).

| Pieza | Dónde | En qué fijarse |
|---|---|---|
| Red Panda | [konik.ai](https://konik.ai/shop/red-panda/) (envía desde la UE) · [comma.ai](https://comma.ai/shop/red-panda) (EE. UU.) | Es la probada. Trae el cable USB-A a USB-A |
| Arnés Tesla Model S PreAP | [konik.ai](https://konik.ai/shop/tesla-preap-harness/) | Solo si tu conector OBD tiene los pines 1 y 9 |
| Cable corto USB-C a USB-C, de unos 50 cm | [konik.ai](https://konik.ai/shop/usb-c-cable/) | Va del arnés a la panda. Elige **Short** |
| **Huawei P30 Pro** de segunda mano o reacondicionado | [Back Market](https://www.backmarket.es/es-es/search?q=huawei%20p30%20pro) · [Amazon](https://www.amazon.es/s?k=huawei+p30+pro+reacondicionado&tag=knightcorpos-21) | El que usamos y tenemos probado. El P30 normal **debería servir**, porque lleva el mismo procesador y una cámara principal muy parecida, pero no lo hemos probado. El Lite no: es mucho más lento |
| Cable largo USB-A a USB-C, de datos, de unos 2 m | [Amazon](https://www.amazon.es/s?k=ugreen+cable+usb+a+usb+c+datos+2m&tag=knightcorpos-21) | Va de la panda, que queda junto al conector OBD, hasta el móvil en el parabrisas. El nuestro es un UGREEN de 2 m. Que ponga **datos**: los de solo carga no sirven |
| Adaptador USB-C con USB-A y entrada de corriente (opcional) | [Amazon: el nuestro](https://link.amazon/B0hGKNjmL) | Une móvil, panda y corriente. Que ponga **OTG** y **carga PD** a la vez. Lee antes el aviso de abajo |
| Cargador de mechero USB-C de 100 W (opcional) | [Amazon: el nuestro, de 6 puertos](https://link.amazon/B0hfOCrUc) | Carga rápido el móvil, pero **solo con la panda desconectada**. Con ella conectada, el coche nos hacía cosas raras: lee el aviso de abajo |
| Soporte de ventosa para el parabrisas | [Amazon: el nuestro, un Coolpow magnético](https://link.amazon/B00zjO9Nc) | Vale cualquiera que quede firme. En uno magnético, un móvil sin MagSafe, como el P30 Pro, necesita un aro o una funda con imán |

### Orden de conexión

```text
Coche (conector OBD) → arnés → cable corto USB-C a USB-C → panda → cable largo USB-A a USB-C → móvil
```

1. **Arnés** al conector OBD del coche, bajo el volante.
2. **Cable corto, USB-C a USB-C:** del arnés al puerto **USB-C** de la panda.
3. **Cable largo, USB-A a USB-C:** del puerto **USB-A** de la panda al móvil.

No los cambies: por el USB-C de la panda llegan los datos del coche, y por el USB-A salen hacia el móvil. El cable USB-A a USB-A que trae la panda es para conectarla al ordenador, no para el coche.

**Dónde poner el móvil.** Horizontal, con la cámara mirando al frente y lo **más centrado posible** en el parabrisas. Nosotros lo tenemos justo a la derecha del retrovisor, bajo su borde inferior: no tapa la vista, y la cámara queda a unos 10 cm del centro. Limpia el cristal, aprieta bien la ventosa y no lo muevas después: si se mueve, hay que volver a calibrar.

> [!WARNING]
> **Cargador y panda a la vez.** En nuestro coche, con el cargador de mechero, el adaptador y la panda conectados, el coche dejó de detectar la llave y bloqueó las ventanillas hasta que desenchufamos. No sabemos seguro la causa. Desde entonces conectamos el móvil **directamente a la panda**. Así el móvil no se carga en marcha: sal con la batería llena y, para cargarlo en el coche, desconecta antes la panda.
>
> En las primeras pruebas deja **una ventanilla abierta** y no te alejes del coche.

**Cuánto cuestan las piezas de konik.ai**, en diciembre de 2026: panda, 59 €; arnés, 69 €; cable corto, desde 10 €. En total, **138 € más el envío**, que depende de tu país. Aparte van el cable largo, el móvil y el soporte. Un Huawei P30 Pro de segunda mano rondaba los 100 €.

## Qué necesitas en el coche

- **Nada:** PREX conversa, recuerda, busca sitios y pone música, pero no sabe nada del coche.
- **Tessie** (servicio de pago): batería, carga, viajes, clima, ubicación y avisos. No hay que instalar nada en el coche.
- **Lector OBD ELM327 por Bluetooth:** datos al instante. Para Model S y X anteriores al rediseño de 2021; comprobado en uno de 2013.
- **Acceso al CAN** (panda, su cableado y preparar la dirección): solo para que PrexPilot conduzca. Es un montaje avanzado y
  depende del modelo de coche. Sin él, PrexPilot enseña lo que ve la cámara, pero no conduce.

Antes de comprar nada para PrexPilot, abre **Conocer mi coche** (más abajo): dice qué tienes y si es compatible.

> **Peligro de muerte.** PrexPilot es para investigar en circuito cerrado, no para carretera abierta. Lee sus límites, más abajo.

## Peligro de muerte: lee esto antes de usar PrexPilot

> [!CAUTION]
> **PELIGRO DE MUERTE.** PrexPilot mueve el volante de un coche de más de dos toneladas. Un fallo puede causar un accidente con heridos o muertos.
>
> **Software de investigación y desarrollo.** No es un producto ni un piloto automático. **No es apto para carretera abierta: solo para circuito cerrado**, sin tráfico ni personas.
>
> **Conduces tú, siempre:** manos en el volante, vista en la carretera y listo para corregir en cualquier momento.
>
> **Puedes recuperar el control en cualquier momento:** gira el volante con fuerza y PrexPilot se suelta. Desde ahí diriges tú.
>
> **Lo usas bajo tu propia responsabilidad**, sin garantía de ningún tipo. Cumplir la ley de donde estés es cosa tuya.

Sus límites:

- **No frena por ti.** Sube o baja la velocidad del control de crucero, pero no pisa el freno ni se para del todo.
- **No ve peligros.** No se detiene ante coches parados, peatones, animales, obstáculos, semáforos ni señales, y no esquiva nada.
- **No mira a los lados.** No sabe si viene alguien: si pones el intermitente y empujas el volante, cambia de carril aunque haya un coche al lado. Mira tú antes, siempre: [cómo se cambia de carril](EMPIEZA-AQUI.md#cambiar-de-carril).
- **Falla en:** curvas cerradas, obras, líneas borradas, sol de frente, lluvia, niebla y noche; con la cámara sucia o el móvil caliente. Puede soltar el volante sin avisar.
- **Pisar el freno no suelta la dirección.** Se suelta girando tú el volante con fuerza, o con la palanca del crucero. Si la fuerza es poca, cede pero sigue activo.
- **No vigila si estás atento.** Solo nota si mueves el volante: sin manos avisa a los 30 y 45 segundos, y a los 60 baja la velocidad.
- **Modificar la dirección puede dejarla inservible o sin asistencia.** El asistente guarda el original y se para si algo no cuadra, pero no hay garantía. Si vuelves a la dirección original, la app le quita antes el volante a PrexPilot.
- **Probado en un solo coche**, un Model S de 2013. Esta versión pública, solo con simuladores.

## Compatibilidad

✅ comprobado · 🟡 debería funcionar, sin comprobar · ❌ no

| Coche | Años | Asistente | Datos por Tessie | Datos por OBD | PrexPilot |
|---|---|:-:|:-:|:-:|:-:|
| Tesla Model S sin Autopilot | 2013 | ✅ | ✅ | ✅ | ✅ ¹ |
| Tesla Model S sin Autopilot | 2012 y 2014 | 🟡 | 🟡 | 🟡 | 🟡 |
| Tesla Model S con Autopilot | de finales de 2014 a 2021 | 🟡 | 🟡 | 🟡 | ❌ |
| Tesla Model X | de 2015 a 2021 | 🟡 | 🟡 | 🟡 | ❌ |
| Tesla Model S y X rediseñados | desde 2021 | 🟡 | 🟡 | ❌ | ❌ |
| Tesla Model 3, Model Y y Cybertruck | todos | 🟡 | 🟡 | ❌ | ❌ |
| Otras marcas | todos | 🟡 | ❌ | ❌ | ❌ |

- El Autopilot empezó a montarse a finales de 2014. Un Model S de ese año solo vale para PrexPilot si no lo lleva: «Conocer mi coche» lo comprueba.
- ¹ PrexPilot se ha probado con un solo Model S de 2013. Esta versión pública, solo con simuladores.
- En otras marcas funcionan la conversación, la memoria, la ruta y la música; los datos del coche hay que añadirlos.

| Pieza | Versión | Funciona en |
|---|---|---|
| Knight OS | 1.0 | Debian 13 (comprobado) y Ubuntu; Windows 10 desde la 2004 y Windows 11, de 64 bits |
| KnightCorp OS (app) | 1.0.25 | Android 8 o posterior |
| PrexPilot (app) | 2.32.5 | Android 8 o posterior, de 64 bits; comprobado en un Huawei P30 Pro con Android 10 |

### Señales de los Tesla antiguos

El panel de la pantalla (salpicadero) usa 17 mensajes del coche. Comparados con los que publicaron [Tinkla](https://github.com/BogGyver/openpilot) y [comma.ai](https://github.com/commaai/openpilot):

| Coche | Años aprox. | Mensajes que coinciden |
|---|---|---|
| Model S sin Autopilot | 2012 a 2014 | Los 17, comprobados en un coche de 2013 |
| Model S con Autopilot 1 | 2014 a 2016 | Los 17 |
| Model S con Autopilot 2 o 2.5 | 2016 a 2019 | Los 17 |
| Model S Raven | 2019 a 2021 | 15: cambian el cinturón y el estado de la dirección |
| Model X con Autopilot 1, 2 o 2.5 | 2015 a 2019 | 16: falta el cinturón |
| Model X Raven | 2019 a 2021 | No hay nada publicado |

Coincidir es un buen indicio, no una prueba: nadie lo ha comprobado aún en esos coches. Sirve para leer datos, no para conducir. Las señales están en [`forja/coches/`](../forja/coches/), listas para la Forja. El Model 3 y el Model Y ya los admite [openpilot](https://comma.ai/vehicles) directamente.

**¿Tienes otro coche?** La Forja tiene un botón, **Añadir otro vehículo**, que guía a la inteligencia artificial para adaptarlo. Leer sus datos en el panel de la pantalla (salpicadero) solo escucha. Que PrexPilot lo conduzca es peligroso: la Forja no lo prohíbe, pero enseña un aviso que hay que aceptar cada vez.

## Conocer mi coche

Reconoce tu hardware, te dice si es compatible y comprueba que PrexPilot entiende tu coche. Va antes de tocar la dirección. Se
abre desde el menú de aplicaciones o con `knightos-conocer`. Solo mira y escucha: no envía nada al coche.

Es un asistente: cada pantalla pide una sola cosa, y si lo cierras sigue por donde ibas. Pregunta por el coche y reconoce el móvil; el
móvil le pone a la panda el programa que hace falta (en la mesa, con vuelta atrás); después dice qué hacer en el coche y analiza lo grabado.
PrexPilot está hecho para el **Model S de 2012 a 2014 sin Autopilot**.

La dirección se prepara después **en el móvil, dentro del coche**, con otro asistente: icono «PrexPilot EPAS». Cada paso abre el
siguiente y vale solo para ese día, ese coche y esa panda. Si algo no cuadra, se para y dice qué hacer.

Las grabaciones se quedan en el móvil. El resultado, sin posiciones ni números de serie, en `~/.config/knightos/mi-coche.json`.

## Instalar

**La primera vez, mejor con [Empieza aquí](EMPIEZA-AQUI.md)**, que va paso a paso y no necesita USB. Lo de abajo es con el USB de Knight OS, sin internet.

### Linux (Debian 13 o Ubuntu)

1. Conecta el USB y abre una terminal en la carpeta `KnightOS-1.0`.
2. Ejecuta `bash instalar.sh` y escribe tu contraseña.
3. Se abre el asistente en el navegador. Elige idioma, piezas y zona. Solo instala lo que marques.

En otras distribuciones (Fedora, Arch, openSUSE) se instala con internet: `./instalar-desde-cero.sh --help`.

### Windows 10/11

1. No hace falta preparar nada: si falta WSL o es antiguo, el instalador lo actualiza (con internet), te pide permiso y quizá reiniciar. Después sigue solo.
2. Instala el controlador normal de NVIDIA para Windows.
3. Doble clic en `Instalar en Windows.cmd`, dentro del USB. Si tienes varios discos, te pregunta en cuál guardarlo: todo
   ocupa unos 90 GB. Lo demás es igual que en Linux.
4. Primero se instala la base, sin preguntar. Los módulos los eliges después, en el navegador, que se abre solo.

Si la ventana parece parada, mira que en su título no ponga «Seleccionar»: un clic dentro la pausa, y con Esc sigue. No la abras con PowerShell ISE.
No desconectes el USB hasta que termine. Para añadir módulos otro día, conéctalo antes.
Desde Windows, el móvil por USB sí se ve; la panda conectada al PC, no.

### Lo que te pregunta

Tu nombre, quién suele ir contigo, por dónde conduces, y las claves de lo que uses. Todo se queda en tu equipo. Con la clave
de Tessie y el número de bastidor, PREX ya sabe el nombre y el modelo del coche. De entrada **no puede tocar nada del coche**:
tú decides qué le dejas manejar. Nunca abre las puertas.

### Actualizar

Abre el instalador del USB nuevo, igual que la primera vez, y en **Tu equipo** pulsa **Actualizar lo instalado**. PREX se para unos minutos.

- Tus recuerdos, tus claves y tus ajustes se quedan. Antes de empezar se guarda una copia en `~/.local/share/knightos/antes-de-actualizar`.
- Si has cambiado el código, tus cambios se juntan con los nuevos. Si chocan, se queda tu versión y te dice en qué fichero.
- Si la versión nueva no arranca, vuelve sola la de antes. Si se va la luz a medias, vuelve a abrir el instalador: lo arregla antes de seguir.
- LM Studio, los modelos y las apps del móvil no cambian con ese botón.

Sin ventanas: `/opt/knightos/instalador/instalar-desde-cero.sh --actualizar`

## Repartirlo entre varios equipos

1. Instala en cada uno las piezas que quieras.
2. En el equipo que ya funciona, abre el panel de Knight OS y pulsa **+ Equipo** y **Dame un código**.
3. En el nuevo, abre su panel, pulsa **+ Equipo** y escribe la dirección y el código. Vale una vez y diez minutos.

Desde ese momento PREX encuentra solo el cerebro, la voz, el oído y los mapas, estén donde estén. Los equipos se hablan por
Tailscale o por la red de casa, siempre con la clave que se han dado.

## La Forja: seguir desarrollando

La Forja es el taller donde mejoras tu coche: escribes lo que quieres cambiar y la inteligencia artificial que elijas lo prepara.
Ábrela desde el menú de aplicaciones o con `knightos-forja`. Todo está en botones:

- **Trabajar:** abre el chat en lo que hayas elegido cambiar.
- **Inteligencia artificial:** en casa o en internet; aquí conectas tu cuenta o pegas una clave.
- **Qué quieres cambiar:** PREX, la app del móvil, PrexPilot o el instalador.
- **Añadir otro vehículo:** explica qué se puede hacer con un coche distinto, copia la petición y abre el chat. La IA sigue una guía paso a paso.
  Deja una grabación de tu coche en `~/KnightOS/Forja/grabaciones`: sin ella no se puede comprobar nada.
- **Revisar los cambios:** ver lo que ha hecho la IA, y traerlo o descartarlo (se puede deshacer). Lo traído se guarda aparte: no se pone en marcha solo.
- **Poner en marcha:** sale al traer algo. Con PREX, primero pasa todas las pruebas; si fallan o PREX no arranca, se queda como estaba. Con las apps, las compila y las deja en `~/KnightOS`: instalarlas en el móvil lo haces tú. Se puede volver a lo de antes con un botón.
- **Poner al día:** actualiza las copias con lo último.

Para poner tu propia imagen de fondo: `~/.config/knightos/forja-portada.jpg`.

| IA | Qué necesitas | Qué sale de casa |
|---|---|---|
| De casa (LM Studio) | una gráfica y el modelo cargado, con 32.000 de contexto o más | nada |
| ChatGPT, Copilot, Claude | tu cuenta | lo que la IA lea de la copia del código |
| OpenAI, Anthropic, Google, OpenRouter… | una clave de API, de pago por uso | lo mismo |

```
knightos-forja                  abrirla
knightos-forja chat             ir directo al chat
knightos-forja ia               ver las IA y elegir una
knightos-forja ia fuera         permitir las de internet
knightos-forja entrar openai    conectar tu cuenta o tu clave
knightos-forja traer server     traer lo hecho a una rama aparte, sin mezclarlo
knightos-forja poner server     probarlo y ponerlo en marcha
knightos-forja volver server    volver a lo de antes
```

- **Cuál elegir:** depende de tu gráfica. Sin gráfica, o con una pequeña, usa una de internet. En casa, el modelo más grande
  que te quepa. Puedes cambiar cuando quieras.
- La IA trabaja en una copia y dentro de una jaula: no ve tus claves, tus recuerdos ni tus viajes, ni llega a lo que está en
  marcha. Si le das una IA de internet, solo puede hablar con ese servicio y los de la lista.
- Lo que toque la dirección (EPAS) o la panda se puede traer y poner en marcha, pero antes sale un aviso de **peligro de muerte** con los ficheros que cambian, y hay que aceptarlo. En la terminal, con `--acepto-el-riesgo`.
- Un modelo pequeño se equivoca y a veces dice que ha comprobado lo que no ha comprobado. Revisa siempre antes de mezclar.
- Cuando PREX dice «se lo pregunto a la Forja», usa la IA que hayas elegido aquí.
- Para usar tu cuenta de Claude hace falta tener instalado Claude Code.

## Verlo en el coche

1. Instala **Tailscale** en el equipo de PREX y en el móvil, con la misma cuenta.
2. En el equipo de PREX: `tailscale serve --bg 8443`.
3. Pasa al móvil la app **KnightCorp OS** (la deja el instalador en `~/KnightOS/KnightCorp-OS.apk`), instálala y escribe la dirección `https://…ts.net` que te ha dado Tailscale y el código que sale en **Panel de control → Enlazar un móvil**.
4. **En la pantalla del Tesla:** comparte internet desde el móvil y conecta el coche a esa red. En la app pulsa **Enviar al Tesla**. Abre en el navegador del coche una de las dos direcciones que salen en la app, y elige las palabras de la frase de acceso.

Las dos van directas del coche al móvil por la conexión compartida, sin salir a internet:

- **Tailscale** (`http://100.…`): empieza por esta. Tailscale tiene que estar activo en el móvil. Comprobada en un Model S con la pantalla MCU2.
- **Red local** (`http://192.168.…`): no necesita Tailscale en el móvil, pero algunos Tesla no abren direcciones de red local. El MCU2 la rechaza; en otros está sin comprobar.

Del móvil a tu casa sí se va por internet, con Tailscale.

No hace falta dominio ni túnel. El túnel de Cloudflare es una opción avanzada para abrir PREX en un navegador sin la app.

## WhatsApp por voz

Te avisa de los mensajes, te los lee y los contesta con tu permiso. En castellano o en inglés, según el idioma del voicebox; lo que dictas se envía tal cual, sin traducirlo.

**Prepararlo**, una vez:

1. **Instala** la app KnightCorp OS en el móvil donde tienes WhatsApp, y emparéjala. Si Play Protect, de Google, dice que la app es desconocida o la bloquea, pulsa **Más detalles → Instalar de todas formas**.
2. **Da el permiso a mano.** La app no puede dárselo sola: en los ajustes de Android busca **Acceso a notificaciones** (en Aplicaciones, Acceso especial), entra en **KnightCorp OS** y actívalo.
3. **¿Sale en gris o dice «Ajuste restringido»?** Pasa desde Android 13. Ve a Ajustes, Aplicaciones, KnightCorp OS, los tres puntos de arriba, **Permitir ajustes restringidos**, y repite el paso 2.
4. Android avisará de que la app podrá leer tus notificaciones, contestar mensajes y cambiar ajustes. Es el mismo texto para todas las apps. Pulsa **Permitir**.
5. Deja que WhatsApp muestre el contenido en sus notificaciones. Si solo pone «mensaje nuevo», no hay nada que leer.
6. En algunos móviles, sobre todo Huawei y Xiaomi, quita también el ahorro de batería a KnightCorp OS.

**¿Por qué salen esos avisos? ¿Es un virus?** No. Android los enseña con cualquier app que no viene de Google Play y pide leer notificaciones. Descárgala solo de este proyecto. KnightCorp OS mira únicamente las de WhatsApp y WhatsApp Business, y las manda a tu ordenador. Si has elegido una IA o una voz de internet, el texto también pasa por ella. Si no quieres WhatsApp por voz, no des el permiso: lo demás funciona igual.

**Usarlo**, con el voicebox abierto en la app:

| Pasa esto | Tú dices |
|---|---|
| «Tienes un mensaje de Marta. ¿Te lo leo?» | «Sí» o «luego» |
| «¿Quieres contestar a Marta?» | «Sí», y dictas el mensaje |
| Quieres saber si hay algo | «¿Tengo mensajes?», «léeme los mensajes» |
| Quieres contestar de una vez | «Contéstale que llego en diez minutos» |

Antes de enviar repite el texto y espera tu «sí».

**Lo que no hace**

- No escribe a quien no te ha escrito: solo contesta mensajes de las últimas dos horas, mientras su notificación siga en el móvil.
- No oye los audios ni ve las fotos.
- No se entera de los chats silenciados, ni del que tengas abierto en pantalla: WhatsApp no los notifica.

**Privacidad:** los mensajes van del móvil a tu ordenador. No pasan por la inteligencia artificial ni se guarda lo que te escriben. Se guarda el nombre de quien ha escrito, para poder contestarle. Para apagarlo, quita el permiso del paso 2.

## Hacerlo tuyo

- **Música:** vienen tres canciones por voz. Crea carpetas con las tuyas en
  `~/Documents/KnightOS/prex/server/app/static/music/`: el nombre de la carpeta es lo que le pides («pon rock»).
- **La voz de KITT:** en castellano hay dos, A y B. En el voicebox, abre la ayuda, sección **Páginas**, y entra en **Nombre y voz**: las
  escuchas y eliges, y cambia al momento. Es para la voz clonada en tu ordenador; con la de OpenAI suenan igual.
- **Fondo de pantalla:** se elige en el asistente: uno de los nuestros, una imagen tuya o negro.
- **Idioma:** castellano o inglés.
- **Mapas:** el de tu zona se baja al instalar (hace falta internet) y se pone al día solo cada semana. Para hacerlo ya: en el
  panel, pulsa un mapa y **Actualizar mapas**. Mientras se prepara el nuevo, sigue funcionando el de antes.

## Copias de seguridad

`scripts/hacer-kit-privado.sh <carpeta>` guarda tus claves, recuerdos, música y ajustes. Para recuperarlos, elige esa carpeta
en el asistente. No la subas a ningún sitio: lleva tus claves.

## Averías y batería

El panel 4 del voicebox tiene la pestaña **AVERIAS**: temperaturas, diferencia entre módulos y entre celdas, y los avisos del
coche que siguen sin resolver.

- **Marcar un aviso como resuelto:** con el coche parado, toca el panel para ampliarlo, toca **RESUELTO** y vuelve a tocar en
  **¿SEGURO?**. Tienes **DESHACER** 20 segundos. Si el aviso vuelve a salir, se reabre solo.
- **Celdas de la batería:** hace falta un lector OBD (tipo OBDLink o ELM327) emparejado con el móvil. Se leen solas con el coche quieto y
  encendido unos 3 minutos. De momento, solo en Tesla Model S y X antiguos.
- **Antes de preocuparte por las celdas**, haz una carga lenta (en casa o en un poste de corriente alterna) al 90 % o más y vuelve a mirar.
  Si llevas semanas solo con carga rápida, es normal que haya diferencia.
- **Los avisos del coche, la capacidad y el gasto aparcado** vienen de Tessie; sin Tessie, verás solo lo del OBD.

Los límites de color son orientativos, no los del fabricante. No sustituyen a un taller.

## Desinstalar

- **Linux:** `knightos-desinstalar`. Quita programas, servicios y accesos. Tus datos se quedan, y te dice en qué carpetas están.
- **Windows:** **Configuración > Aplicaciones > Knight OS**, o doble clic en `Desinstalar de Windows.cmd`, en el USB. Se borra todo el Linux
  de Knight OS, con tus recuerdos; antes te ofrece guardar una copia en Documentos. Esa copia lleva tus claves: no la compartas.

## Si algo falla

- El panel dice qué funciona y qué no. Pulsa una pieza para reiniciarla o ver su registro.
- Repetir la instalación es seguro: lo que ya está se salta.
- Lo que quede por hacer a mano sale al final, en **Pendiente**.

## Agradecimientos

Knight OS no existiría sin el trabajo de otros. Gracias a:

**PrexPilot**

- [NotAutopilot](https://notautopilot.com): cómo se dirige un Model S sin Autopilot: control, seguridad, parche de la dirección y su [manual](https://notautopilot.com/wiki), que guía «Conocer mi coche».
- [openpilot, panda y opendbc](https://github.com/commaai/openpilot) (comma.ai): los modelos de conducción, la panda y la base de todo lo demás.
- [flowpilot](https://github.com/flowdriveai/flowpilot) (Flowdrive): openpilot en un móvil Android: de ahí nació PrexPilot.
- [Tinkla](https://github.com/boggyver/openpilot) (BogGyver): el primer trabajo con estos Tesla y el significado de muchos datos del coche.
- [tesla-pre-ap-epas-patch](https://github.com/gregjhogan/tesla-pre-ap-epas-patch) (Greg Hogan): el parche original de la dirección.
- [Wiki de xnor](https://wiki.xnor.shop): conector, cables y buses del coche.
- [MNN](https://github.com/alibaba/MNN) (Alibaba): mueve los modelos en el móvil.

**PREX y la app**

- [Castla](https://castla.app) (Suprhimp): la app de la que parte KnightCorp OS.
- [Shizuku](https://github.com/RikkaApps/Shizuku) (Rikka): los permisos para duplicar la pantalla del móvil.
- [cloudflared](https://github.com/cloudflare/cloudflared) (Cloudflare) y [Tailscale](https://tailscale.com): el camino del coche a tu casa.
- [Kitt dashboard](https://codepen.io/afalchi82/pen/GybmqO) (afalchi82): el diseño del voicebox.
- [OVMS](https://www.openvehicles.com): cómo leer la batería y el motor por el OBD.
- [tesla-alerts-dictionary](https://github.com/core-hacked/tesla-alerts-dictionary): qué significa cada aviso del coche.
- [engine-sim](https://github.com/ange-yaghi/engine-sim) (Ange Yaghi): el sonido del V8.
- [VoxCPM](https://github.com/OpenBMB/VoxCPM) (OpenBMB): las voces.
- [Whisper](https://github.com/openai/whisper), [faster-whisper](https://github.com/SYSTRAN/faster-whisper), [Vosk](https://alphacephei.com/vosk), [Parakeet](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) (NVIDIA), [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) y [SpeechBrain](https://speechbrain.github.io): entender lo que dices y saber quién habla.
- [Gemma](https://ai.google.dev/gemma) (Google) y [Qwen](https://github.com/QwenLM) (Alibaba), con [LM Studio](https://lmstudio.ai): el cerebro de casa.
- [Tessie](https://tessie.com): los datos del coche por internet.
- [OpenStreetMap](https://www.openstreetmap.org/copyright) y sus colaboradores, [OSRM](https://github.com/Project-OSRM/osrm-backend), [Nominatim](https://github.com/osm-search/Nominatim) y [Overpass](https://github.com/drolbr/Overpass-API): los mapas, las direcciones y las rutas.

**La Forja**

- [OpenCode](https://github.com/anomalyco/opencode): el chat para programar.

Y a la serie *El coche fantástico*, por KITT. Las licencias y los avisos completos van con el código de cada parte.

Ninguno de estos proyectos responde de Knight OS ni lo avala. Tesla tampoco.
