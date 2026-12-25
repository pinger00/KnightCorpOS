"""Un LM Studio de mentira para probar la Forja: contesta lo que diga su guion, sin modelo ni gráfica.

    falso_lmstudio.py <puerto> <guion.json>    guion = [{"tool": nombre, "args": {...}} | {"texto": "..."}], una por turno
Las peticiones sin herramientas (títulos y resúmenes) reciben «título» y no gastan guion.
"""
import json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

GUION = json.load(open(sys.argv[2])) if __name__ == '__main__' else []
VISTAS = []


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def _json(self, d):
        b = json.dumps(d).encode(); self.send_response(200); self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_GET(self):
        if self.path == '/vistas': return self._json(VISTAS)
        m = lambda k, c: {'type': 'llm', 'key': k, 'display_name': k, 'max_context_length': 65536, 'capabilities': {'vision': False, 'trained_for_tool_use': True},
                          'loaded_instances': [{'id': k, 'config': {'context_length': 65536}}] if c else []}
        self._json({'models': [m('falso', True), m('grande-sin-cargar', False)]} if self.path.startswith('/api') else {'data': [{'id': 'falso', 'object': 'model'}]})

    def do_POST(self):
        q = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        hay = [x['function']['name'] if 'function' in x else x.get('name') for x in q.get('tools') or []]
        VISTAS.append({'ruta': self.path, 'herramientas': hay, 'letras': len(json.dumps(q)), 'ultimo': json.dumps((q.get('messages') or q.get('input') or [''])[-1])[:3000]})
        paso = (GUION.pop(0) if GUION else {'texto': 'fin'}) if hay else {'texto': 'título'}
        self.send_response(200); self.send_header('Content-Type', 'text/event-stream'); self.end_headers()
        def ev(delta, fin=None):
            self.wfile.write(b'data: ' + json.dumps({'id': 'x', 'object': 'chat.completion.chunk', 'created': 1, 'model': 'falso',
                             'choices': [{'index': 0, 'delta': delta, 'finish_reason': fin}]}).encode() + b'\n\n')
        if 'tool' in paso:
            ev({'role': 'assistant', 'tool_calls': [{'index': 0, 'id': f'c{len(VISTAS)}', 'type': 'function',
                'function': {'name': paso['tool'], 'arguments': json.dumps(paso['args'])}}]}); ev({}, 'tool_calls')
        else:
            ev({'role': 'assistant', 'content': paso['texto']}); ev({}, 'stop')
        self.wfile.write(b'data: [DONE]\n\n')


if __name__ == '__main__':
    ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1])), H).serve_forever()
