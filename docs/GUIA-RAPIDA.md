# Guía rápida: habla con tu coche

[English](QUICK-START.md) · [Guía completa](EMPIEZA-AQUI.md)

Lo mínimo para probarlo en tu ordenador. No hace falta el coche ni comprar piezas.

| Para… | Necesitas |
|---|---|
| **Hablar con él** (esta guía) | Un ordenador con Windows 10/11, Debian 13 o Ubuntu |
| **Llevarlo en el coche** | Lo anterior, encendido en casa, y un móvil Android |
| **PrexPilot:** dirigir el coche y control de velocidad adaptativo | Un Model S de 2012 a 2014 sin Autopilot, un móvil aparte, una panda y su cableado. **Mueve el volante y no frena por ti:** es software experimental, solo para circuito cerrado. [Lee esto antes](EMPIEZA-AQUI.md#7-prexpilot) |

## 1. Bájate esto

- **Windows:** [KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip). Clic derecho → **Extraer todo**, y doble clic en **Instalar en Windows.cmd**. Si Windows lo frena: **Más información → Ejecutar de todas formas**.
- **Linux:** [KnightOS.deb](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb). En una terminal, en la carpeta de la descarga, y después abre **Knight OS · Instalar módulos**:

```bash
sudo apt update && sudo apt install -y ./KnightOS.deb
```

## 2. Configura esto

| Tu gráfica | Qué te hace falta |
|---|---|
| NVIDIA de 12 GB o más | Su [controlador](https://www.nvidia.com/es-es/drivers/). Ninguna clave |
| Otra más pequeña, de otra marca o ninguna | Una sola clave, la de [OpenAI](https://platform.openai.com/api-keys), con saldo. Se paga por uso; no vale la suscripción de ChatGPT. Así no tiene memoria |

En el asistente que se abre:

1. **Componentes:** deja lo que viene marcado.
2. **Servicios:** tu nombre, el de tu coche, por dónde te mueves y, si te hace falta, la clave de OpenAI. Lo demás puede quedarse vacío.
3. **Tus datos:** deja «Instalación nueva».
4. **Contraseñas:** la de tu ordenador y una nueva para entrar. Apúntala.
5. **Instalar.** Sin NVIDIA, unos 10 minutos. Con NVIDIA baja muchos gigas: déjalo solo.

## 3. Háblale

1. Pulsa **Abrir PREX** y escribe tu contraseña nueva.
2. Da permiso al micrófono.
3. Di el nombre de tu coche y una pregunta: «Kira, ¿quién eres?».

**Si te contesta, ya está.** Si no, mira [qué puede ser](EMPIEZA-AQUI.md#5-comprueba-que-funciona).

En **Knight OS · Panel de control** ves tus equipos y qué funciona en cada uno. Con un solo ordenador también vale:

![El panel de control, con dos ordenadores y un móvil de ejemplo](img/panel.jpg)

## ¿Te ha gustado?

- [Llévalo al coche](EMPIEZA-AQUI.md#6-llévalo-al-coche), con un móvil Android.
- Que sepa la batería y los viajes: [pon la clave de Tessie](EMPIEZA-AQUI.md#2-consigue-las-claves).
