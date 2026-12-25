"""Firma un APK de PrexPilot sin mostrar ni versionar la contraseña.

La contraseña del almacén de claves se lee de ~/.config/prexpilot/firma.pass (permisos 600, fuera de git).
Nunca se imprime.

Uso: python3 herramientas/firmar.py entrada-sin-firmar.apk salida.apk
"""
import os, subprocess, sys
from pathlib import Path

PB = Path(os.environ.get('PB') or Path(__file__).resolve().parents[2])   # JDK, SDK y almacén viven ahí (no en git)
KS = PB / 'prexpilot.keystore'
PASS = Path.home() / '.config/prexpilot/firma.pass'


def firmar(entrada, salida, clave):
    env = dict(os.environ, PATH=f"{PB / 'jdk-17.0.20.1+1/bin'}:{os.environ['PATH']}", PREXPILOT_SIGN_PASS=clave)
    return subprocess.run([str(PB / 'sdk/build-tools/30.0.3/apksigner'), 'sign', '--ks', str(KS),
                           '--ks-pass', 'env:PREXPILOT_SIGN_PASS', '--out', salida, entrada],
                          env=env, capture_output=True).returncode == 0


def main():
    entrada, salida = sys.argv[1], sys.argv[2]
    if not PASS.is_file():
        sys.exit(f'Falta la contraseña del almacén de claves en {PASS} (permisos 600)')
    if not firmar(entrada, salida, PASS.read_text().strip()):
        sys.exit('La contraseña guardada no vale')
    print('Firmado:', salida)


if __name__ == '__main__':
    main()
