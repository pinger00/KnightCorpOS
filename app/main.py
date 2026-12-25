import sys
import os

# Agregar directorios a sys.path para imports de modulos/
_project_root = os.path.abspath(os.path.dirname(__file__))  # app/
_modulos_root = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))  # prex root
for _p in [_project_root, _modulos_root]:
    if _p not in sys.path:
        sys.path.append(_p)  # noqa: E402

# Ahora realiza las importaciones
from app.prex_auth import register_auth
from flask import Flask, jsonify, send_from_directory, render_template, request
from werkzeug.utils import secure_filename
from app.prex_routes import *
from app.prex_realtime import register_realtime_routes
from app.prex_music import register_music_routes
from app.prex_vision import register_vision_routes
from app.prex_salpicadero import register_salpicadero_routes
from app.prex_config import DEFAULT_LANGUAGE

# Inicializar la aplicaciÃ³n Flask
app = Flask(__name__)
session_secret = os.getenv('PREX_SESSION_SECRET')
if not session_secret:
    session_secret = os.urandom(24)
    print('WARNING: PREX_SESSION_SECRET no esta configurado; las sesiones caducaran al reiniciar')
app.secret_key = session_secret
app.config['DEBUG'] = False
app.config['ENV'] = 'produccio'

# Login, device pairing and the default-deny guard live in prex_auth.
from app import prex_nombre
prex_nombre.registrar(app)   # el primero: pone el nombre del coche en la respuesta ya terminada
register_auth(app)
app.context_processor(lambda: {'casa_en': DEFAULT_LANGUAGE == 'en'})   # las páginas cargan entonces static/idioma-en.js

@app.get('/health')
def health():
    return jsonify({'status': 'ok', 'service': 'prex'}), 200

# Ruta para la pÃ¡gina de inicio


@app.route('/')
def index():
    return render_template('index.html', default_language=DEFAULT_LANGUAGE)


@app.route('/chat')
def text_chat():
    # Text conversation with PREX, KITT or KARR (no voice); protected like every page.
    return render_template('chat.html')


# Registrar las rutas de Prex
register_prex_routes(app)
register_realtime_routes(app)
register_music_routes(app)
register_vision_routes(app)
register_salpicadero_routes(app)   # KITT dashboard panels' data
from app.prex_mirada import register_mirada_routes
register_mirada_routes(app)   # Foto de PrexPilot al soltarse NAP, Gemma dice la causa
from app import prex_avisos_ruta   # Radar and speed-limit warnings spoken by the voicebox
prex_avisos_ruta.register_routes(app)
from app import prex_whatsapp
prex_whatsapp.register_routes(app)
prex_avisos_ruta.start()


@app.post('/api/mcu2-report')
def mcu2_report():
    """Store what the car browser supports (static/mcu2.html), to read it later."""
    import json, time
    from pathlib import Path
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({'error': 'JSON esperado'}), 400
    root = Path(os.getenv('PREX_DATA_DIR', str(Path(__file__).resolve().parents[1] / 'data')))
    entry = {'at': time.strftime('%Y-%m-%dT%H:%M:%S%z'), 'ip': request.remote_addr, 'results': data}
    with open(root / 'mcu2-capacidades.jsonl', 'a', encoding='utf-8') as f:
        f.write(json.dumps(entry, ensure_ascii=False)[:200_000] + '\n')
    return jsonify({'ok': True})

# Integrations preserve the historical Guardian and external Atlas documents.
from app.prex_integration import register_integrations
register_integrations(app)
app.config['MAX_CONTENT_LENGTH'] = 25 * 1024 * 1024
app.config['SESSION_COOKIE_HTTPONLY'] = True
app.config['SESSION_COOKIE_SAMESITE'] = 'Strict'
app.config['SESSION_COOKIE_SECURE'] = os.getenv('PREX_COOKIE_SECURE', 'false').lower() == 'true'

