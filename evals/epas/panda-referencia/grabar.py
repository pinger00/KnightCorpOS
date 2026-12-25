"""Graba lo que manda la librería de comma (Panda.flash_static) para compararlo con PandaPrograma. Nada real."""
import os, sys
sys.path.insert(0, sys.argv[1]); from panda import Panda; from panda.python.constants import McuType
AQUI = os.path.dirname(os.path.abspath(__file__)); RAW = os.path.join(AQUI, '../../../android/res/raw')
def huella(b):      # Arrays.hashCode de Java
    h = 1
    for x in b: h = (31 * h + (x - 256 if x > 127 else x)) & 0xffffffff
    return h - (1 << 32) if h >> 31 else h
class H:
    def __init__(s): s.l = []
    def controlRead(s, t, r, v, i, n, **k): assert (t, i) == (0xC0, 0); s.l.append(f'c {r} {v} {n}'); return b'\0' * 4 + b'\xde\xad\xd0\x0d' + b'\0' * 4
    def controlWrite(s, t, r, v, i, d, **k): assert (t, i, d) == (0xC0, 0, b''); s.l.append(f'c {r} {v} 0')
    def bulkWrite(s, e, d, **k): assert e == 2; s.l.append(f'b {len(d)} {huella(d)}')
for n in ('nap', 'comma'):
    h = H(); Panda.flash_static(h, open(f'{RAW}/panda_{n}.bin', 'rb').read(), mcu_type=McuType.H7); open(f'{AQUI}/{n.upper()}.txt', 'w').write('\n'.join(h.l) + '\n')
