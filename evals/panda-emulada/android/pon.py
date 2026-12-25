import sys,time; from ui import *
def mantiene(t,ms=3500):
    for n in reversed(nodos()):
        if t.lower() in n[0].lower() and n[2]!='WebView': b=n[1]; x,y=(b[0]+b[2])//2,(b[1]+b[3])//2; sh(f'input swipe {x} {y} {x} {y} {ms}'); return True
    return False
def sigue(seg,espera_ok=0,fin=None):
    """Mira la pantalla y acepta los permisos (tras espera_ok s) hasta fin o que acabe el tiempo."""
    t0=time.time(); ult=''; p=0
    while time.time()-t0<seg:
        n=nodos(); v=' | '.join(x[0] for x in n if x[2]!='WebView')
        if v!=ult: print(f'{time.time()-t0:5.1f}',v,flush=True); ult=v
        if 'PrexPilot to' in v: time.sleep(espera_ok); toca('OK',True); p+=1
        elif fin and any(f in v for f in fin): return v,p
    return ult,p
if __name__=='__main__':
    print(mantiene('Mantén pulsado')); print(sigue(90,float(sys.argv[1]) if len(sys.argv)>1 else 0,['Siguiente','Seguir','Reintentar','Volver a','Probar'])[1],'permisos'); print(usb('estado'))
