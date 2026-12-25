# Empieza aquí

[English](START-HERE.md) · [Volver a la portada](../README.md)

Para quien no ha instalado nunca algo así. No hace falta saber programar. Sigue los pasos en orden: en cada uno pone qué tienes que ver.

## 1. Elige qué quieres

| Quiero… | Necesito | Tiempo |
|---|---|---|
| **A. Hablar con mi coche** | Un ordenador con Windows o Linux y un móvil Android. Con gráfica **NVIDIA** de 12 GB no hay cuotas; sin ella, se paga por uso | Una tarde |
| **B. Que sepa la batería, los viajes y las averías** | Lo de A y una cuenta de Tessie (de pago), o un lector OBD | 10 minutos más |
| **C. PrexPilot, la ayuda a la conducción** | Un Model S de 2012 a 2014 sin Autopilot, piezas y experiencia con cables | Varios días |

Empieza por A. Lo demás se añade cuando quieras, sin borrar nada.

**¿Tienes gráfica NVIDIA?** De ella depende cómo piensa y cómo habla:

| Gráfica | Piensa | Habla |
|---|---|---|
| NVIDIA de 12 GB o más | En tu ordenador | Con las voces de KITT, KARR y PREX |
| NVIDIA de 6 a 11 GB | Una de las dos cosas en tu ordenador | La otra, por internet |
| Otra, o ninguna | Por internet, con Claude | Por internet, con una voz de OpenAI |

