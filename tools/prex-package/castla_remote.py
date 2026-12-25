#!/usr/bin/env python3
"""PREX relay/Funnel startup; --start delegates all work to a detached worker."""
import argparse
from copy import deepcopy
import fcntl
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import time

UNIT = 'castla-relay.service'
RELAY_URL = 'http://127.0.0.1:19090'
FUNNEL_ARGS = ('funnel', '--bg', '--yes', '--https=10000', RELAY_URL)
HOST_PATTERN = re.compile(r'(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+ts\.net:10000')


def run(*args, timeout=4):
    try:
        return subprocess.run(args, stdin=subprocess.DEVNULL, capture_output=True,
                              text=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired):
        return None


def command(*args):
    result = run(*args)
    return result.stdout.strip() if result is not None and result.returncode == 0 else None


def read_json(*args):
    try:
        value = json.loads(command(*args) or 'null')
        return value if isinstance(value, dict) else None
    except ValueError:
        return None


def xdg_path(variable, fallback):
    value = os.environ.get(variable, '')
    # XDG requires absolute paths; do not interpret relative paths in the bundle.
    return Path(value) if value and Path(value).is_absolute() else Path.home() / fallback


def state_dir():
    directory = xdg_path('XDG_STATE_HOME', '.local/state') / 'prex'
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    return directory


def report(state, message, host=None):
    print('  ' + message, flush=True)
    payload = {'state': state, 'message': message, 'updated_at': int(time.time()), 'public_host': host}
    directory = state_dir()
    with tempfile.NamedTemporaryFile(mode='w', dir=directory, delete=False) as output:
        json.dump(payload, output, ensure_ascii=False)
        temporary = output.name
    os.replace(temporary, directory / 'castla-remote-status.json')


def local_host(status=None):
    base = xdg_path('XDG_CONFIG_HOME', '.config')
    try:
        host = json.loads((base / 'prex/connection.json').read_text())['public_host']
    except (OSError, KeyError, TypeError, ValueError):
        status = status if status is not None else read_json('tailscale', 'status', '--json')
        try:
            host = status['Self']['DNSName'].rstrip('.').lower() + ':10000'
        except (KeyError, TypeError, AttributeError):
            return None
    if isinstance(host, str) and len(host) <= 259 and HOST_PATTERN.fullmatch(host):
        return host
    return None


def valid_config(config):
    return isinstance(config, dict) and all(isinstance(config.get(key, {}), dict)
                                           for key in ('TCP', 'Web', 'AllowFunnel', 'Foreground'))


def target_available(config, host):
    """Never expose a different service or extra paths already on port 10000."""
    if not valid_config(config):
        return False
    if config.get('TCP', {}).get('10000', {'HTTPS': True}) != {'HTTPS': True}:
        return False
    for endpoint, web in config.get('Web', {}).items():
        if not isinstance(endpoint, str):
            return False
        if endpoint.endswith(':10000'):
            if endpoint != host or web != {'Handlers': {'/': {'Proxy': RELAY_URL}}}:
                return False
    for foreground in config.get('Foreground', {}).values():
        if not valid_config(foreground):
            return False
        if ('10000' in foreground.get('TCP', {}) or
                any(str(key).endswith(':10000') for key in foreground.get('Web', {}))):
            return False
    return True


def funnel_configured(config, host):
    return (target_available(config, host)
            and config.get('AllowFunnel', {}).get(host) is True
            and config.get('TCP', {}).get('10000') == {'HTTPS': True}
            and config.get('Web', {}).get(host) == {'Handlers': {'/': {'Proxy': RELAY_URL}}})


def other_services(config, host):
    """Snapshot everything except PREX's three owned entries; includes HTTPS 443."""
    result = deepcopy(config)
    for key, entry in (('TCP', '10000'), ('Web', host), ('AllowFunnel', host)):
        if key in result:
            result[key].pop(entry, None)
            if not result[key]:
                del result[key]
    return result


