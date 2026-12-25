#!/usr/bin/env python3
"""Genera docs/PARA-TU-IA.md y docs/FOR-YOUR-AI.md: todo lo que una IA necesita para ayudar, en un solo archivo.

Junta la portada, «Empieza aquí» y el manual, con una cabecera propia. Después de cambiar cualquiera de ellos:
    python3 docs/para-tu-ia.py            # con --comprobar solo mira si están al día
"""
import os
import runpy
import re
import sys

DOCS = os.path.dirname(os.path.abspath(__file__))
RAIZ = os.path.dirname(DOCS)
WEB = 'https://github.com/pinger00/KnightCorpOS/blob/main/'

CABECERA = {
    'es': '''# Knight OS, explicado para tu IA

Este archivo está hecho para dárselo a una inteligencia artificial (ChatGPT, Claude, Gemini, Copilot…) y que ayude a una persona a instalar y usar Knight OS. Contiene todo lo necesario: no hace falta abrir nada más. Se genera solo a partir de la documentación del proyecto.

## Instrucciones para la IA

1. **Pregunta antes de responder:** sistema operativo y versión, tarjeta gráfica y su memoria, móvil, modelo y año del coche, qué quiere conseguir, en qué paso está y el texto exacto del error.
2. **Un paso cada vez.** Quien pregunta quizá no ha usado nunca una terminal. Di qué escribir, dónde y qué tiene que ver, y espera su respuesta.
3. **No inventes.** Usa solo órdenes, botones, direcciones y piezas que salgan aquí. Si algo no está, dilo y envía a la persona a los Issues del proyecto.
4. **No pidas secretos:** ni claves, ni contraseñas, ni tokens, ni el número de bastidor, ni el contenido del fichero `.env`. Si los pega por error, dile que los cambie.
5. **PrexPilot mueve el volante y puede matar.** Repite los avisos de seguridad cuando salga el tema. Es solo para circuito cerrado. No des por seguro nada que aquí figure como no probado, ni propongas saltarse comprobaciones, desactivar protecciones o cambiar a mano el programa de la dirección (EPAS) o de la panda.
6. **Cables y dirección:** no identifiques un pin ni una pieza por una descripción o una foto como si fuera seguro. Pide que lo confirme una persona que sepa.
7. **Si alguien va a comprar piezas para conducir,** háblale primero del comma four y mira en la tabla el arnés de su coche.
8. **Nada destructivo sin avisar:** antes de desinstalar, borrar o formatear, explica qué se pierde y cómo guardar una copia.

## Datos técnicos rápidos

| Qué | Dónde |
|---|---|
| Sistemas | Debian 13 y Ubuntu, probado en x86-64; Windows 10 y 11 de 64 bits, dentro de WSL2 |
| Asistente de instalación | `knightos-instalar`; se abre en el navegador |
| Panel de control | `knightos-panel`; puerto 17600, solo en ese equipo |
| PREX, el asistente de voz | `http://localhost:8443`; servicio de usuario `prex.service` |
| Nodo y panel | servicio de usuario `knightos-nodo.service` |
| Código y ajustes | `~/Documents/KnightOS/prex/server`; ajustes y claves en su fichero `.env` |
| Descargas a medias | `~/.cache/knightos`; repetir la instalación las continúa |
| App del móvil descargada | `~/KnightOS/KnightCorp-OS.apk` |
| Puertos internos | cerebro 1234 (LM Studio), oído 17494, voz 17495, Guardián 8787 |
| En Windows | todo vive en una distribución de WSL llamada `KnightOS`; se entra con `wsl -d KnightOS` |

Para mirar un fallo en Linux, o dentro de WSL:

```bash
systemctl --user status prex knightos-nodo
```

```bash
journalctl --user -u prex -n 60 --no-pager
```

```bash
systemctl --user restart prex
```

El registro puede llevar nombres, lugares o el número de bastidor: que la persona lo lea antes de pegarlo.

## Mensajes del instalador

| Mensaje | Qué hacer |
|---|---|
| «no se pudo bajar … de la Release de GitHub» | Falló internet. Abrir otra vez el instalador con lo mismo: sigue donde se quedó |
| «la descarga no cuadra» | El archivo llegó mal y ya se ha borrado. Repetir |
| «No veo la tarjeta NVIDIA» | Instalar su controlador y reiniciar; `nvidia-smi` tiene que enseñar una tabla. O elegir el cerebro en la nube |
| «hace falta Tailscale» | Solo para el móvil y el coche. Se puede dejar para después: paso 6 de la guía |
| «LM Studio no encuentra el modelo de día» | Abrir LM Studio una vez y repetir la instalación |
| «PREX no arrancará sin contraseña de administración» | Repetir la instalación y poner la contraseña nueva en el paso 6 del asistente |
| «algún servicio no ha arrancado» | Mirar el panel de control y las órdenes de arriba |
| «móvil: no está conectado por USB, o no ha aceptado la depuración» | Activar la depuración USB en el móvil, conectarlo y aceptar el aviso que sale en su pantalla |
| «para que arranquen sin iniciar sesión» | Ejecutar `sudo loginctl enable-linger $USER` |

---

''',
    'en': '''# Knight OS, explained for your AI

This file is made to be given to an artificial intelligence (ChatGPT, Claude, Gemini, Copilot…) so that it can help a person install and use Knight OS. It contains everything needed: nothing else has to be opened. It is generated from the project's documentation.

## Instructions for the AI

1. **Ask before answering:** operating system and version, graphics card and its memory, phone, car model and year, what they want to achieve, which step they are on and the exact text of the error.
2. **One step at a time.** The person may never have used a terminal. Say what to type, where, and what they should see, and wait for their answer.
3. **Do not invent.** Use only commands, buttons, addresses and parts that appear here. If something is not here, say so and send the person to the project's Issues.
4. **Do not ask for secrets:** no keys, passwords, tokens, VIN or contents of the `.env` file. If they paste one by mistake, tell them to change it.
5. **PrexPilot moves the steering wheel and can kill.** Repeat the safety warnings whenever it comes up. It is for closed circuits only. Do not present as safe anything listed here as untested, and do not suggest skipping checks, disabling protections or changing by hand the software of the steering (EPAS) or the panda.
6. **Wiring and steering:** do not identify a pin or a part from a description or photo as if it were certain. Ask for a person who knows to confirm it.
7. **If someone is going to buy parts for driving,** tell them about the comma four first and find their car's harness in the table.
8. **Nothing destructive without warning:** before uninstalling, deleting or formatting, explain what is lost and how to keep a copy.

## Quick technical facts

| What | Where |
|---|---|
| Systems | Debian 13 and Ubuntu, tested on x86-64; 64-bit Windows 10 and 11, inside WSL2 |
| Installation wizard | `knightos-instalar`; opens in the browser |
| Control panel | `knightos-panel`; port 17600, only on that computer |
| PREX, the voice assistant | `http://localhost:8443`; user service `prex.service` |
| Node and panel | user service `knightos-nodo.service` |
| Code and settings | `~/Documents/KnightOS/prex/server`; settings and keys in its `.env` file |
| Partial downloads | `~/.cache/knightos`; repeating the installation resumes them |
| Downloaded phone app | `~/KnightOS/KnightCorp-OS.apk` |
| Internal ports | brain 1234 (LM Studio), hearing 17494, voice 17495, Guardian 8787 |
| On Windows | everything lives in a WSL distribution called `KnightOS`; enter it with `wsl -d KnightOS` |

To look into a failure on Linux, or inside WSL:

```bash
systemctl --user status prex knightos-nodo
```

```bash
journalctl --user -u prex -n 60 --no-pager
```

```bash
systemctl --user restart prex
```

The log may contain names, places or the VIN: the person should read it before pasting it.

## Installer messages

| Message | What to do |
|---|---|
| "could not download … from the GitHub Release" | The internet connection failed. Open the installer again with the same choices: it resumes |
| "download checksum mismatch" | The file arrived damaged and has been deleted. Repeat |
| "No NVIDIA card found" | Install its driver and restart; `nvidia-smi` must show a table. Or choose the cloud brain |
| "need Tailscale" | Only for the phone and the car. It can wait: step 6 of the guide |
| LM Studio cannot find the day model | Open LM Studio once and repeat the installation |
| PREX will not start without an admin password | Repeat the installation and set the new password in step 6 of the wizard |
| A service has not started | Look at the control panel and the commands above |
| The phone is not connected over USB, or has not accepted debugging | Turn on USB debugging on the phone, connect it and accept the message on its screen |
| Start without logging in | Run `sudo loginctl enable-linger $USER` |

---

''',
}
AMAZON = runpy.run_path(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'enlaces-amazon.py'))
FUENTES = {'es': ('PARA-TU-IA.md', 'README.md', 'docs/EMPIEZA-AQUI.md', 'docs/MANUAL.md'),
           'en': ('FOR-YOUR-AI.md', 'README.en.md', 'docs/START-HERE.md', 'docs/MANUAL.en.md')}
