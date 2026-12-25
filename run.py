"""Start isolated services, verify readiness and close only owned children."""
from pathlib import Path
import os
import secrets
import signal
import socket
import subprocess
import sys
import time
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent


def enabled(name, default='false'):
    return os.getenv(name, default).lower() == 'true'


def check_service(url, timeout=0.5, require_loaded=False):
    """Check if a service is responding on /health."""
    try:
        import requests
        resp = requests.get(f'{url}/health', timeout=timeout)
        if not resp.ok:
            return False
        data = resp.json()
        # Support different health response formats
        if not isinstance(data, dict) or data.get('error'):
            return False
        ok = data.get('ok') is True or ('ok' not in data and data.get('status') == 'ok')
        if require_loaded:
            # For services with models (Whisper, VoxCPM2), verify loaded state
            return ok and data.get('loaded', False)
        return bool(ok)
    except Exception:
        return False


def start_service_if_needed(name, url, cmd, cwd, env=None, health_timeout=30, children=None):
    """Reuse healthy services; own and clean up only processes started here."""
    if check_service(url):
        print(f'{name}: reutilizando {url}')
        return None, False
    endpoint = urlsplit(url)
    if endpoint.scheme != 'http' or endpoint.hostname not in {'127.0.0.1', 'localhost'}:
        print(f'{name}: URL no local; configura el servicio externo y desactiva su gestión')
        return None, False
    child = None
    try:
        ensure_available(endpoint.hostname, endpoint.port or 80)
        logs = ROOT / 'instance'
        logs.mkdir(parents=True, exist_ok=True)
        with (logs / f'{name.lower().replace(" ", "-")}.log').open('a') as output:
            child = subprocess.Popen(cmd, cwd=cwd, env=env or os.environ.copy(),
                                     stdout=output, stderr=subprocess.STDOUT,
                                     start_new_session=True)
        if children is not None:
            children.append(child)
        deadline = time.monotonic() + health_timeout
        while time.monotonic() < deadline:
            if child.poll() is not None:
                raise RuntimeError(f'el proceso terminó con código {child.returncode}')
            if check_service(url):
                print(f'{name}: listo en {url}')
                return child, True
            time.sleep(0.3)
        raise RuntimeError('tiempo de arranque agotado')
    except (OSError, RuntimeError) as exc:
        if child is not None:
            stop_children([child])
            if children is not None:
                children.remove(child)
        print(f'{name}: {exc} (modo degradado; ver instance/)')
        return None, False


def warm_service(url, seconds=180):
    """A reachable HTTP server is not yet a usable speech model."""
    import requests
    try:
        response = requests.post(f'{url.rstrip("/")}/warmup', timeout=seconds)
        payload = response.json()
        return bool(response.ok and isinstance(payload, dict) and
                    payload.get('loaded') is True and payload.get('ok', True) is not False)
    except (requests.RequestException, ValueError):
        return False


def lmstudio_plan(loaded, model, context, parallel):
    """What to do with LM Studio: 'ok', 'load' or 'reload' (pure, for tests)."""
    current = next((m for m in loaded if m.get('identifier') == model or m.get('modelKey') == model), None)
    if current is None:
        return 'load'
    if current.get('contextLength') != context or current.get('parallel') != parallel:
        return 'reload'
    return 'ok'


def lmstudio_others(loaded, model):
    """Identifiers of loaded models that are not the configured one (pure, for tests)."""
    return [m.get('identifier') or m.get('modelKey') for m in loaded
            if model not in (m.get('identifier'), m.get('modelKey')) and (m.get('identifier') or m.get('modelKey'))]


def orphan_llama_servers(proc=Path('/proc')):
    """llama-server processes of LM Studio whose daemon died: adopted by systemd, unknown to the new
    daemon, and holding their GPU memory until killed."""
    found = []
    for entry in proc.iterdir():
        if not entry.name.isdigit():
            continue
        try:
            cmdline = (entry / 'cmdline').read_bytes().split(b'\0')
            parent = (entry / 'stat').read_text().rsplit(')', 1)[1].split()[1]
            parent_name = (proc / parent / 'comm').read_text().strip()
        except (OSError, IndexError):
            continue
        if cmdline[0].endswith(b'/llama-server') and b'/.lmstudio/' in cmdline[0] and parent_name == 'systemd':
            found.append(int(entry.name))
    return found


