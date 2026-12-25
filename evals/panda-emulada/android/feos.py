from recorre import *
E=['adb','-s',S]
def estado(): return usb('estado')
def bien(q):
    e=estado(); ok='borrados=[0,' in e and re.search(r'borrados=\[0, \d+, 0, 0, 0, 0, 0, 0\] mal=0 error=$',e); print('   ',q,'|',programa(),'| solo su sector y sin fallos' if ok else 'MAL '+e,flush=True); return ok
def graba(): empieza(); return mantiene('Mantén pulsado') or mantiene('Volver al programa')
def corre(seg=100,cancela=0,cada=0):
    """Hasta que la app diga cómo ha acabado. cancela: cuántas ventanas se cancelan antes de aceptar."""
    t0=time.time(); vis=[]
    while time.time()-t0<seg:
        n=nodos(); v=' | '.join(x[0] for x in n if x[2]!='WebView')
        if 'PrexPilot to' in v:
            if cancela: cancela-=1; toca('CANCEL',True)
            else: toca('OK',True)
        elif 'Poniendo' not in v and 'Mirando' not in v and v:
            return v.split(' % | ')[-1]
        time.sleep(.4)
    return 'SE ACABA EL TIEMPO: '+v
casos=sys.argv[1:]
if 'cancela' in casos:
    print('Cancelar 3 ventanas a mitad'); graba(); print('   ',corre(150,3)); bien('cancela')
if 'casa' in casos:
    print('Salir a inicio a mitad y volver'); graba(); time.sleep(4); sh('input keyevent HOME'); time.sleep(6); sh('am start -n fyi.knightcorp.prexpilot/ai.flow.android.can.EpasActivity'); time.sleep(2); print('   ',corre()); bien('casa')
if 'atras' in casos:
    print('Botón atrás a mitad y volver'); graba(); time.sleep(3); 
    for _ in range(3): sh('input keyevent BACK'); time.sleep(.7)
    sh('am start -n fyi.knightcorp.prexpilot/ai.flow.android.can.EpasActivity'); time.sleep(2); print('   ',corre()); bien('atras')
if 'mata' in casos:
    print('Android mata la app a mitad'); graba(); t=time.time()
    while time.time()-t<60 and int(re.search(r'ordenes=(\d+)',estado())[1])%166<40: 
        if any('PrexPilot to' in x for x in ver()): toca('OK',True)
        time.sleep(.05)
    sh('am force-stop fyi.knightcorp.prexpilot'); print('    tras matarla:',programa(),estado()[:60]); time.sleep(1); usb('desenchufa'); time.sleep(1); usb('enchufa'); time.sleep(3)
    sh('am start -n fyi.knightcorp.prexpilot/ai.flow.android.can.EpasActivity'); time.sleep(4); toca('Ya está conectada'); print('   ',corre()); graba(); print('   ',corre()); bien('mata')
for c in casos:
    m=re.match(r'corte(\d+)(antes|medio|despues)$',c)
    if m:
        print('Cable fuera en la orden',m[1],m[2]); empieza(); usb(f'corte {m[1]} {m[2]}'); graba(); print('   ',corre()); print('    queda:',programa(),'| cortado:','enchufada=0' in estado())
        usb('corte -1 no'); usb('enchufa'); time.sleep(3); empieza(); print('    al enchufarla:',vias()[:2]); mantiene('Mantén pulsado') or mantiene('Volver al programa'); print('   ',corre()); bien(c)
