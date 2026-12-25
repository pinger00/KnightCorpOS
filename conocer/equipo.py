"""Qué hardware hay y para qué sirve: este ordenador, el móvil de PrexPilot, la panda y el lector OBD. Solo lee.

Cada pieza sale como {id, estado, valor, porque}: bien (probado o de sobra), quiza (debería valer, sin probar), no, falta.
«Probado» quiere decir probado de verdad por este proyecto; lo demás no se da por bueno."""
import ctypes, fcntl, glob, os, re, shutil, struct, subprocess, sys

sys.path.append(os.path.join(os.path.dirname(os.path.dirname(os.path.realpath(__file__))), 'lib'))
import navegador

PANDAS = {1: 'White Panda', 2: 'Grey Panda', 3: 'Black Panda', 4: 'Comma Pedal', 5: 'Uno', 6: 'Dos', 7: 'Red Panda', 8: 'Red Panda v2', 9: 'Tres (comma 3X)', 10: 'Cuatro (comma four)'}
VENDEDORES = ('bbaa', '3801')
PAQUETES_HEALTH = {16: 58, 18: 59}     # los formatos que PrexPilot sabe leer
MOVILES_PROBADOS = {'ELE-L29': 'Huawei P30', 'ELE-L09': 'Huawei P30', 'ELE-L04': 'Huawei P30', 'ELE-AL00': 'Huawei P30', 'VOG-L29': 'Huawei P30 Pro', 'VOG-L09': 'Huawei P30 Pro', 'VOG-L04': 'Huawei P30 Pro', 'VOG-AL00': 'Huawei P30 Pro'}
OBD = re.compile(r'obd|elm ?327|v-?link|vgate|nexlink|veepeak|icar', re.I)


def cmd(args, t=12):
    try:
        r = subprocess.run(args, capture_output=True, text=True, errors='replace', timeout=t); return r.stdout.strip() if r.returncode == 0 else ''
    except (OSError, subprocess.SubprocessError):
        return ''


def dato(i, estado, valor='', porque=''):
    return {'id': i, 'estado': estado, 'valor': valor, 'porque': porque}


# ------------------------------------------------------------------------------------------ este ordenador
def ordenador(info, componentes):
    """Cada componente del asistente, con lo que pide (conf/modulos.json) frente a lo que hay."""
    g = info.get('gpu') or {}; vram = g.get('memoria_gb', 0); otra = '' if g else otra_grafica()
    out = [dato('cpu', 'bien' if info['nucleos'] >= 4 else 'quiza', f"{info['cpu']} · {info['nucleos']} hilos"), dato('ram', 'bien' if info['ram_gb'] >= 15 else 'quiza' if info['ram_gb'] >= 7 else 'no', f"{info['ram_gb']} GB"),
           dato('grafica', 'bien' if vram >= 12 else 'quiza' if vram >= 6 else 'no', f"{g['nombre']} · {vram} GB" if g else otra, '' if g else 'solo_nvidia' if otra else 'sin_grafica'),
           dato('disco', 'bien' if info['disco_libre_gb'] >= 100 else 'quiza' if info['disco_libre_gb'] >= 30 else 'no', f"{info['disco_libre_gb']} GB")]
    piezas = []
    for c in componentes:
        falta = ['grafica'] * (c.get('gpu', 0) > vram) + ['ram'] * (c.get('ram', 0) > info['ram_gb'] + 1) + ['disco'] * (c.get('gb', 0) > info['disco_libre_gb'])
        piezas.append({'id': c['id'], 'titulo': c['titulo'], 'estado': 'no' if falta else 'bien', 'falta': falta})
    return {'datos': out, 'piezas': piezas}


def otra_grafica():
    for l in cmd(['lspci']).splitlines():
        if re.search(r'VGA|3D controller|Display', l): return re.sub(r'\s*\(rev.*', '', l.split(': ', 1)[-1])[:70]
    return ''


# ------------------------------------------------------------------------------------------ el móvil
def _adb(serie, orden, t=15): return cmd(['adb', '-s', serie, 'shell', orden], t)


def moviles():
    out = []
    for l in cmd(['adb', 'devices', '-l'], 20).splitlines():
        m = re.match(r'(\S+)\s+(device|unauthorized|offline|no permissions)\b', l)
        if m and not l.startswith('List of'): out.append({'serie': m[1], 'estado': m[2]})
    return out


