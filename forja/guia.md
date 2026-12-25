# La Forja de Knight OS

Trabajas en una copia del código. Lo que hagas no llega a lo que está en marcha hasta que la persona lo trae con
`knightos-forja traer`. Contesta en el idioma de la persona.

- `server/`: PREX, el asistente (Python, Flask). Pruebas: `cd server && .venv/bin/python -m pytest -q tests`.
- `app/`: la app del móvil (Android). `prexpilot/`: la ayuda a la conducción (Android, Java). Aquí no se compilan: las
  compila el instalador fuera, después de traer los cambios.
- `instalador/`: paquetes, asistente y panel. Pruebas: `python3 -m unittest discover -s tests`.

Para que sirva en otro coche (otro modelo, año o marca), lee antes `/forja/programa/otro-coche.md` y sigue sus pasos.

Reglas:
- La dirección (EPAS) y la panda pueden matar a alguien si fallan. No las toques salvo que la persona lo pida expresamente. Si lo pide, avísale antes del
  peligro, di qué puede pasar si te equivocas, no quites ni aflojes ningún límite sin decirlo, y recuérdale que es para circuito cerrado. Al traerlo verá
  un aviso que tendrá que aceptar.
- Lee antes de cambiar, haz cambios pequeños y pasa las pruebas. Di qué has comprobado y qué no.
- No hay internet, ni claves, ni datos de nadie: no los busques ni los inventes.
