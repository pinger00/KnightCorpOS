import asyncio
import websockets
import json
import os
import base64
from dotenv import load_dotenv

# Cargar las variables de entorno desde el archivo .env
load_dotenv(dotenv_path=os.path.join(os.path.dirname(__file__), '..', '.env'))

# Obtener la API Key de OpenAI desde las variables de entorno
OPENAI_API_KEY = os.getenv('OPENAI_API_KEY')

# Verificar si la clave API está presente
if not OPENAI_API_KEY:
    raise ValueError("La clave API de OpenAI no está configurada. Asegúrate de configurar la variable de entorno 'OPENAI_API_KEY' en el archivo .env.")

# URL de la API Realtime
REALTIME_API_URL = "wss://api.openai.com/v1/realtime?model=gpt-4o-realtime-preview-2024-10-01"

async def generate_audio_response(message_text):
    """
    Función para conectarse a la API Realtime de OpenAI y recibir un audio generado.
    """
    headers = {
        "Authorization": f"Bearer {OPENAI_API_KEY}",
        "OpenAI-Beta": "realtime=v1",
    }
    try:
        # Conectarse al WebSocket
        async with websockets.connect(REALTIME_API_URL, extra_headers=headers) as ws:
            # Notificar conexión
            print("Conectado al servidor de OpenAI Realtime API")
            
            # Crear el evento de conversación y enviar el mensaje del usuario
            event = {
                "type": "conversation.item.create",
                "item": {
                    "type": "message",
                    "role": "user",
                    "content": [{
                        "type": "input_text",
                        "text": message_text
                    }]
                }
            }
            await ws.send(json.dumps(event))
            
            # Esperar y recibir el mensaje de respuesta
            while True:
                response = await ws.recv()
                data = json.loads(response)
                
                # Revisar si se ha recibido un audio como respuesta
                if data.get("type") == "response.audio.delta":
                    audio_chunk = data.get("audio", {}).get("audio")
                    if audio_chunk:
                        # Decodificar el audio base64
                        audio_data = base64.b64decode(audio_chunk)
                        
                        # Reproducir el audio (Ejemplo: usar un módulo específico para tu "voice box")
                        # Aquí se debería implementar la lógica para reproducir el audio
                        with open("output_audio.wav", "wb") as audio_file:
                            audio_file.write(audio_data)
                        print("Audio generado y guardado en 'output_audio.wav'")
                        break
    except Exception as e:
        print(f"Error durante la conexión o el procesamiento del audio: {str(e)}")

# Ejecutar la función de manera asincrónica
# Por ejemplo, se podría integrar con el flujo principal de la aplicación
if __name__ == "__main__":
    try:
        loop = asyncio.new_event_loop()
        asyncio.set_event_loop(loop)
        loop.run_until_complete(generate_audio_response("Hola, ¿puedes ayudarme con mi coche?"))
    except Exception as e:
        print(f"Error al ejecutar la función: {str(e)}")
