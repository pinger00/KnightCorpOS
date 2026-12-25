"""El asistente entero contra un coche inventado: asistente.py <lectura original> <16 primeros de la huella esperada>"""
from wizard import *
print(toca('Sí, es mi panda')); time.sleep(3); print(ver()[-3:])
print(sh('cat /sdcard/flowpilot/panda-lista /sdcard/flowpilot/can-grabar'))
recibo(panda=SER,coche='bien'); usb('alcoche 1'); 
paso(['Guarda la copia','Me he parado','No sigas','otro programa'],540); print(usb('coche'))
print(sh('ls -la /sdcard/Download/prexpilot/epas-backup'))
h=sh("sha256sum /sdcard/Download/prexpilot/epas-backup/*.bin | cut -c1-64 | sort -u").split(); print(len(h),'copia distinta;','igual a la original' if h[0]==hashlib.sha256(open(sys.argv[1],'rb').read()).hexdigest() else 'MAL')
recibo(panda=SER,coche='bien',copia=h[0])
assert sys.argv[2] in usb('coche'), 'lo escrito no es lo esperado'
print('--- algo va mal: volver a la original'); paso(['¿El cuadro está sin'],60); toca('No',True); time.sleep(2); print(ver()[1:]); print(toca('Volver a la dirección original')); time.sleep(2)
paso(['Dirección original | Escrita','Me he parado','Para aquí','se ha cortado'],400); print(usb('coche'))
print('--- cable fuera a mitad de escribir la dirección'); usb('alcoche 1 500'); print(usb('coche'))
paso(['se ha cortado','Dirección cambiada','Para aquí','No sigas'],420); print('queda:',usb('coche')[:120]); print(usb('estado')[:60])
print('--- se vuelve a enchufar'); usb('alcoche 1'); usb('enchufa'); time.sleep(4)
v=paso(['Dirección original | Escrita','Para aquí','No sigas'],420); print('queda:',usb('coche')[:120])
print(sh('ls /sdcard/flowpilot; ls /sdcard/Download/prexpilot/epas | tail -12'))
assert 'lleva original' in usb('coche')
