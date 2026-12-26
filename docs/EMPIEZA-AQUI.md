# Empieza aquí

[English](START-HERE.md) · [Volver a la portada](../README.md)

Para quien no ha instalado nunca algo así. No hace falta saber programar. Sigue los pasos en orden: en cada uno pone qué tienes que ver.

## 1. Elige qué quieres

| Quiero… | Necesito | Tiempo |
|---|---|---|
| **A. Hablar con mi coche** | Un ordenador con Windows o Linux y un móvil Android. Con gráfica **NVIDIA** de 12 GB no hay cuotas; sin ella, se paga por uso | Una tarde |
| **B. Que sepa la batería, los viajes y las averías** | Lo de A y una cuenta de Tessie (de pago), o un lector OBD | 10 minutos más |
| **C. PrexPilot: dirigir el coche y control de velocidad adaptativo** (no frena por ti) | Un Model S de 2012 a 2014 sin Autopilot, un móvil aparte (probado en Huawei P30 Pro, unos 100 € de segunda mano), piezas y experiencia con cables | Varios días |

Empieza por A. Lo demás se añade cuando quieras, sin borrar nada.

**¿Tienes gráfica NVIDIA?** De ella depende cómo piensa y cómo habla:

| Gráfica | Piensa | Habla |
|---|---|---|
| NVIDIA de 12 GB o más | En tu ordenador | Con las voces de KITT, KARR y PREX |
| NVIDIA de 6 a 11 GB | Una de las dos cosas en tu ordenador | La otra, por internet |
| Otra, o ninguna | Por internet, con OpenAI o con Claude | Por internet, con una voz de OpenAI |