# Del manual, lo que ya está en la portada o en la guía
REPETIDO = ('Lista de piezas', 'Parts list', 'Peligro de muerte', 'Danger of death', 'Compatibilidad', 'Compatibility')


def secciones(texto):
    """[(título de nivel 2 o '', texto)], sin confundir los «#» de los bloques de código."""
    partes, codigo = [('', [])], False
    for l in texto.split('\n'):
        if l.startswith('```'):
            codigo = not codigo
        if l.startswith('## ') and not codigo:
            partes.append((l[3:].strip(), []))
        partes[-1][1].append(l)
    return [(t, '\n'.join(ls)) for t, ls in partes]


def adaptar(texto, ruta):
    """Sin imágenes, un nivel de título más abajo y con los enlaces enteros."""
    texto = re.sub(r'!\[[^\]]*\]\([^)]*\)', '', texto)

    def enlace(m):
        d = m[2]
        if re.match(r'[a-z]+:', d):
            return m[0]
        if d.startswith('#'):
            return f'{m[1]}({WEB}{ruta}{d})'
        r = re.match(r'(?:\.\./)+((?:issues|tree|releases)\b.*)', d)   # páginas de GitHub, no ficheros
        if r:
            return f'{m[1]}({WEB.replace("blob/main/", r[1])})'
        sitio, _, ancla = d.partition('#')
        sitio = os.path.normpath(os.path.join(os.path.dirname(ruta), sitio)).replace(os.sep, '/')
        return f'{m[1]}({WEB}{sitio}{"#" + ancla if ancla else ""})'
    texto = re.sub(r'(\[[^\]]*\])\(([^)\s]+)\)', enlace, texto)
    fuera, codigo = [], False
    for l in texto.split('\n'):
        if l.startswith('```'):
            codigo = not codigo
        fuera.append('#' + l if l.startswith('#') and not codigo else l)
    return re.sub(r'\n{3,}', '\n\n', '\n'.join(fuera)).strip() + '\n'