def movil(serie):
    guion = ('for p in ro.product.manufacturer ro.product.model ro.build.version.release ro.build.version.sdk ro.product.cpu.abilist64 ro.board.platform; do getprop $p; done; echo ==; grep MemTotal /proc/meminfo; echo ==; '
             'pm list features; echo ==; ls /system/vendor/lib64/libOpenCL.so /vendor/lib64/libOpenCL.so /system/lib64/libOpenCL.so /vendor/lib64/egl/libGLES_mali.so /system/vendor/lib64/egl/libGLES_mali.so 2>/dev/null; echo ==; '
             'df /data | tail -1; echo ==; dumpsys package fyi.knightcorp.prexpilot | grep -m1 versionName; echo ==; dumpsys sensorservice | grep -iE "gyroscope" | head -3; echo ==; dumpsys bluetooth_manager | grep -iE "obd|elm|link|vgate" | head -20; echo fin')
    t = [x.strip('\n') for x in re.split(r'(?m)^==$', _adb(serie, guion, 30).replace('\r', ''))]      # una parte puede venir vacía
    if len(t) < 8: return None
    pr = (t[0].split('\n') + [''] * 6)[:6]; caract = t[2]; gb = (int((re.search(r'(\d+)', t[1]) or [0, 0])[1]) / 1048576)
    try: sdk = int(pr[3])
    except ValueError: sdk = 0
    probado = MOVILES_PROBADOS.get(pr[1].strip()); tiene = lambda f: f'feature:{f}' in caract
    libre = 0
    n = t[4].split()
    if len(n) >= 4 and n[3].isdigit(): libre = int(n[3]) / 1048576
    out = [dato('modelo', 'bien' if probado else 'quiza', f'{pr[0]} {pr[1]}' + (f' ({probado})' if probado else ''), '' if probado else 'sin_probar'),
           dato('android', 'bien' if sdk >= 26 else 'quiza' if sdk >= 24 else 'no', f'Android {pr[2]}', '' if sdk >= 24 else 'android_viejo'),
           dato('procesador', 'bien' if 'arm64-v8a' in pr[4] else 'no', pr[5] or pr[4], '' if 'arm64-v8a' in pr[4] else 'no_64'),
           dato('grafica_movil', 'bien' if t[3].strip() else 'no', 'OpenCL' if t[3].strip() else '', '' if t[3].strip() else 'sin_opencl'),
           dato('memoria', 'bien' if gb >= 5.3 else 'quiza' if gb >= 3.5 else 'no', f'{gb:.0f} GB'),
           dato('usb', 'bien' if tiene('android.hardware.usb.host') else 'no', '', '' if tiene('android.hardware.usb.host') else 'sin_usb'),
           dato('camara', 'bien' if tiene('android.hardware.camera') else 'no', ''),
           dato('giroscopio', 'bien' if tiene('android.hardware.sensor.gyroscope') or t[6].strip() else 'no', ''),
           dato('gps', 'bien' if tiene('android.hardware.location.gps') else 'no', ''),
           dato('espacio', 'bien' if libre >= 20 else 'quiza' if libre >= 6 else 'no', f'{libre:.0f} GB')]
    v = re.search(r'versionName=(\S+)', t[5]); out.append(dato('prexpilot', 'bien' if v else 'falta', v[1] if v else ''))
    lector = next((m[0] for l in t[7].splitlines() for m in [OBD.search(l)] if m), '')
    return {'datos': out, 'obd': lector, 'prexpilot': bool(v), 'veredicto': 'no' if any(x['estado'] == 'no' for x in out) else 'bien' if probado else 'quiza'}


# ------------------------------------------------------------------------------------------ la panda (solo lecturas)
def _control(ruta, tipo, peticion, valor, largo):
    b = ctypes.create_string_buffer(largo); fd = os.open(ruta, os.O_RDWR)      # el núcleo lo pide así también para leer
    try:
        q = bytearray(struct.pack('@BBHHHIP', tipo, peticion, valor, 0, largo, 500, ctypes.addressof(b)))
        n = fcntl.ioctl(fd, 3 << 30 | len(q) << 16 | ord('U') << 8, q)      # USBDEVFS_CONTROL
        return b.raw[:n]      # después, no en la misma línea: si no, se copia el hueco aún vacío
    finally:
        os.close(fd)