def ensure_lmstudio_model():
    """Leave PREX's model loaded with the memory footprint we budget for.

    The 12 GB GPU is shared with VoxCPM2: LM Studio's default of 4 parallel slots keeps
    context memory for conversations PREX never has, and VoxCPM2 then runs out of memory.
    """
    if not enabled('PREX_LMSTUDIO_MANAGED', 'false'):
        return
    import json
    lms = os.getenv('PREX_LMS_BIN') or str(Path.home() / '.lmstudio/bin/lms')
    model = os.getenv('LMSTUDIO_MODEL', '').strip()
    if not model or not Path(lms).is_file():
        print('LM Studio: gestión omitida (sin LMSTUDIO_MODEL o sin lms)')
        return
    context = int(os.getenv('PREX_LMSTUDIO_CONTEXT', '8192'))
    parallel = int(os.getenv('PREX_LMSTUDIO_PARALLEL', '1'))
    try:
        inventory = subprocess.run([lms, 'ps', '--json'], capture_output=True, text=True, timeout=20)
        if inventory.returncode != 0:
            print(f'LM Studio: consulta de modelos falló ({inventory.returncode}); no se modifican procesos ni modelos')
            return
        loaded = json.loads(inventory.stdout)
        if not isinstance(loaded, list) or not all(
            isinstance(item, dict) and any(isinstance(item.get(key), str) and item[key].strip()
                                          for key in ('identifier', 'modelKey'))
            for item in loaded
        ):
            print('LM Studio: inventario de modelos inválido; no se modifican procesos ni modelos')
            return
    except (OSError, ValueError, subprocess.TimeoutExpired) as exc:
        print(f'LM Studio: no se pudo consultar ({exc})')
        return
    plan = lmstudio_plan(loaded, model, context, parallel)
    if plan == 'ok':
        print(f'LM Studio: {model} ya cargado (contexto {context}, parallel {parallel})')
        return
    for pid in orphan_llama_servers():
        # LM Studio restarted and left gemma's server holding 4.5 GB; nothing fitted until it was killed.
        print(f'LM Studio: cerrando su servidor huérfano {pid}, que retenía memoria de la GPU')
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass
    time.sleep(2)
    if plan == 'reload':
        subprocess.run([lms, 'unload', model], capture_output=True, text=True, timeout=60)
    for other in lmstudio_others(loaded, model):
        # Unload the old model first: it would keep its GPU/RAM and the new one would fail («Failed to load model»).
        print(f'LM Studio: descargando {other} para dejar sitio a {model}')
        subprocess.run([lms, 'unload', other], capture_output=True, text=True, timeout=60)
    result = subprocess.run([lms, 'load', model, '-c', str(context), '--parallel', str(parallel),
                             '--identifier', model, '-y'], capture_output=True, text=True, timeout=300)
    status = 'OK' if result.returncode == 0 else f'falló ({result.stderr.strip()[-200:]})'
    print(f'LM Studio: {model} {"recargado" if plan == "reload" else "cargado"} con contexto {context}, parallel {parallel}: {status}')


def lmstudio_ready(url):
    import requests
    try:
        response = requests.get(f'{url.rstrip("/")}/api/v0/models', timeout=2)
        response.raise_for_status()
        configured = os.getenv('LMSTUDIO_MODEL', '').strip()
        return any(m.get('state') == 'loaded' and m.get('type') in {'llm', 'vlm'}
                   and (not configured or m.get('id') == configured)
                   for m in response.json().get('data', []))
    except (requests.RequestException, ValueError, TypeError, AttributeError):
        return False


def ensure_available(host, port):
    probe = '127.0.0.1' if host in {'0.0.0.0','::'} else host
    try:
        with socket.create_connection((probe,port),timeout=.5):
            raise RuntimeError(f'El puerto {port} ya está ocupado; no se modificó ese servicio.')
    except (ConnectionRefusedError, TimeoutError):
        pass


