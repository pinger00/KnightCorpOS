"""Los módulos que trae el USB de Knight OS: los apunta su instalar.sh, porque apt solo ve el USB mientras instala."""


def modulos_del_usb(ruta='/etc/knightos/modulos-usb'):
    try:
        with open(ruta, encoding='utf-8') as f:
            return set(f.read().split())
    except OSError:
        return set()