def funnel_enabled(status):
    try:
        own = status['Self']
        capabilities = set(own.get('Capabilities') or []) | set(own.get('CapMap') or {})
        return status.get('BackendState') == 'Running' and bool(
            capabilities & {'funnel', 'https://tailscale.com/cap/funnel'})
    except (KeyError, TypeError):
        return False


def permission_denied(result):
    if result is None or result.returncode == 0:
        return False
    message = (result.stderr + result.stdout).lower()
    return any(text in message for text in
               ('access denied', 'permission denied', 'not allowed', 'must be root',
                'requires root', 'not permitted', '--operator'))


def trusted_program(name):
    """An elevated executable and its ancestors must not be user-writable."""
    candidate = shutil.which(name)
    if not candidate:
        return None
    try:
        path = Path(candidate).resolve(strict=True)
        if not path.is_file() or not os.access(path, os.X_OK):
            return None
        for item in (path, *path.parents):
            info = item.stat()
            if info.st_uid != 0 or info.st_mode & (stat.S_IWGRP | stat.S_IWOTH):
                return None
        return str(path)
    except OSError:
        return None


def no_new_privileges():
    try:
        return any(line.split() == ['NoNewPrivs:', '1']
                   for line in Path('/proc/self/status').read_text().splitlines())
    except OSError:
        return False