@app.before_request
def own_wallpaper():
    """The home's own picture (server-data/fondo.webp, put there by the installer) instead of the bundled one."""
    if request.path == '/static/wallpaper-ligero.webp':
        own = Path(__file__).resolve().parents[2] / 'server-data' / 'fondo.webp'
        if own.is_file():
            from flask import send_file
            return send_file(own, mimetype='image/webp', max_age=3600)
    return None


@app.after_request
def add_security_headers(response):
    response.headers.setdefault('X-Content-Type-Options', 'nosniff')
    response.headers.setdefault('Referrer-Policy', 'same-origin')
    response.headers.setdefault('X-Frame-Options', 'SAMEORIGIN')
    if request.is_secure:
        response.headers.setdefault('Strict-Transport-Security', 'max-age=31536000')
    return response


@app.errorhandler(413)
def upload_too_large(error):
    return jsonify({'error': 'La solicitud supera el límite de 25 MB'}), 413


@app.route('/sw-prex.js')
def service_worker():
    """El intermediario sin red de la app (static/sw-prex.js), servido en la raíz para que cubra toda la página."""
    root_dir = os.path.abspath(os.path.dirname(__file__))
    response = send_from_directory(os.path.join(root_dir, 'static'), 'sw-prex.js', mimetype='application/javascript')
    response.headers['Service-Worker-Allowed'] = '/'
    response.headers['Cache-Control'] = 'no-cache'
    return response


@app.route('/audio-diagnostics')
def audio_diagnostics():
    return render_template('audio_diagnostics.html')


# Ruta para servir archivos de audio generados


@app.route('/audio/<path:filename>', methods=['GET'])
def serve_audio(filename):
    root_dir = os.path.abspath(os.path.dirname(__file__))
    return send_from_directory(os.path.join(root_dir, 'audio'), filename)

# Ruta para servir archivos estÃ¡ticos


@app.after_request
def _fonts_for_the_light_cast(response):
    """In the light cast the Tesla draws a copy of the voicebox from another origin (the phone's mirror) and loads styles
    and fonts from PREX. Browsers only use a cross-origin font with this header: without it the 7- and 14-segment
    displays fell back to a plain font and overlapped the rest. Only public font files under /static."""
    if request.path.startswith("/static/") and request.path.lower().endswith((".woff2", ".woff", ".ttf", ".otf")):
        response.headers["Access-Control-Allow-Origin"] = "*"
    return response


@app.route('/static/<path:filename>', methods=['GET'])
def serve_static(filename):
    root_dir = os.path.abspath(os.path.dirname(__file__))
    return send_from_directory(os.path.join(root_dir, 'static'), filename)


@app.route('/audio/temp/<path:filename>', methods=['GET'])
def serve_tmp_audio(filename):
    if filename != secure_filename(filename):
        return jsonify({'error': 'Archivo no válido'}), 404
    root_dir = os.path.abspath(os.path.dirname(__file__))
    return send_from_directory(os.path.join(root_dir, 'audio', 'temp'), filename)

# Ruta para favicon


@app.route('/favicon.ico')
def favicon():
    root_dir = os.path.abspath(os.path.dirname(__file__))
    return send_from_directory(os.path.join(root_dir, 'static'), 'favicon.ico')


if __name__ == '__main__':
    # from main import app  # Importar la aplicaciÃ³n Flask desde el archivo main.py

    # Escucha tambien en la LAN para disponer de acceso directo si Tailscale o
    # MagicDNS no estan disponibles. La autenticacion de PREX sigue activa.
    host = os.getenv('PREX_HOST', '127.0.0.1')
    port = int(os.getenv('PREX_PORT', '8443'))
    cert = os.getenv('PREX_TLS_CERT')
    key = os.getenv('PREX_TLS_KEY')
    ssl_context = (cert, key) if cert and key else None

    app.logger.info('Starting PREX on %s:%s', host, port)
    app.run(host=host, port=port, ssl_context=ssl_context)