def session_secret(data):
    if os.getenv('PREX_SESSION_SECRET'):
        return os.environ['PREX_SESSION_SECRET']
    data.mkdir(parents=True,exist_ok=True)
    path = data/'.session-secret'
    try:
        fd = os.open(path,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
    except FileExistsError:
        secret = path.read_text().strip()
        if not secret:
            raise RuntimeError('El secreto persistente está vacío; revisar data/.session-secret')
        return secret
    with os.fdopen(fd,'w') as output:
        secret=secrets.token_hex(32);output.write(secret)
    return secret


def guardian_environment(data):
    env=dict(os.environ)
    endpoint=urlsplit(env['GUARDIAN_URL'])
    if endpoint.scheme != 'http' or endpoint.hostname not in {'127.0.0.1','localhost'} or endpoint.path not in {'','/'}:
        raise RuntimeError('Para Guardian externo usa GUARDIAN_MANAGED=false; el modo gestionado requiere una URL http local.')
    env.update(WEB_HOST='127.0.0.1',WEB_PORT=str(endpoint.port or 8787),CONTROL_ENABLED='false',
               CAPTURE_ENABLED='false',TESSIE_DB_PATH=str(data/'guardian.sqlite3'))
    if enabled('TESSIE_MOCK'):
        env.pop('TESSIE_TOKEN',None)
    elif os.getenv('TESSIE_API_KEY'):
        env['TESSIE_TOKEN']=os.environ['TESSIE_API_KEY']
    return env


def wait_ready(child,url,seconds=30):
    import requests
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        if child.poll() is not None:
            raise RuntimeError(f'El servicio terminó durante el arranque (código {child.returncode}).')
        try:
            if requests.get(url,timeout=.5).ok:return
        except requests.RequestException:
            pass
        time.sleep(.2)
    raise RuntimeError(f'El servicio no respondió dentro de {seconds} segundos.')


def stop_children(children):
    for child in reversed(children):
        if child.poll() is None:child.terminate()
    for child in children:
        try:child.wait(timeout=8)
        except subprocess.TimeoutExpired:child.kill();child.wait()


def main():
    os.umask(0o077)  # New private state/logs belong only to this account.
    from dotenv import load_dotenv
    os.chdir(ROOT)
    load_dotenv(os.getenv('PREX_ENV_FILE',str(ROOT/'.env')))
    if not os.getenv('PREX_WHISPER_INITIAL_PROMPT','').strip():
        from app.prex_casa import casa
        os.environ['PREX_WHISPER_INITIAL_PROMPT']=casa('Conversación de %CONDUCTOR% con PREX, KITT y KARR en su Tesla. ¿Sigues ahí?')
    if not (os.getenv('ADMIN_PASSWORD') or os.getenv('ADMIN_PASSWORD_HASH')):
        raise RuntimeError('Configura ADMIN_PASSWORD_HASH (o ADMIN_PASSWORD) en .env antes de iniciar PREX.')
    data=Path(os.getenv('PREX_DATA_DIR') or str(ROOT/'data')).resolve()
    os.environ['PREX_DATA_DIR']=str(data)
    os.environ['PREX_SESSION_SECRET']=session_secret(data)
    os.environ['PREX_GUARDIAN_INTERNAL_TOKEN']=secrets.token_urlsafe(32)
    os.environ.setdefault('PREX_HOST','127.0.0.1')
    os.environ.setdefault('PREX_PORT','8443')
    os.environ.setdefault('GUARDIAN_URL','http://127.0.0.1:8787')
    host=os.environ['PREX_HOST'];port=int(os.environ['PREX_PORT'])
    ensure_available(host,port)
    guardian_env=guardian_environment(data) if enabled('GUARDIAN_ENABLED','true') and enabled('GUARDIAN_MANAGED','true') else None
    if guardian_env:ensure_available('127.0.0.1',int(guardian_env['WEB_PORT']))
    
    children=[]
    service_status = {'faster_whisper': False, 'voxcpm2': False, 'lmstudio': False, 'mode': 'degraded'}
    
    def interrupted(*_):raise KeyboardInterrupt
    for sig in (signal.SIGTERM,signal.SIGINT):signal.signal(sig,interrupted)
    
    try:
        # The environment is loaded before creating any child.
        fw_url = os.getenv('FASTER_WHISPER_URL', 'http://127.0.0.1:17494').rstrip('/')
        fw_managed = enabled('PREX_FW_MANAGED', 'true')
        remote = os.getenv('PREX_WHISPER_REMOTE_URL', '').strip().rstrip('/')
        if fw_managed and remote and check_service(remote, timeout=2):
            # The laptop's Whisper answers: do not load the PC's copy. The server loads it in the
            # background if the laptop stops answering (app/prex_realtime.py, _watch_whisper_remote).
            print(f'Faster Whisper: se usa el del portátil ({remote}); el del PC queda de reserva sin cargar')
            fw_managed = False
        if fw_managed:
            fw_python = os.getenv('FASTER_WHISPER_PYTHON') or str(ROOT / '.venv/bin/python')
            start_service_if_needed('Faster Whisper', fw_url,
                [fw_python, str(ROOT / 'app/faster_whisper_server.py')], ROOT, children=children)
        service_status['faster_whisper'] = (bool(remote) and not fw_managed and check_service(remote, timeout=2)) \
            or check_service(fw_url, require_loaded=True)
        if fw_managed and not service_status['faster_whisper'] and check_service(fw_url):
            service_status['faster_whisper'] = warm_service(fw_url)

        tts_managed = enabled('PREX_TTS_MANAGED', 'true')
        tts_url = os.getenv('VOXCPM_URL', 'http://127.0.0.1:17495').rstrip('/')
        if tts_managed:
            tts_url = f'http://127.0.0.1:{int(os.getenv("PREX_VOXCPM_PORT", "17495"))}'
            os.environ['VOXCPM_URL'] = tts_url
            os.environ['VOXCPM_DISCOVERY'] = 'false'
            local_model = ROOT / 'data/models/VoxCPM2'
            if local_model.is_dir() and not os.getenv('PREX_VOXCPM_MODEL'):
                os.environ['PREX_VOXCPM_MODEL'] = str(local_model)
            start_service_if_needed('VoxCPM2', tts_url,
                [str(ROOT / '.venv-tts/bin/python'), 'tts/server.py'], ROOT,
                health_timeout=120, children=children)
        service_status['voxcpm2'] = check_service(tts_url, require_loaded=True)
        if tts_managed and not service_status['voxcpm2'] and check_service(tts_url):
            service_status['voxcpm2'] = warm_service(tts_url)

        # Voice verifier (ECAPA): only the PC keeps voice profiles. Off until enabled in .env.
        if enabled('PREX_VOICE_MANAGED', 'false'):
            voice_url = os.getenv('PREX_VOICE_URL', 'http://127.0.0.1:17498').rstrip('/')
            voz = Path.home() / 'Documents/KnightOS/verificador-voz'
            voice_env = {
                'PREX_VOICE_PORT': str(urlsplit(voice_url).port or 17498),
                'PREX_VOICE_MODEL_DIR': os.getenv('PREX_VOICE_MODEL_DIR', str(voz / 'modelo')),
                'PREX_VOICE_PROFILE_DIR': os.getenv('PREX_VOICE_PROFILE_DIR', str(ROOT.parent / 'server-data/voice-profiles')),
            }
            Path(voice_env['PREX_VOICE_PROFILE_DIR']).mkdir(mode=0o700, parents=True, exist_ok=True)
            os.environ.update(voice_env)
            start_service_if_needed('Verificador de voz', voice_url,
                [os.getenv('PREX_VOICE_PYTHON', str(voz / 'entorno/bin/python')),
                 os.getenv('PREX_VOICE_SERVICE', str(voz / 'codigo/service.py'))],
                ROOT, health_timeout=60, children=children)
            service_status['voice'] = check_service(voice_url)

        # LM Studio owns its model lifecycle; require the configured model.
        if os.getenv('PREX_LLM_PROVIDER', 'lmstudio').strip().lower() == 'claude':
            # El cerebro es Claude (API de Anthropic): no hay LM Studio que cargar
            service_status['lmstudio'] = bool(os.getenv('ANTHROPIC_API_KEY', '').strip()
                                              or os.path.isdir(os.path.expanduser('~/.config/anthropic')))
        else:
            ensure_lmstudio_model()
            service_status['lmstudio'] = lmstudio_ready(os.getenv('LMSTUDIO_URL', 'http://127.0.0.1:1234'))
        states = [service_status[k] for k in ('faster_whisper', 'voxcpm2', 'lmstudio')]
        service_status['mode'] = 'local' if all(states) else ('degraded' if any(states) else 'offline')
        os.environ['PREX_OPERATION_MODE'] = service_status['mode']
        print(f'=== MODO OPERACIÓN: {service_status["mode"].upper()} ===')
        for name in ('lmstudio', 'faster_whisper', 'voxcpm2'):
            print(f'  {name}: {"OK" if service_status[name] else "NO DISPONIBLE"}')
        if service_status['mode'] != 'local':
            print('OpenAI sigue siendo una opción explícita; no hay cambio automático de proveedor.')

        # 5. Guardian
        if guardian_env:
            child=subprocess.Popen([sys.executable,'-m','tessie_mcp.webapp'],cwd=ROOT/'guardian',env=guardian_env)
            children.append(child)
            wait_ready(child,os.environ['GUARDIAN_URL'].rstrip('/')+'/api/health')
        
        # 6. PREX Flask app
        child=subprocess.Popen([sys.executable,'-m','app.serve'],cwd=ROOT)
        children.append(child)
        wait_ready(child,f'http://{host if host not in {"0.0.0.0","::"} else "127.0.0.1"}:{port}/health')
        
        print(f'PREX listo: http://{host}:{port}/ (modo: {service_status["mode"]})',flush=True)
        while all(c.poll() is None for c in children):time.sleep(.5)
        return next((c.returncode or 1 for c in children if c.poll() is not None),1)
    except KeyboardInterrupt:
        return 0
    finally:
        stop_children(children)


if __name__=='__main__':
    try:raise SystemExit(main())
    except (RuntimeError,ValueError,OSError) as exc:
        print(f'No se pudo iniciar PREX: {exc}',file=sys.stderr)
        raise SystemExit(1)
