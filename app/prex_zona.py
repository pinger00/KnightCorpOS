"""La zona de esta casa: la elige su dueño al instalar (server-data/casa.json) y de ella salen los datos regionales.

    "zona": {"id": "cataluna", "pais": "es", "iso": ["ES-CT"], "nombre": "Cataluña"}

- Límites de velocidad: del mapa por donde va el coche, en cualquier país (con mapas propios, los de esta zona).
- Radares: la lista oficial de Trànsit en Cataluña; en las demás, los de OpenStreetMap.
- Tráfico en directo y agenda de fiestas: solo hay fuente abierta para Cataluña. Donde no la hay se dice, no se inventa.
"""
import re

from app.prex_casa import CASA

ZONA = CASA["zona"]
CATALUNA = ZONA["id"] == "cataluna"
NOMBRE = ZONA["nombre"] or "tu zona"
SIN_TRAFICO = f"No tengo tráfico en directo de {NOMBRE}: solo el que calcule el navegador del coche."


def paises(direccion=False):
    """Códigos de país para buscar en el mapa; None = todo el mundo. Una dirección de Cataluña también mira en Andorra."""
    pais = ZONA["pais"]
    if not pais:
        return None
    return f"{pais},ad" if direccion and pais == "es" else pais


def areas_overpass():
    """Las áreas de OpenStreetMap de la zona, para una consulta Overpass; "" si no hay zona elegida."""
    partes = [f'area["ISO3166-{2 if "-" in iso else 1}"="{iso}"];' for iso in ZONA["iso"] if re.fullmatch(r"[A-Z]{2}(-[A-Z0-9]{1,3})?", iso)]
    return f"({''.join(partes)})->.c;" if partes else ""