**Por internet basta una clave, la de OpenAI:** piensa y habla, pero sin memoria. La de Claude es opcional: si la añades, piensa Claude, con memoria, y OpenAI solo pone la voz. Con la de Claude sola, contesta **por escrito**. Las voces de KITT y KARR solo salen con NVIDIA; si la tienes en otro ordenador, puedes [repartirlo entre los dos](MANUAL.md#repartirlo-entre-varios-equipos).

El ordenador tiene que quedarse **encendido y con internet** mientras conduces.

## 2. Consigue las claves

Una clave es una contraseña larga que te da un servicio. Tenlas copiadas antes de empezar; no se las enseñes a nadie. Todas son opcionales.

| Clave | Para qué | Dónde |
|---|---|---|
| **Tessie** | Datos de tu Tesla | Date de alta en [tessie.com](https://www.tessie.com), conecta tu coche y crea la clave en [Ajustes → API](https://dash.tessie.com/settings/api) |
| **Número de bastidor (VIN)** | Va con Tessie | En la app de Tesla o en el permiso de circulación: 17 letras y números |
| **Claude** | Opcional: para que piense con memoria, si tu gráfica no puede | [console.anthropic.com](https://console.anthropic.com/settings/keys). Se paga por uso: hay que poner saldo antes |
| **OpenAI** | Para que hable, si tu gráfica no puede. Ella sola basta: también piensa, pero sin memoria | [platform.openai.com](https://platform.openai.com/api-keys). Se paga por uso, con saldo. No vale la suscripción de ChatGPT |

## 3. Prepara la gráfica

Si no es NVIDIA, sáltate este paso.

- **Windows:** instala el [controlador de NVIDIA](https://www.nvidia.com/es-es/drivers/) y reinicia.
- **Ubuntu:** abre **Software y actualizaciones → Controladores adicionales**, elige el de NVIDIA recomendado y reinicia.
- **Debian:** sigue la [guía de Debian](https://wiki.debian.org/NvidiaGraphicsDrivers) y reinicia.

**Cómo sé que ha ido bien:** abre una terminal, escribe `nvidia-smi` y pulsa Intro. Tiene que salir una tabla con el nombre de tu gráfica.

## 4. Instala

### En Windows 10 u 11

1. Descarga **[KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip)**.
2. Clic derecho en el fichero → **Extraer todo**. No lo abras desde dentro del ZIP.
3. En la carpeta nueva, doble clic en **Instalar en Windows.cmd**.
4. Si Windows dice que protegió tu PC, pulsa **Más información → Ejecutar de todas formas**. Sale porque el programa es nuevo y no tiene firma de pago.
5. Se abre una ventana negra. Contesta al idioma y al disco. Si pide permiso, di que sí. Si pide reiniciar, reinicia: después sigue sola.

No hagas clic dentro de la ventana negra: se queda parada. Si pasa, pulsa Esc.

### En Debian 13 o Ubuntu

1. Abre la **Terminal**: búscala en el menú de aplicaciones.
2. Copia estas tres líneas, una a una, y pulsa Intro después de cada una. Te pedirá tu contraseña; al escribirla no se ve nada, es normal.

```bash
wget -O /tmp/KnightOS.deb https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb
```

```bash
sudo apt update
```

```bash
sudo apt install -y /tmp/KnightOS.deb
```

3. Abre **Knight OS · Instalar módulos** en el menú de aplicaciones, o escribe `knightos-instalar`.

Si dice que tu usuario no está en «sudoers» (pasa en Debian si pusiste contraseña de «root» al instalarlo), escribe esto, reinicia y repite:

```bash
su -c "/usr/sbin/usermod -aG sudo $USER"
```

### El asistente, igual en los dos

Se abre en el navegador. Ve pulsando **Siguiente**:

![El paso de elegir los componentes](img/componentes.jpg)

1. **Componentes:** deja lo que viene marcado. Ya ha mirado tu ordenador y sabe qué puede llevar.
2. **Servicios:** tu nombre, el nombre de tu coche (así se llamará el asistente), por dónde te mueves y las claves del paso 2.
3. **Tus datos:** deja «Instalación nueva».
4. **Contraseñas:** la de tu ordenador, y una **nueva** que inventas tú. Apunta la nueva: es la que te pedirá después para entrar.
5. **Instalar.** Sin gráfica tarda unos 10 minutos con buena conexión. Con cerebro y voz baja muchos gigas: déjalo solo.

Si se corta, vuelve a abrir el asistente con lo mismo: sigue donde se quedó.

## 5. Comprueba que funciona

1. Al acabar pulsa **Abrir PREX**. También vale escribir `http://localhost:8443` en el navegador de ese ordenador. La primera vez tarda un par de minutos.
2. Donde pone **Código acceso**, escribe la contraseña nueva del paso anterior.
3. Aparece el voicebox: las barras de luz, como en la serie. Espera a que termine de comprobar los sistemas.
4. Da permiso al micrófono y di el nombre de tu coche y una pregunta: «Kira, ¿quién eres?».

**Ha ido bien** si te contesta. En la nube puedes cambiar de voz con los botones **ALT** y el altavoz.

| Si ves… | Es que… |
|---|---|
| «Voz: no disponible» | La voz aún está arrancando. Espera cinco minutos. Si sigue, vuelve al paso 3 |
| Contesta por escrito | No hay gráfica NVIDIA ni clave de OpenAI |
| «La voz de OpenAI no responde» | La clave está mal o no tiene saldo |
| La página no abre | Aún está arrancando. Espera dos minutos y recarga |
| No te oye | El navegador no tiene permiso para el micrófono, o hay otro micrófono elegido |
| Contesta que no puede pensar | La clave de Claude está mal o no tiene saldo, o el cerebro local aún se está cargando |

**Knight OS · Panel de control** enseña qué funciona y qué no, y deja reiniciar cada pieza. Si repartes el trabajo entre varios ordenadores, salen todos:

![El panel de control, con dos ordenadores y un móvil de ejemplo](img/panel.jpg)

## 6. Llévalo al coche

El móvil es el puente entre el coche y tu casa. **Tailscale** es una red privada y gratuita que los une.

1. Instala [Tailscale](https://tailscale.com/download) en el ordenador y en el móvil, y entra en los dos con la **misma cuenta**. En Windows, instala el de Windows.
2. En el ordenador, abre una terminal y escribe lo que toque. Si te da un enlace para activar HTTPS, ábrelo, acepta y repite.

Linux:

```bash
sudo tailscale up
```

```bash
sudo tailscale serve --bg 8443
```

Windows:

```
tailscale serve --bg 8443
```

3. Te contesta con una dirección que acaba en `.ts.net`. Apúntala.
4. En el móvil, descarga **[KnightCorp OS](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightCorp-OS.apk)** y ábrela. Android te preguntará si dejas instalar apps del navegador: di que sí. Si Play Protect la frena, **Más detalles → Instalar de todas formas**.
5. En el ordenador, abre **Knight OS · Panel de control** y pulsa **Enlazar un móvil**. Sale un código que vale una vez y diez minutos.
6. En la app escribe la dirección y ese código. Ya puedes hablarle desde cualquier sitio.

**En la pantalla del Tesla:**

1. Comparte internet desde el móvil (punto de acceso) y conecta el coche a esa wifi.
2. En la app, entra en **Ajustes** y genera la frase de acceso. Después pulsa **Enviar al Tesla**.
3. Abre en el navegador del coche la dirección que enseña la app, y elige las palabras de la frase.

La app enseña dos direcciones. Las dos van directas del coche al móvil por la conexión compartida, sin salir a internet:

- **Tailscale** (`100.…`): empieza por esta. Comprobada en un Model S con la pantalla MCU2.
- **Red local** (`192.168.…`): no necesita Tailscale en el móvil, pero algunos Tesla la rechazan. El MCU2, seguro.

## 7. PrexPilot

> [!CAUTION]
> **PELIGRO DE MUERTE.** PrexPilot mueve el volante. Es software de investigación, solo para circuito cerrado. Lee antes [los avisos](../README.md#peligro-de-muerte-lee-esto-antes-de-usar-prexpilot).
>
> El cableado y la dirección no son para principiantes. Si no sabes qué es un bus CAN, no lo hagas: busca a alguien que sepa.

**¿Vas a comprar algo? Mira antes el comma four.** Es mejor opción que PrexPilot, también para un Model S antiguo: [por qué, y qué arnés lleva cada coche](#si-puedes-mejor-un-comma-four).

**Sin comprar nada**, puedes instalarlo en un móvil Android con «PrexPilot en el móvil» y ver lo que ve la cámara. No conduce.

Para lo demás, en este orden:

1. **Mira si tu coche vale:** Model S de 2012 a 2014, sin Autopilot y con control de crucero. Mira dentro del conector OBD, bajo el volante: los huecos **1 y 9 tienen que llevar metal**. Si están vacíos, el arnés de abajo no sirve.
2. **Compra las piezas** ([lista](#dónde-comprar)).
3. **Abre «Conocer mi coche»** en el ordenador. Comprueba el móvil, la panda y el coche, y te guía. Solo escucha: no manda nada al coche.
4. **Conecta en el coche:** arnés al conector OBD, cable corto (USB-C a USB-C) del arnés a la panda, y cable largo (USB-A a USB-C) de la panda al móvil. [Dibujo y orden](#orden-de-conexión). Antes de enchufar un cargador, lee [el aviso](#para-prexpilot).
5. **Prepara la dirección** con «PrexPilot EPAS», en el móvil y con el coche parado. Es el paso que puede dejarla inservible.
6. **Prueba en circuito cerrado**, con las manos en el volante.

### Cambiar de carril

PrexPilot **no ve si viene alguien**: no tiene cámara trasera ni sensores a los lados. Quien mira eres tú, antes y durante el cambio:

1. **Mira** los retrovisores y el ángulo muerto, girando la cabeza. Si viene alguien, no hagas nada.
2. Solo si está libre, **pon el intermitente**.
3. **Vuelve a mirar.** En esos segundos puede haber aparecido alguien.
4. Si sigue libre, **da un tirón pequeño al volante** hacia el lado al que quieres ir. Ahí empieza el cambio.
5. No sueltes el volante, y sigue mirando hasta estar centrado en el carril nuevo.

El intermitente solo, sin el tirón, no cambia de carril. Por debajo de 32 km/h tampoco. Con el intermitente puesto, no empujes el volante si no quieres cambiar.

> [!WARNING]
> **Si te arrepientes a medias, quitar el intermitente no lo para.** Gira tú el volante **con fuerza**: PrexPilot se suelta y el control es tuyo. Vale aquí y en cualquier otro momento. También se suelta con la palanca del crucero.

## Dónde comprar

Hay muchas piezas parecidas que no sirven: mira la columna de la derecha. **En calidad de Afiliado de Amazon, obtengo ingresos por las compras adscritas que cumplen los requisitos aplicables.**

### Para el asistente

| Pieza | Dónde | En qué fijarse |
|---|---|---|
| Tarjeta gráfica NVIDIA RTX 3060 de **12 GB**, o superior (opcional) | [Amazon: la que usamos](https://link.amazon/B06OsK4oW) | Para que piense y hable en tu ordenador, sin cuotas. Que ponga **12 GB**: también hay una 3060 de 8 GB, y ahí no caben el cerebro y la voz a la vez. Mira antes que quepa en la caja y que la fuente llegue: NVIDIA recomienda 550 W |
| Lector OBD por Bluetooth (opcional) | [Amazon: Nexas NexLink](https://www.amazon.es/s?k=nexas+nexlink+obd2+bluetooth&tag=knightcorpos-21) · [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) | El NexLink es el probado. Solo Model S y X hasta 2021 |
| Cable del conector de diagnóstico del Model S/X a OBD2 | [Amazon](https://www.amazon.es/s?k=tesla+model+s+x+obd2+cable+diagnostico&tag=knightcorpos-21) | El mismo que pide Scan My Tesla. Cambia según el año del coche: díselo al vendedor |

### Si puedes, mejor un comma four

Antes que PrexPilot, mira el **[comma four](https://comma.ai/shop/comma-four)** de comma.ai. Es un aparato hecho para esto, con sus cámaras, su panda dentro y una cámara que vigila si estás atento. Lo usa y lo prueba mucha más gente que lo nuestro. PrexPilot es un experimento con un móvil viejo: tiene sentido si ya tienes las piezas o quieres trastear.

El comma four costaba 999 $ en diciembre de 2026, con el arnés incluido para los coches de su lista. El asistente de Knight OS funciona igual con él: son cosas separadas.

> [!NOTE]
> **PrexPilot no funciona en el comma four**, porque no tenemos ninguno para adaptarlo y probarlo. Hoy es una app de Android, y el comma usa los programas de la tabla. Adaptarlo es posible: los dos parten de openpilot. Si alguien nos regala o nos presta uno, estaremos encantados de intentarlo 🙂 Escríbenos en [Issues](../../../issues).

**Qué arnés lleva cada Tesla:**

| Tu coche | Arnés | Programa del comma |
|---|---|---|
| Model S de 2012 a octubre de 2014, sin Autopilot | [xnor: Model S preAP](https://xnor.shop/products/model-s-preap-kit) · [konik: Model S PreAP](https://konik.ai/shop/tesla-preap-harness/). **Mira antes los pines 1 y 9** | [NotAutopilot](https://notautopilot.com/wiki/getting-started/what-you-need) |
| Model S con Autopilot 1 (2014 a 2016) | [xnor: Model S AP1](https://xnor.shop/products/model-s-ap1-development-harness-harnessbox) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model X con Autopilot 1 (hasta 2016) | [xnor: Model X AP1](https://xnor.shop/products/model-x-hw1-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model S y X con Autopilot 2 o 2.5 (2016 a 2019) | [xnor: Model S y X AP2](https://xnor.shop/products/model-s-hw2-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model S con ordenador HW3 | [xnor: Model S HW3](https://xnor.shop/products/model-s-hw3-raven-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model X con ordenador HW3 | No hemos encontrado ninguno: pregunta a xnor | — |
| Model 3 de 2019 a 2023 y Model Y de 2020 a 2024, con HW2.5 o HW3 | **Tesla A**, incluido con el comma four | [openpilot](https://comma.ai/vehicles) |
| Model 3 de 2024 y 2025 y Model Y de 2023 a 2025, con HW4 | **Tesla B**, incluido con el comma four | [openpilot](https://comma.ai/vehicles) |
| Model Y con HW4.5 (desde diciembre de 2025 en EE. UU. y abril de 2026 en Berlín) | [xnor: Model Y HW4.5](https://xnor.shop/products/model-y-hw4-5-harness) | Pregunta a xnor |
| Model S y X con HW4 | [xnor: HW4](https://xnor.shop/products/model-3-y-hw4-harness) | En openpilot, el Model X solo graba. El Model S no está en su lista |
| Cybertruck | No hemos encontrado ninguno | — |

- **¿Qué ordenador llevo?** En los coches con Autopilot lo pone en la pantalla: Software → Información adicional del vehículo → Ordenador del Autopilot. En 2023 y 2024 se fabricaron con los dos.
- **Los pines 1 y 9** suelen faltar en los Model S anteriores a junio de 2013. Sin ellos hay que añadir cables dentro del coche: que lo haga un profesional.
- **En un Model S sin Autopilot** falta además un cable de unos 2 metros del conector OBD al parabrisas: [cable OBD-C de comma](https://comma.ai/shop/obd-c-cable). Con un comma no hace falta comprar panda.
- Lo hemos leído en las tiendas y en los proyectos en diciembre de 2026; solo tenemos el Model S de 2013. Confirma con el vendedor antes de pagar. También es software experimental: sirven los mismos avisos de seguridad.

### Para PrexPilot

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

## Si te atascas

**Pregunta a tu IA de confianza.** Dale este enlace, que lo explica todo en un solo archivo, y cuéntale qué ordenador, qué móvil y qué coche tienes:

```text
Lee https://raw.githubusercontent.com/pinger00/KnightCorpOS/main/docs/PARA-TU-IA.md y ayúdame a instalar Knight OS paso a paso. Pregúntame primero qué tengo.
```

Si tu IA no abre enlaces, descarga [ese archivo](PARA-TU-IA.md) y adjúntalo. No le des nunca claves, contraseñas ni el número de bastidor. En el cableado y la dirección una IA también se equivoca: confírmalo con una persona que sepa.

¿Sigue sin ir? Copia el mensaje que ves y cuéntalo en [Issues](../../../issues), con tu sistema y tu gráfica. **Borra antes** claves, direcciones, el número de bastidor y nombres.

El detalle de cada pieza está en el [manual](MANUAL.md).
