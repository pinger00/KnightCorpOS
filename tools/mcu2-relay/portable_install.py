"""PREX relay installation. Configuration belongs to this PC, never to the APK."""
import argparse
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import subprocess


def phone_ip(raw):
    try:
        value = ipaddress.IPv4Address(raw)
        if value in ipaddress.IPv4Network('100.64.0.0/10'):
            return str(value)
    except ipaddress.AddressValueError:
        pass
    raise argparse.ArgumentTypeError('Indica la IPv4 Tailscale del teléfono (100.64.0.0/10).')


def public_host(raw):
    value = raw.strip().lower()
    if not value.endswith(':10000'):
        value += ':10000'
    hostname = value[:-6]
    labels = hostname.split('.')
    if (len(hostname) <= 253 and hostname.endswith('.ts.net') and len(labels) >= 4
            and all(re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', label) for label in labels)):
        return value
    raise argparse.ArgumentTypeError('Usa el nombre completo del PC en Tailscale y el puerto 10000.')


def detect_host():
    try:
        result = subprocess.run(['tailscale', 'status', '--json'], check=True, capture_output=True,
                                text=True, timeout=5)
        return public_host(json.loads(result.stdout)['Self']['DNSName'].rstrip('.'))
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError):
        raise SystemExit('No se pudo detectar el PC. Conecta Tailscale o indica --public-host.')


def quoted(value):
    value = str(value)
    if '\n' in value or '\r' in value or '\x00' in value:
        raise ValueError('Ruta no válida')
    return '"' + value.replace('\\', '\\\\').replace('"', '\\"').replace('%', '%%').replace('$', '$$') + '"'


def unit_text(node, relay, phone, host):
    return f'''[Unit]
Description=PREX remote screen relay
After=network-online.target

[Service]
Type=simple
ExecStart={quoted(node)} {quoted(relay)}
Environment=CASTLA_PHONE_IP={phone_ip(phone)}
Environment=CASTLA_PUBLIC_HOST={public_host(host)}
Environment=CASTLA_RELAY_PORT=19090
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
UMask=0077

[Install]
WantedBy=default.target
'''


def write_private(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists() and path.read_text() != text:
        backup = path.with_name(path.name + '.before-prex')
        if not backup.exists():
            shutil.copy2(path, backup)
            backup.chmod(0o600)
    temp = path.with_name(path.name + '.tmp')
    # Do not follow a leftover symlink or overwrite another pending installation.
    fd = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'w') as stream:
        stream.write(text)
    temp.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--phone-ip', required=True, type=phone_ip)
    parser.add_argument('--public-host', type=public_host)
    parser.add_argument('--install', action='store_true', help='Instalar unidad y configuración de este usuario')
    args = parser.parse_args()
    node = shutil.which('node')
    if not node:
        parser.error('Instala Node.js 18 o superior.')
    version = subprocess.run([node, '--version'], check=True, capture_output=True, text=True, timeout=5)
    if int(version.stdout.strip().lstrip('v').split('.')[0]) < 18:
        parser.error('Se necesita Node.js 18 o superior.')
    host = args.public_host or detect_host()
    unit = unit_text(node, Path(__file__).resolve().with_name('relay.mjs'), args.phone_ip, host)
    config = {'public_host': host, 'public_url': f'https://{host}/?profile=tesla-mcu2',
              'server_url': f'https://{host.removesuffix(":10000")}',
              'phone_ip': args.phone_ip, 'relay_port': 19090}
    if args.install:
        base = Path(os.environ.get('XDG_CONFIG_HOME', str(Path.home() / '.config'))).expanduser()
        write_private(base / 'systemd/user/castla-relay.service', unit)
        write_private(base / 'prex/connection.json', json.dumps(config, indent=2) + '\n')
        print('Configuración instalada. Activa el servicio con:')
        print('systemctl --user daemon-reload')
        print('systemctl --user enable --now castla-relay.service')
    else:
        print(unit)
    print('Servidor privado para el botón Abrir PREX:', config['server_url'])
    print('URL para el favorito del Tesla (pendiente de publicar):', config['public_url'])
    print('Después de configurar la frase en el teléfono, publica únicamente el relay:')
    print('tailscale funnel --bg --https=10000 http://127.0.0.1:19090')
    print('El puerto 443 de PREX no se modifica. El acceso público y el MCU2 necesitan verificación.')


if __name__ == '__main__':
    main()
