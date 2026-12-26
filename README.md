![Knight OS](docs/img/portada.jpg)

# Knight OS

**Tu coche te habla, te conoce y te ayuda a conducir.**

**Castellano** · [English](README.en.md)

Knight OS convierte un Tesla en algo parecido al coche fantástico: un asistente con voz y memoria propias, que se llama como tú llames a tu coche, y una ayuda a la conducción para los Model S que salieron de fábrica sin Autopilot. Funciona en tu ordenador: lo que sabe de ti se queda en tu casa.

## Qué hace

- **Habla contigo.** Lo llamas por el nombre de tu coche y contesta con la voz de KITT, la de KARR o la suya. En castellano o en inglés.
- **Se acuerda.** Tiene memoria propia, separada por personalidad. Empieza vacía.
- **Avisa de la ruta:** tráfico, radares y límites. Al aparcar, te dice si tienes algo muy cerca.
- **Guardián revisa la salud del coche:** batería, cargas, consumo y tendencias, con un informe en PDF. Solo informa: no es una alarma antirrobo.
- **Panel estilo KITT en la pantalla del Tesla (salpicadero):** las luces que se mueven con la voz de tu coche y, alrededor, velocidad, batería y avisos. Se abre en el navegador del coche; no se cambia ninguna pieza.
- **PrexPilot** mantiene el coche en el carril desde un móvil Android en el parabrisas.
- **La Forja:** un taller para cambiarlo todo con la inteligencia artificial que elijas.
- **Lee y contesta tus WhatsApp** por voz, con tu permiso ([cómo se prepara](docs/MANUAL.md#whatsapp-por-voz)). En castellano y en inglés.

| El panel de la pantalla (salpicadero), en modo de demostración | Guardián, con un coche de ejemplo |
|---|---|
| ![El panel de la pantalla (salpicadero), en modo de demostración](docs/img/salpicadero.jpg) | ![Guardián, con un coche de ejemplo](docs/img/guardian.jpg) |

> [!TIP]
> **¿Dudas?** Pregúntale a tu IA de confianza. Dale [este archivo](docs/PARA-TU-IA.md): lo explica todo y está hecho para ella.
>
> **¿Vas a comprar piezas para conducir?** Si puedes, mejor un [comma four original que nuestros inventos](docs/EMPIEZA-AQUI.md#si-puedes-mejor-un-comma-four). Ahí está también el arnés de cada coche.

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
- **No mira a los lados.** No sabe si viene alguien: si pones el intermitente y empujas el volante, cambia de carril aunque haya un coche al lado. Mira tú antes, siempre: [cómo se cambia de carril](docs/EMPIEZA-AQUI.md#cambiar-de-carril).
- **Falla en:** curvas cerradas, obras, líneas borradas, sol de frente, lluvia, niebla y noche; con la cámara sucia o el móvil caliente. Puede soltar el volante sin avisar.
- **Pisar el freno no suelta la dirección.** Se suelta girando tú el volante con fuerza, o con la palanca del crucero. Si la fuerza es poca, cede pero sigue activo.
- **No vigila si estás atento.** Solo nota si mueves el volante: sin manos avisa a los 30 y 45 segundos, y a los 60 baja la velocidad.
- **Modificar la dirección puede dejarla inservible o sin asistencia.** El asistente guarda el original y se para si algo no cuadra, pero no hay garantía.
- **Probado en un solo coche**, un Model S de 2013. Esta versión pública, solo con simuladores.

## Qué necesitas

| Para | Hace falta |
|---|---|
| El asistente | Un PC con Linux o Windows 10/11 de 64 bits y 8 GB de memoria |
| Que piense y hable en tu PC | Gráfica NVIDIA de 6 GB o más (con 12 GB caben a la vez el cerebro y la voz) |
| Que piense y hable por internet, sin gráfica | Una clave de Anthropic para pensar y otra de OpenAI para hablar, de pago por uso |
| Saber cómo está el coche | Cuenta de Tessie (de pago) o un lector OBD ELM327 por Bluetooth |
| PrexPilot | Model S de 2012 a 2014 **sin Autopilot**, un móvil Android de 64 bits (probado en **Huawei P30 Pro**, unos 100 € de segunda mano) y una panda con su cableado |

Detalle completo, con discos, móviles y cableado: **[requisitos](docs/MANUAL.md#requisitos)**.

No hace falta tenerlo todo: se instala por partes, en un equipo o repartido entre varios.

**[La lista de piezas y dónde comprarlas](docs/EMPIEZA-AQUI.md#dónde-comprar):** gráfica, lector OBD, Red Panda, arnés, móvil y soporte, con enlaces.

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

Coincidir es un buen indicio, no una prueba: nadie lo ha comprobado aún en esos coches. Sirve para leer datos, no para conducir. Las señales están en [`forja/coches/`](forja/coches/), listas para la Forja. El Model 3 y el Model Y ya los admite [openpilot](https://comma.ai/vehicles) directamente.

**¿Tienes otro coche?** La Forja tiene un botón, **Añadir otro vehículo**, que guía a la inteligencia artificial para adaptarlo. Leer sus datos en el panel de la pantalla (salpicadero) solo escucha. Que PrexPilot lo conduzca es peligroso: la Forja no lo prohíbe, pero enseña un aviso que hay que aceptar cada vez.

## Instalar

**⚡ [Guía rápida](docs/GUIA-RAPIDA.md):** bájate esto, configura esto y háblale. Lo mínimo para probarlo.

**¿Es tu primera vez? Sigue [Empieza aquí](docs/EMPIEZA-AQUI.md):** paso a paso, sin saber nada, con las claves, la lista de la compra y cómo saber si ha ido bien.

**Windows 10/11:** descarga [KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip), extráelo entero y haz doble clic en `Instalar en Windows.cmd`.

**Debian 13 o Ubuntu:** en una terminal,

```bash
wget -O /tmp/KnightOS.deb https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb
sudo apt update
sudo apt install -y /tmp/KnightOS.deb
knightos-instalar
```

En los dos se abre este asistente en el navegador, y ahí eliges:

![El asistente de instalación](docs/img/asistente.jpg)

**Las apps del móvil:** [KnightCorp OS](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightCorp-OS.apk) y [PrexPilot](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/PrexPilot.apk).

> PrexPilot necesita además unos 300 MB de modelos que no van en el APK. Los pone el instalador del ordenador, con el móvil por USB: marca **PrexPilot en el móvil**.

<details><summary>Sin ventanas, o en otra distribución de Linux</summary>

```bash
git clone --single-branch https://github.com/pinger00/KnightCorpOS.git ~/Documents/KnightOS/instalador
cd ~/Documents/KnightOS/instalador
./instalar-desde-cero.sh --raiz --modulos base          # los paquetes del sistema; pide tu contraseña
./instalar-desde-cero.sh --raiz --papeles prex,llm,voz  # el asistente, su cerebro y su voz
```

`prex` solo, sin `llm` ni `voz`, ni piensa ni habla: sirve si esas piezas están en otro equipo. Las claves van en `~/Documents/KnightOS/prex/server/.env`. `--help` explica el resto.

</details>

Todo lo demás: **[el manual](docs/MANUAL.md)**.

## Las voces

Vienen dentro y se instalan solas. Si quieres oírlas o cambiarlas, están aquí:

- **KITT, KARR y PREX:** las [muestras](../../tree/knightos-server/app/private_voices) con las que la gráfica imita cada voz.
- **Los sonidos y frases del coche fantástico:** [audio del asistente](../../tree/knightos-server/app/audio).
- **Los avisos de PrexPilot:** en [castellano](../../tree/prexpilot/android/res/raw-es) y en [inglés](../../tree/prexpilot/android/res/raw).

## Qué está probado

- El asistente y Guardián: en uso diario en un coche. La instalación, probada desde cero en Debian 13.
- PrexPilot: el desarrollo, con **un solo coche** y un Huawei P30 Pro. **Esta versión pública, solo con simuladores:** todavía no en un coche real.
- Windows: probado en un solo equipo, con una versión anterior. Si algo falla, cuéntalo en [Issues](../../issues).

## Tus datos

Tus recuerdos, claves y viajes se guardan en tu equipo. Sale de casa lo que pidan los servicios que tú actives: Tessie, el tráfico o un cerebro en la nube. De entrada el asistente no puede tocar nada del coche; tú decides qué le dejas manejar. Nunca abre las puertas.

## Las partes

Todo está en este proyecto. Cada parte va en su rama, y el instalador baja solo las que necesita.

| Rama | Qué hay |
|---|---|
| [main](../../tree/main) | Este: el instalador, el manual y la Forja |
| [knightos-server](../../tree/knightos-server) | El asistente, Guardián y el panel de la pantalla (salpicadero) |
| [knightos-app](../../tree/knightos-app) | KnightCorp OS, la app del móvil |
| [prexpilot](../../tree/prexpilot) | La ayuda a la conducción |
| [prexpilot-banco](../../tree/prexpilot-banco) | Los bancos de prueba de PrexPilot |
| [atlas-recuerdos](../../tree/atlas-recuerdos) | Las historias de la serie que conoce el asistente |
| [castla-relay](../../tree/castla-relay) | El enlace para ver el móvil en la pantalla del coche |

## Por dentro

| Carpeta | Qué hay |
|---|---|
| `grafico/` | el asistente de instalación |
| `nodo/` | el panel de control y los enlaces entre equipos |
| `instalar-desde-cero.sh`, `pasos/`, `lib/` | lo que hace cada paso; se puede usar sin asistente |
| `conf/` | listas únicas: componentes, servicios, zonas, idiomas, versiones |
| `paquetes/` | cómo se construyen los `.deb` y el repositorio firmado |
| `servicios/`, `scripts/linux/` | lo que se queda funcionando |
| `windows/` | lo mismo, dentro de WSL2 |
| `tests/` | `python3 -m unittest discover -s tests` |

**Añadir una zona:** una línea en `conf/zonas.json`. **Añadir un idioma:** `conf/idiomas/<código>.json` y `.tsv` aquí, y `app/idiomas/<código>.json` en el servidor. Para que la voz no tenga acento, hace falta una muestra de cada personaje en ese idioma.

## Gracias

Knight OS se apoya en el trabajo de otros:

| Para | Proyectos |
|---|---|
| PrexPilot y la dirección | [NotAutopilot](https://notautopilot.com) · [openpilot, panda y opendbc](https://github.com/commaai/openpilot) · [flowpilot](https://github.com/flowdriveai/flowpilot) · [Tinkla](https://github.com/boggyver/openpilot) · [Greg Hogan](https://github.com/gregjhogan/tesla-pre-ap-epas-patch) · [xnor](https://wiki.xnor.shop) · [MNN](https://github.com/alibaba/MNN) |
| La app y el voicebox | [Castla](https://castla.app) · [Kitt dashboard](https://codepen.io/afalchi82/pen/GybmqO) · [Shizuku](https://github.com/RikkaApps/Shizuku) |
| La voz, el oído y el sonido | [VoxCPM](https://github.com/OpenBMB/VoxCPM) · [Whisper](https://github.com/openai/whisper) · [Parakeet](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) · [Vosk](https://alphacephei.com/vosk) · [SpeechBrain](https://speechbrain.github.io) · [engine-sim](https://github.com/ange-yaghi/engine-sim) |
| El cerebro en casa | [Gemma](https://ai.google.dev/gemma) · [Qwen](https://github.com/QwenLM) · [LM Studio](https://lmstudio.ai) |
| Los datos del coche | [OVMS](https://www.openvehicles.com) · [tesla-alerts-dictionary](https://github.com/core-hacked/tesla-alerts-dictionary) · [Tessie](https://tessie.com) |
| Los mapas | [OpenStreetMap](https://www.openstreetmap.org/copyright) · [OSRM](https://github.com/Project-OSRM/osrm-backend) |
| La Forja | [OpenCode](https://github.com/anomalyco/opencode) |

Qué aporta cada uno: [en el manual](docs/MANUAL.md#agradecimientos). Ninguno responde de Knight OS ni lo avala.

Proyecto de aficionados, sin relación con Tesla ni con los dueños de *El coche fantástico*.
