# PrexPilot

Castellano · [English](README.en.md)

Ayuda a la conducción para un Tesla Model S **sin Autopilot**, en un móvil Android colocado en el parabrisas y conectado al coche con una panda.
El móvil ve la carretera, calcula por dónde ir y mueve el volante dentro de los límites de la dirección del coche.

> [!CAUTION]
> **PELIGRO DE MUERTE.** Es una ayuda, no un coche autónomo. Conduces siempre tú: manos en el volante y vista en la carretera. Puede equivocarse o soltarse
> en cualquier momento. Parchear la dirección puede dejarla inservible. No apto para vías abiertas. **Lee [los riesgos y límites](PELIGRO.md) antes de empezar.**

## Qué está probado y qué no

- Probado en carretera con **un solo coche**, un Model S de antes de Autopilot, y un Huawei P30 Pro.
- Esta versión para cualquiera (con el asistente que comprueba el coche y programa la panda y la dirección paso a paso) está probada con simuladores del
  coche, la panda y la dirección. **Todavía no se ha usado en un coche real.**
- **No mira a los lados.** Antes de cambiar de carril: mira, pon el intermitente, vuelve a mirar y solo entonces da un tirón pequeño al volante hacia
  ese lado. Sin mirar tú, cambia aunque venga un coche. [Paso a paso](../../blob/main/docs/EMPIEZA-AQUI.md#cambiar-de-carril).
- El asistente se para si el coche no es el esperado. En otros modelos, otros años o con Autopilot no está probado.

## Empezar

1. En el ordenador, «Conocer mi coche» (viene con [el instalador](../../tree/main)) comprueba qué tienes y qué falta.
2. Instala la app en el móvil del coche. Muestra sus textos y habla en el idioma del móvil: español si está en español; si no, inglés.
3. El asistente de la app guía el resto. Guarda el programa original de la dirección antes de cambiar nada y sabe devolverlo.

## Compilar y probar

Cómo se compila: [`COMPILAR.md`](COMPILAR.md). Las pruebas están en `evals/`: `epas/` y `panda-emulada/` simulan la dirección y la panda;
`nap-control/` compara el control, paso a paso, con NotAutopilot.

## De dónde viene

[flowpilot](README.flowpilot.md) (Flowdrive), [openpilot](https://github.com/commaai/openpilot) (comma.ai) y [NotAutopilot](https://notautopilot.com).
Todas las fuentes, en los agradecimientos del manual del instalador.
