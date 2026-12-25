import re
from pon import *
def vias():
    v=ver(); return [x for x in v if x not in('Salir',) and not x.startswith(('Paso','Batería'))]
def empieza():
    """Deja la app en la pantalla que dice qué lleva la panda."""
    for _ in range(12):
        n=nodos(); v=' | '.join(x[0] for x in n)
        if 'PrexPilot to' in v: toca('OK',True)
        elif 'Mantén pulsado' in v or 'Volver al programa' in v: return v
        elif 'Ya está conectada' in v: toca('Ya está conectada')
        else:
            for b in ('Siguiente','Probar otra vez','Reintentar','Volver a mirar','Seguir','Entendido','Mirar otra vez'):
                if toca(b): break
        time.sleep(1.5)
    return ' | '.join(ver())
def programa(): return re.search(r'programa=(\w+)',usb('estado'))[1]
if __name__=='__main__':
    print('pantalla:',vias())
    print('mantiene volver', mantiene('Volver al programa')); print(sigue(120,8,['Mantén pulsado','La panda está','otra vez'])); print(usb('estado'))