Por internet hacen falta las claves de Claude y de OpenAI, del paso 2. Sin la de OpenAI, contesta **por escrito**. Las voces de KITT y KARR solo salen con NVIDIA; si la tienes en otro ordenador, puedes [repartirlo entre los dos](MANUAL.md#repartirlo-entre-varios-equipos).

El ordenador tiene que quedarse **encendido y con internet** mientras conduces.

## 2. Consigue las claves

Una clave es una contraseña larga que te da un servicio. Tenlas copiadas antes de empezar; no se las enseñes a nadie. Todas son opcionales.

| Clave | Para qué | Dónde |
|---|---|---|
| **Tessie** | Datos de tu Tesla | Date de alta en [tessie.com](https://www.tessie.com), conecta tu coche y crea la clave en [Ajustes → API](https://dash.tessie.com/settings/api) |
| **Número de bastidor (VIN)** | Va con Tessie | En la app de Tesla o en el permiso de circulación: 17 letras y números |
| **Claude** | Para que piense, si tu gráfica no puede | [console.anthropic.com](https://console.anthropic.com/settings/keys). Se paga por uso: hay que poner saldo antes |
| **OpenAI** | Para que hable, si tu gráfica no puede. Si solo pones esta, también piensa con ella, pero sin memoria | [platform.openai.com](https://platform.openai.com/api-keys). Se paga por uso, con saldo. No vale la suscripción de ChatGPT |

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

**Knight OS · Panel de control** enseña qué funciona y qué no, y deja reiniciar cada pieza.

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
4. En el móvil, descarga **[KnightCorp OS](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightCorp-OS.apk)** y ábrela. Android te preguntará si dejas instalar apps del navegador: di que sí.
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

**Sin comprar nada**, puedes instalarlo en un móvil Android con «PrexPilot en el móvil» y ver lo que ve la cámara. No conduce.

Para lo demás, en este orden:

1. **Mira si tu coche vale:** Model S de 2012 a 2014, sin Autopilot y con control de crucero. Mira dentro del conector OBD, bajo el volante: los huecos **1 y 9 tienen que llevar metal**. Si están vacíos, el arnés de abajo no sirve.
2. **Compra las piezas** ([lista](#dónde-comprar)).
3. **Abre «Conocer mi coche»** en el ordenador. Comprueba el móvil, la panda y el coche, y te guía. Solo escucha: no manda nada al coche.
4. **Conecta en el coche:** arnés al conector OBD → panda por USB-C → del USB-A de la panda al móvil. Antes de enchufar un cargador, lee [el aviso](#para-prexpilot).
5. **Prepara la dirección** con «PrexPilot EPAS», en el móvil y con el coche parado. Es el paso que puede dejarla inservible.
6. **Prueba en circuito cerrado**, con las manos en el volante.

## Dónde comprar

Hay muchas piezas parecidas que no sirven: mira la columna de la derecha. **Los enlaces de Amazon son de afiliado:** en calidad de Afiliado de Amazon, obtengo ingresos por las compras adscritas que cumplen los requisitos aplicables. A ti te cuesta lo mismo. Las demás tiendas no pagan nada.

### Para el asistente

| Pieza | Dónde | En qué fijarse |
|---|---|---|
| Lector OBD por Bluetooth (opcional) | [Amazon: Nexas NexLink](https://www.amazon.es/s?k=nexas+nexlink+obd2+bluetooth&tag=knightcorpos-21) · [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) | El NexLink es el probado. Solo Model S y X hasta 2021 |
| Cable del conector de diagnóstico del Model S/X a OBD2 | [Amazon](https://www.amazon.es/s?k=tesla+model+s+x+obd2+cable+diagnostico&tag=knightcorpos-21) | El mismo que pide Scan My Tesla. Cambia según el año del coche: díselo al vendedor |

### Para PrexPilot

| Pieza | Dónde | En qué fijarse |
|---|---|---|
| Red Panda | [konik.ai](https://konik.ai/shop/red-panda/) (envía desde la UE) · [comma.ai](https://comma.ai/shop/red-panda) (EE. UU.) | Es la probada. Trae el cable USB-A a USB-A |
| Arnés Tesla Model S PreAP | [konik.ai](https://konik.ai/shop/tesla-preap-harness/) | Solo si tu conector OBD tiene los pines 1 y 9 |
| Cable USB-C a USB-C, corto | [konik.ai](https://konik.ai/shop/usb-c-cable/) | Va del arnés a la panda |
| Huawei P30 reacondicionado | [Back Market](https://www.backmarket.es/es-es/search?q=huawei%20p30) · [Amazon](https://www.amazon.es/s?k=huawei+p30+reacondicionado&tag=knightcorpos-21) | El P30 normal es el probado, no el Lite |
| Cable USB-A a USB-C, de datos | [Amazon](https://www.amazon.es/s?k=cable+usb+a+usb+c+datos+corto&tag=knightcorpos-21) | Une la panda con el móvil |
| Adaptador USB-C con USB-A y entrada de corriente (opcional) | [Amazon: el nuestro](https://link.amazon/B0hGKNjmL) | Une móvil, panda y corriente. Que ponga **OTG** y **carga PD** a la vez. Lee antes el aviso de abajo |
| Cargador de mechero USB-C de 100 W (opcional) | [Amazon: el nuestro, de 6 puertos](https://link.amazon/B0hfOCrUc) | Carga rápido el móvil, pero **solo con la panda desconectada**. Con ella conectada, el coche nos hacía cosas raras: lee el aviso de abajo |
| Soporte de ventosa para el parabrisas | [Amazon: el nuestro, un Coolpow magnético](https://link.amazon/B00zjO9Nc) | Vale cualquiera que quede firme. En uno magnético, un móvil sin MagSafe, como el P30, necesita un aro o una funda con imán |

**Dónde poner el móvil.** Horizontal, con la cámara mirando al frente y lo **más centrado posible** en el parabrisas. Nosotros lo tenemos justo a la derecha del retrovisor, bajo su borde inferior: no tapa la vista, y la cámara queda a unos 10 cm del centro. Limpia el cristal, aprieta bien la ventosa y no lo muevas después: si se mueve, hay que volver a calibrar.

> [!WARNING]
> **Cargador y panda a la vez.** En nuestro coche, con el cargador de mechero, el adaptador y la panda conectados, el coche dejó de detectar la llave y bloqueó las ventanillas hasta que desenchufamos. No sabemos seguro la causa. Desde entonces conectamos el móvil **directamente a la panda**. Así el móvil no se carga en marcha: sal con la batería llena y, para cargarlo en el coche, desconecta antes la panda.
>
> En las primeras pruebas deja **una ventanilla abierta** y no te alejes del coche.

Las dos piezas propias de PrexPilot, la panda y el arnés, costaban unos 130 € más el envío en diciembre de 2026.

## Si te atascas

Copia el mensaje que ves y cuéntalo en [Issues](../../../issues), con tu sistema y tu gráfica. **Borra antes** claves, direcciones, el número de bastidor y nombres.

El detalle de cada pieza está en el [manual](MANUAL.md).
