import os
import hashlib
import requests
import urllib.parse
import logging

# Importar claves de API desde el archivo de configuración.
from app.prex_config import *

# Configurar el logger para registrar mensajes de información y error.
logger = logging.getLogger(__name__)


def get_timezone_by_location(latitude, longitude):
    """
    Obtiene la zona horaria a partir de la latitud y longitud utilizando la API de TimeZoneDB.

    Args:
        latitude (float): Latitud de la ubicación.
        longitude (float): Longitud de la ubicación.

    Returns:
        str or None: El nombre de la zona horaria si la solicitud es exitosa; de lo contrario, None.
    """
    url = (
        f"http://api.timezonedb.com/v2.1/get-time-zone"
        f"?key={TIMEZONEDB_API_KEY}"
        f"&format=json"
        f"&by=position"
        f"&lat={latitude}"
        f"&lng={longitude}"
    )
    response = requests.get(url, timeout=(3, 20))
    if response.status_code == 200:
        return response.json().get("zoneName")
    else:
        logger.error("Error al obtener la zona horaria: %s", response.text)
        return None


def get_current_time(timezone):
    """
    Obtiene la hora actual en una zona horaria específica utilizando la API de TimeZoneDB.

    Args:
        timezone (str): El nombre de la zona horaria.

    Returns:
        str or None: La hora formateada si la solicitud es exitosa; de lo contrario, None.
    """
    url = (
        f"http://api.timezonedb.com/v2.1/get-time-zone"
        f"?key={TIMEZONEDB_API_KEY}"
        f"&format=json"
        f"&by=zone"
        f"&zone={timezone}"
    )
    response = requests.get(url, timeout=(3, 20))
    if response.status_code == 200:
        datetime_info = response.json().get("formatted")
        return datetime_info
    else:
        logger.error("Error al obtener la hora actual: %s", response.text)
        return None


def find_nearby_places(latitude, longitude, keyword):
    """
    Busca lugares cercanos a una ubicación utilizando la API de Google Places.

    Args:
        latitude (float): Latitud de la ubicación.
        longitude (float): Longitud de la ubicación.
        keyword (str): Palabra clave para la búsqueda (por ejemplo, 'restaurante japonés').

    Returns:
        list: Una lista de cadenas con el nombre y dirección de cada lugar encontrado.
              Si no se encuentran resultados o hay un error, se retorna una lista con un mensaje adecuado.
    """
    # Codificar el término de búsqueda para evitar problemas con caracteres especiales.
    encoded_keyword = urllib.parse.quote_plus(keyword)
    url = (
        f"https://maps.googleapis.com/maps/api/place/nearbysearch/json"
        f"?location={latitude},{longitude}"
        f"&radius=5000"
        f"&keyword={encoded_keyword}"
        f"&key={google_places_api_key}"
    )
    logger.info("Buscando lugares cercanos para: %s", keyword)
    response = requests.get(url, timeout=(3, 20))
    if response.status_code == 200:
        logger.info("Respuesta de la API: %s", response.json())
        places = response.json().get('results', [])
        if places:
            locations = []
            for place in places:
                name = place.get('name')
                address = place.get('vicinity')
                locations.append(f"{name}, {address}")
            return locations
        else:
            return [f"No se encontraron lugares cercanos para: {keyword}."]
    else:
        logger.error("Error al buscar lugares cercanos: %s", response.text)
        return [f"Error al buscar lugares cercanos para: {keyword}."]


def generate_audio_response(answer, question):
    """
    Genera un archivo de audio a partir de la respuesta de Prex utilizando la API de Eleven Labs.

    Args:
        answer (str): El texto de la respuesta que se convertirá a audio.
        question (str): La pregunta original, utilizada para generar un nombre único para el archivo.

    Returns:
        str or None: El nombre del archivo de audio generado si la solicitud es exitosa; de lo contrario, None.
    """
    try:
        # Definir la ruta al directorio donde se almacenarán los archivos de audio.
        script_dir = os.path.abspath(os.path.dirname(__file__))
        app_dir = os.path.abspath(os.path.join(script_dir, "app"))
        audio_dir = os.path.join(app_dir, "audio", "temp")

        # Asegurar que el directorio existe.
        os.makedirs(audio_dir, exist_ok=True)

        # Validar que las credenciales para Eleven Labs están definidas.
        if not eleven_labs_api_key or not voice_id:
            raise ValueError(
                "Faltan las credenciales necesarias para Eleven Labs.")

        # Configurar la solicitud a la API de Eleven Labs.
        url = f"https://api.elevenlabs.io/v1/text-to-speech/{voice_id}"
        headers = {
            'accept': 'audio/mpeg',
            'xi-api-key': eleven_labs_api_key,
            'Content-Type': 'application/json'
        }
        payload = {
            'text': answer,
            'model_id': 'eleven_multilingual_v2',
            'output_format': 'mp3_44100_128',
            'voice_settings': {
                'stability': 0.75,
                'similarity_boost': 0.75
            },
            'language_id': 'es-ES'
        }

        # Enviar la solicitud POST a la API.
        response = requests.post(url, headers=headers, json=payload, timeout=(3, 60))
        if response.status_code != 200:
            logger.error("Error en la API de Eleven Labs: %s - %s",
                         response.status_code, response.text)
            return None

        # Generar un nombre único para el archivo de audio basado en la pregunta.
        audio_filename = f"output_{hashlib.md5(question.encode()).hexdigest()}.mp3"
        audio_path = os.path.join(audio_dir, audio_filename)

        # Guardar el contenido del audio en el archivo.
        with open(audio_path, 'wb') as audio_file:
            audio_file.write(response.content)

        logger.info("Audio generado correctamente: %s", audio_path)
        return audio_filename

    except Exception as e:
        logger.error("Error al generar el audio: %s", e)
        return None