def elevation_command(tailscale):
    """Only the fixed Funnel command is elevated, never Python or a shell."""
    if no_new_privileges():
        return None
    desktop = bool(os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY'))
    pkexec = trusted_program('pkexec') if desktop else None
    if pkexec:
        return [pkexec, '--disable-internal-agent', tailscale, *FUNNEL_ARGS]
    sudo = trusted_program('sudo')
    if not sudo:
        return None
    if desktop:
        for name, options in (('xterm', ['-e']), ('gnome-terminal', ['--wait', '--']),
                              ('konsole', ['--nofork', '-e'])):
            terminal = trusted_program(name)
            if terminal:
                return [terminal, *options, sudo, '--', tailscale, *FUNNEL_ARGS]
    # A headless worker may use existing authorization, but never wait on stdin.
    return [sudo, '-n', '--', tailscale, *FUNNEL_ARGS]


def phone_ready(host):
    connection = http.client.HTTPConnection('127.0.0.1', 19090, timeout=0.8)
    try:
        connection.request('GET', '/api/auth/status', headers={'Host': host})
        response = connection.getresponse()
        data = response.read(4097)
        if response.status != 200 or len(data) > 4096:
            return False
        payload = json.loads(data)
        return (isinstance(payload, dict) and payload.get('required') is True
                and payload.get('authenticated') is False
                and isinstance(payload.get('authVersion'), int) and payload['authVersion'] >= 2)
    except (OSError, ValueError, http.client.HTTPException):
        return False
    finally:
        connection.close()


def activate_funnel():
    status = read_json('tailscale', 'status', '--json')
    host = local_host(status)
    if not host or status is None:
        report('unverified', 'Tailscale/configuración no comprobados; no se publica ningún puerto.', host)
        return
    own_host = str(status.get('Self', {}).get('DNSName', '')).rstrip('.').lower() + ':10000'
    if own_host != host:
        report('failed', 'El dominio configurado no pertenece a este PC; repite PREX --configure.', host)
        return
    print(f'  URL para guardar: https://{host}/?profile=tesla-mcu2', flush=True)
    command('systemctl', '--user', 'daemon-reload')
    started = run('systemctl', '--user', 'start', '--no-block', UNIT)
    if started is None or started.returncode != 0:
        report('failed', 'No se pudo iniciar el relay del usuario; revisa su instalación.', host)
        return
    tailscale = trusted_program('tailscale')
    if not tailscale:
        report('failed', 'No se encontró una instalación del sistema de Tailscale verificable.', host)
        return
    before = read_json(tailscale, 'serve', 'status', '--json')
    if not valid_config(before):
        report('unverified', 'Estado de Serve no comprobado; no se cambia Funnel.', host)
        return
    if not target_available(before, host):
        report('conflict', 'Puerto 10000 ocupado por otra configuración; se conserva sin cambios.', host)
        return
    if funnel_configured(before, host):
        report('configured', 'Funnel ya configurado; no se pide permiso de nuevo.', host)
        return
    if not funnel_enabled(status):
        report('pending_account', 'Habilita Funnel en la cuenta Tailscale de este PC y vuelve a abrir PREX.', host)
        return
    snapshot = other_services(before, host)
    result = run(tailscale, *FUNNEL_ARGS, timeout=15)
    after = read_json(tailscale, 'serve', 'status', '--json')
    if not valid_config(after) or other_services(after, host) != snapshot:
        report('unverified', 'No se pudo verificar que Serve permanezca intacto; revisa su estado.', host)
        return
    if not funnel_configured(after, host) and permission_denied(result):
        if not target_available(after, host):
            report('conflict', 'El puerto 10000 cambió durante el arranque; no se eleva el comando.', host)
            return
        elevated = elevation_command(tailscale)
        if elevated is None:
            report('failed', 'Sin permiso local para activar Funnel. Abre PREX desde tu sesión de escritorio normal.', host)
            return
        report('pending_permission', 'Autoriza el diálogo local de Tailscale; PREX sigue arrancando.', host)
        result = run(*elevated, timeout=120)
        after = read_json(tailscale, 'serve', 'status', '--json')
    if not valid_config(after) or other_services(after, host) != snapshot:
        report('unverified', 'La comprobación final de Serve falló; no se confirma acceso público.', host)
    elif funnel_configured(after, host):
        report('configured', 'Funnel configurado en 10000; los demás servicios se conservan. Comprueba el acceso desde el Tesla.', host)
    else:
        report('failed', 'Funnel no quedó activo (permiso cancelado, fallo o tiempo agotado). Consulta el registro local.', host)
        if result is not None:
            # Funnel/polkit errors have no phone passphrase or credentials.
            print((result.stderr or result.stdout).strip()[:2000], flush=True)


def worker():
    path = state_dir() / 'castla-remote.lock'
    descriptor = os.open(path, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, 'w') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return
        try:
            activate_funnel()
        except Exception as exc:
            report('failed', f'No se completó el acceso remoto: {type(exc).__name__}. PREX continúa.')


def launch_worker():
    directory = state_dir()
    logfile = directory / 'castla-remote.log'
    descriptor = os.open(logfile, os.O_CREAT | os.O_APPEND | os.O_WRONLY | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, 'a') as output:
        subprocess.Popen([sys.executable, str(Path(__file__).resolve()), '--worker'],
                         stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT,
                         start_new_session=True, close_fds=True)
    print('PREX: iniciando relay y acceso Tesla en segundo plano; el servidor continúa.', flush=True)
    print(f'  Estado y permisos pendientes: {directory / "castla-remote-status.json"}', flush=True)
    print(f'  Registro: {logfile}', flush=True)


def show_status():
    print('PREX — acceso para Tesla MCU2', flush=True)
    host = local_host()
    if not host:
        print('  Conecta Tailscale y configura el relay de este PC; PREX continúa.')
        return
    print(f'  URL para guardar: https://{host}/?profile=tesla-mcu2', flush=True)
    print('  Relay: ' + ('activo' if command('systemctl', '--user', 'is-active', UNIT) == 'active' else 'no confirmado'))
    config = read_json('tailscale', 'serve', 'status', '--json')
    if not valid_config(config):
        print('  Funnel: estado no comprobado')
    elif funnel_configured(config, host):
        print('  Funnel configurado; acceso exterior aún requiere comprobación')
    else:
        print('  URL pública PENDIENTE: Funnel no está configurado para PREX')
    print('  Teléfono: ' + ('PREX protegido disponible' if phone_ready(host) else 'inicia PREX y configura la frase'))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--start', action='store_true')
    group.add_argument('--worker', action='store_true', help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if args.start:
        launch_worker()
    elif args.worker:
        worker()
    else:
        show_status()


if __name__ == '__main__':
    main()