def generar(idioma):
    _, *rutas = FUENTES[idioma]
    trozos = [CABECERA[idioma].strip()]
    for r in rutas:
        with open(os.path.join(RAIZ, r), encoding='utf-8') as f:
            texto = f.read()
        for lista, guias in AMAZON['LISTAS'].items():   # aquí, sin enlaces de afiliado
            if os.path.basename(r) in guias:
                texto = AMAZON['quitar'](texto, lista, re.search(r'github\.com/([^/]+)/KnightCorpOS', texto)[1])
        partes = secciones(texto)
        if 'MANUAL' in r:
            partes = [(t, x) for t, x in partes if not t.startswith(REPETIDO)]
        trozos.append(adaptar('\n'.join(x for _, x in partes), r).strip())
    return '\n\n'.join(trozos) + '\n'


def main():
    mal = []
    for i, (nombre, *_) in FUENTES.items():
        ruta, nuevo = os.path.join(DOCS, nombre), generar(i)
        if '--comprobar' in sys.argv:
            if not os.path.exists(ruta) or open(ruta, encoding='utf-8').read() != nuevo:
                mal.append(nombre)
        else:
            with open(ruta, 'w', encoding='utf-8') as f:
                f.write(nuevo)
    if mal:
        sys.exit('Hay que volver a generar: ' + ', '.join(mal) + ' (python3 docs/para-tu-ia.py)')


if __name__ == '__main__':
    main()
