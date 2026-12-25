from pon import *
import hashlib,re
FW='/sdcard/flowpilot/'; SER='101112131415161718191a1b'
def recibo(**k): sh("printf '%s' > %sepas-recibo; printf si > %sepas-pantalla"%('\\n'.join(f'{a}={b}' for a,b in k.items())+'\\n',FW,FW))
SALTA=('Salir','Atrás','Ver el registro','Volver a la dirección original')
def paso(meta,seg=900):
    """Lee la pantalla y pulsa el botón principal, como quien sigue las instrucciones, hasta ver «meta»."""
    t0=time.time(); ult=''
    while time.time()-t0<seg:
        n=[x for x in nodos() if x[2]!='WebView']; txt=[x[0] for x in n]; v=' | '.join(x for x in txt if not x.startswith('Batería') and not re.match(r'\d+:\d+|Tiempo',x)); corto=re.sub(r'\d+ min|\d+ s|\d+:\d\d','',v)
        if corto!=ult: print(f'{time.time()-t0:6.1f} {v[:330]}',flush=True); ult=corto
        if any(m in v for m in meta): return v
        if 'PrexPilot to' in v: toca('OK',True)
        else:
            b=[x for x in n if x[2]=='Button' and x[0] not in SALTA and x[4]=='true']
            if b:
                x=b[-1] if 'Sí' in txt else b[0]
                if 'Sí' in txt: x=[y for y in b if y[0]=='Sí'][0]
                X,Y=(x[1][0]+x[1][2])//2,(x[1][1]+x[1][3])//2
                sh(f'input swipe {X} {Y} {X} {Y} 3500' if 'Mantén' in x[0] else f'input tap {X} {Y}')
        time.sleep(1.2)
    print('SE ACABA EL TIEMPO'); return ''
