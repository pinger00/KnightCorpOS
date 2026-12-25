# Importar la lista de comandos y configuración del modelo
from app.prex_config import *
from .debug import logger


def detect_command(question):
    """Detecta si el texto es un comando válido usando el LLM."""
    logger.info('detect_command llamado')
    try:
        prompt = commands_list + "\nDetecta si el siguiente mensaje es un comando o sinónimos del comando, o que hagan referencia al mismo y cuál es el comando. Si no es un comando, responde 'No es un comando'."
        completion = client.chat.completions.create(
            model=MODEL,
            messages=[
                {"role": "system", "content": prompt},
                {"role": "user", "content": question}
            ]
        )
        detected = completion.choices[0].message.content.strip()
        logger.info('Command detected: %s', detected)
        return detected
    except Exception as e:
        logger.error('Error al detectar comando: %s', str(e))
        return f"Error al detectar comando: {str(e)}"
