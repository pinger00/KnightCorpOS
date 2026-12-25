# KnightCorp Core: el servidor

Castellano · [English](README.en.md)

El asistente que habla contigo en el coche. Lleva el nombre que le pongas a tu coche; dentro del código se llama «PREX».

- Conversación por voz con tres personalidades (KITT, KARR y la propia), con un modelo local en LM Studio o con Claude por internet.
- Memoria propia, que empieza vacía, y las historias de la serie (repositorio `atlas-recuerdos`).
- Avisos de la ruta: tráfico, radares, límites, aparcamiento.
- **Guardián** (`guardian/`): el estado del coche, sus tendencias y un informe en PDF. Informa; no manda nada al coche.
- El salpicadero y el voicebox para la pantalla del Tesla.

## Instalarlo

Lo normal es usar el instalador ([`main`](../../tree/main)): prepara Python, los modelos y los servicios, y pregunta el nombre
del coche, el tuyo y tus claves.

A mano, en Linux con Python 3.11 o superior:

```bash
./install.sh
cp .env.example .env    # contraseña, claves y servicios; cada opción está explicada ahí
./exec.sh
```

Se abre en la dirección que escribe al arrancar. En `/nombre` se ajusta cómo se pronuncia y cómo se oye el nombre del coche.

## Dónde está cada cosa

| Carpeta | Qué hay |
|---|---|
| `app/` | el servidor (Flask), las páginas y las voces de muestra |
| `app/idiomas/`, `app/static/idioma-en.js` | los idiomas: lo que dice y entiende, y las páginas |
| `guardian/` | Guardián, un servicio aparte que solo escucha en este equipo |
| `tts/` | la voz clonada (VoxCPM2), otro servicio |
| `prototipos/salpicadero/` | de donde sale el salpicadero: se cambia aquí y se pasa `construir.py` |
| `tools/` | utilidades: frases grabadas, repetir conversaciones, emparejar un móvil |
| `tests/`, `guardian/tests/` | las pruebas |

Lo tuyo (nombre, contraseñas, recuerdos, viajes) se guarda en `../server-data` y en `.env`, nunca en el repositorio.

## Probar

```bash
.venv/bin/python -m pytest -q tests
(cd guardian && ../.venv/bin/python -m pytest -q tests)
node --test tests/*.cjs
```

La seguridad de la entrada está en [`docs/SEGURIDAD_LOGIN.md`](docs/SEGURIDAD_LOGIN.md) y las licencias de terceros en
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). Los proyectos en los que se apoya, enlazados: [en la portada](../../tree/main#gracias).
