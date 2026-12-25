"""Maneja la app en el Android emulado mirando solo lo que hay en pantalla, como una persona."""
import re,subprocess,sys,time,html,socket
S='emulator-5570'
def sh(c,t=60): return subprocess.run(['adb','-s',S,'shell',c],capture_output=True,text=True,timeout=t).stdout
def nodos():
    for _ in range(4):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
        if '<node' in x: break
        time.sleep(.5)
    r=[]
    for m in re.finditer(r'<node ([^>]*?)/?>',x):
        a=dict(re.findall(r'([\w-]+)="([^"]*)"',m[1])); t=html.unescape(a.get('text') or a.get('content-desc') or '').strip()
        b=[int(v) for v in re.findall(r'-?\d+',a['bounds'])]
        if t and b[3]>b[1]: r.append((t,b,a.get('class','').split('.')[-1],a.get('package',''),a.get('enabled')))
    return r
def ver(): return [n[0] for n in nodos() if n[2]!='WebView']
def toca(t,exacto=False):
    for n in reversed(nodos()):
        if (n[0].lower()==t.lower() if exacto else t.lower() in n[0].lower()) and n[2]!='WebView':
            b=n[1]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); return True
    return False
def usb(o,p=3241):
    with socket.create_connection(('127.0.0.1',p)) as c: c.sendall((o+'\n').encode()); return c.makefile().readline().strip()
if __name__=='__main__':
    for a in sys.argv[1:]:
        if a.startswith('t:'): print('TOCA',a[2:],toca(a[2:]))
        elif a.startswith('s:'): time.sleep(float(a[2:]))
        elif a.startswith('u:'): print('USB',usb(a[2:]))
        elif a=='v': print(' | '.join(ver()))