def _lee_usb(ruta, peticion, largo):
    """Una lectura de la panda. 0xC0 = del aparato al ordenador: por aquí no se le puede mandar ni cambiar nada."""
    if peticion not in (0xC1, 0xD2, 0xD6, 0xDD): raise ValueError('solo lecturas')
    return _control(ruta, 0xC0, peticion, 0, largo)


def pandas_windows():
    """El Linux de dentro de Windows no ve los USB: Windows sí dice qué panda hay y su número, aunque no su versión."""
    exe = next(iter(glob.glob('/mnt/*/[Ww][Ii][Nn][Dd][Oo][Ww][Ss]/[Ss]ystem32/WindowsPowerShell/v1.0/powershell.exe')), '')
    if not exe: return []
    t = navegador.leer_windows(exe, ['-NoProfile', '-Command', 'Get-PnpDevice -PresentOnly | ForEach-Object { $_.InstanceId }'])
    series = sorted({m[1].lower() for m in re.finditer(r'(?im)^USB\\VID_(?:BBAA|3801)&PID_DDC[0-9A-F]\\([0-9A-F]{24})\s*$', t)})
    return [{'serie': s, 'datos': [dato('panda', 'quiza', '', 'desde_windows')], 'veredicto': 'quiza'} for s in series]


def pandas(raiz='/sys/bus/usb/devices', leer=_lee_usb):
    if raiz == '/sys/bus/usb/devices' and navegador.en_wsl(): return pandas_windows()
    out = []
    for d in sorted(glob.glob(raiz + '/*')):
        t = lambda f: (open(os.path.join(d, f)).read().strip() if os.path.exists(os.path.join(d, f)) else '')
        try: ven, pid = t('idVendor'), t('idProduct')
        except OSError: continue
        if ven not in VENDEDORES or pid[:3] not in ('ddc', 'dde'): continue
        serie = t('serial'); x = {'serie': serie, 'datos': []}; out.append(x)
        if pid[:3] == 'dde':       # arranque de recuperación: ni se la configura ni se le graba nada
            x['datos'].append(dato('panda', 'no', '', 'recuperacion')); x['veredicto'] = 'no'; continue
        ruta = f"/dev/bus/usb/{int(t('busnum') or 0):03d}/{int(t('devnum') or 0):03d}"
        try:
            tipo = leer(ruta, 0xC1, 64); fw = leer(ruta, 0xD6, 64).split(b'\0')[0].decode('ascii', 'replace').strip(); ver = leer(ruta, 0xDD, 3)
        except PermissionError:
            x['datos'].append(dato('panda', 'quiza', '', 'sin_permiso')); x['veredicto'] = 'quiza'; continue
        except (OSError, ValueError):
            x['datos'].append(dato('panda', 'quiza', '', 'no_contesta')); x['veredicto'] = 'quiza'; continue
        n = tipo[0] if tipo else 0; h = ver[0] if len(ver) == 3 else 0; can = ver[1] if len(ver) == 3 else 0
        x['datos'].append(dato('panda', 'bien' if n == 7 else 'no' if n == 4 else 'quiza', PANDAS.get(n, f'tipo {n}'), '' if n == 7 else 'es_pedal' if n == 4 else 'sin_probar'))
        vale = h in PAQUETES_HEALTH and can == 4
        x['datos'].append(dato('firmware', 'bien' if vale else 'no', fw, '' if vale else 'otro_firmware'))
        if vale:
            try: s = leer(ruta, 0xD2, PAQUETES_HEALTH[h])
            except OSError: s = b''
            if len(s) == PAQUETES_HEALTH[h]:
                v = struct.unpack_from('<I', s, 4)[0] / 1000; x['datos'].append(dato('corriente', 'bien' if v >= 11.8 else 'quiza', f'{v:.1f} V', '' if v >= 11.8 else 'sin_coche'))
        x['veredicto'] = 'no' if any(z['estado'] == 'no' for z in x['datos']) else 'quiza' if any(z['estado'] == 'quiza' and z['id'] != 'corriente' for z in x['datos']) else 'bien'
    return out


def lector_obd():
    """Un lector emparejado con este ordenador; el nombre basta (no se guarda ninguna dirección)."""
    for l in (cmd(['bluetoothctl', 'devices'], 2)      # sin Bluetooth no contesta nunca
              if shutil.which('bluetoothctl') else '').splitlines():
        n = l.split(' ', 2)[-1]
        if OBD.search(n): return n[:40]
    return ''
