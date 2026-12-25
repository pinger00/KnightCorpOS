"""Frases de PrexPilot con la voz de cada perfil (punto 4; el conductor: todo el sonido offline dentro de
PrexPilot, por el altavoz del P30; las frases son complementarias: van DESPUÉS del sonido y nunca lo
sustituyen).

Se sintetizan una vez aquí y se meten en la APK de PrexPilot (android/res/raw/voz_<perfil>_<momento>.wav).
Llevan la voz clonada del doblaje: derechos de terceros, nunca al repositorio público.

    .venv/bin/python tools/frases_prexpilot.py [--todas | --solo=prex_suelta] [--sin-nombre] [destino]

--sin-nombre: solo las que nombran a quien conduce, dichas sin su nombre (para la APK que vale para cualquiera).
"""
import os
import io
import sys
import time
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from frases_aparcar import rt, synth  # noqa: E402
from app.prex_casa import CONDUCTOR, casa  # noqa: E402

DEST = Path(os.path.expanduser("~/Documents/KnightOS/prexpilot-build/nap-java/android/res/raw"))

# Activa: tras el escáner (EPAS dirige). suelta: tras el pitido de salida. manos: 45 s sin manos. baja: 60 s, baja el crucero. carga: hay CAN
# pero el móvil no carga. calor: 43 °C. lento: el modelo va justo (≤ 17 planes/s). Cortas: se dicen conduciendo. calibra = NAP no engancha
# porque la cámara calibra; lista = ya calibrada; colocada = fuera de límites. «cosas no urgentes pueden ir por voz» (sin pitido delante).
# bateria al 10 %, bateria_casi al 5 %; «algo suave»: solo voz. Por qué NAP no engancha: panda, marcha, puerta, crucero, direccion, fuerza
# (agarrar fuerte), noconduce (lo demás); calor y lento reutilizan las de siempre. Descentrado (sin corrección automática), descentrado_auto
# (recalibra solo) y volante_listo (calibración lista con NAP conduciendo).
FRASES = {
    "prex": {
        "activa": "Dirección automática activa.",
        "suelta": "Tienes el control.",
        "manos": "Manos al volante, por favor.",
        "baja": "Sin manos. Bajo la velocidad.",
        "calor": "Me estoy calentando. Puede que suelte.",
        "lento": "Voy justo de cálculo. Atento.",
        "carga": "No estoy cargando. Reconecta el cable cuando pares.",
        "calibra": "Calibrando la cámara. Conduce recto un momento.",
        "lista": "Cámara calibrada. Ya puedo conducir.",
        "colocada": "El teléfono está mal colocado. Recolócalo cuando pares.",
        "panda": "No tengo conexión con el coche.",
        "marcha": "Pon la marcha D.",
        "puerta": "Hay una puerta abierta.",
        "crucero": "El crucero del coche está en fallo.",
        "direccion": "La dirección no responde.",
        "fuerza": "Aflójate un poco del volante y vuelve a probar.",
        "noconduce": "Ahora no puedo conducir.",
        "crucero_para": "Dejo de ajustar la velocidad. El crucero es solo tuyo.",
        "crucero_on": "Crucero adaptativo activado.",
        "crucero_off": "Crucero adaptativo desactivado.",
        "frena": "Frena tú.",
        "bateria": "Me queda poca batería. Conéctame cuando pares.",
        "bateria_casi": "Batería casi agotada. Pronto me apagaré.",

        "descentrado": "No voy bien centrado. Di reset, o di calibra.",
        "descentrado_auto": "No voy bien centrado. Recalibro el volante.",
        "volante_listo": "Volante calibrado. Suelta y vuelve a enganchar para aplicarlo.",
    },
    "kitt": {
        "activa": "Control automático activado.",
        "suelta": "El control es tuyo.",
        "manos": casa("%CONDUCTOR%, las manos en el volante, por favor."),
        "baja": "Reduzco la velocidad hasta que vuelvas al volante.",
        "calor": "Mis circuitos se calientan. Prepárate para tomar el control.",
        "lento": "Mi procesador va justo. Mantente atento.",
        "carga": casa("%CONDUCTOR%, no recibo energía. Vuelve a conectar el cable cuando paremos."),
        "calibra": casa("Estoy calibrando la cámara, %CONDUCTOR%. Conduce recto un momento."),
        "lista": "Calibración completa. Cuando quieras.",
        "colocada": casa("%CONDUCTOR%, el teléfono está mal colocado. Recolócalo cuando paremos."),
        "panda": casa("%CONDUCTOR%, he perdido la conexión con el coche."),
        "marcha": casa("Necesito la marcha D, %CONDUCTOR%."),
        "puerta": casa("Hay una puerta abierta, %CONDUCTOR%."),
        "crucero": "El control de crucero del coche está en fallo.",
        "direccion": "La dirección no me responde.",
        "fuerza": "Sujetas el volante con demasiada fuerza. Afloja un poco y vuelve a probar.",
        "noconduce": casa("Lo siento, %CONDUCTOR%. Ahora no puedo conducir."),
        "crucero_para": casa("%CONDUCTOR%, dejo de ajustar la velocidad. El crucero queda en tus manos."),
        "crucero_on": casa("%CONDUCTOR%, crucero adaptativo activado."),
        "crucero_off": casa("Crucero adaptativo desactivado, %CONDUCTOR%."),
        "frena": casa("%CONDUCTOR%, frena tú."),
        "bateria": casa("%CONDUCTOR%, mi batería está baja. Conéctame cuando paremos."),
        "bateria_casi": casa("%CONDUCTOR%, batería casi agotada. Pronto tendré que apagarme."),

        "descentrado": casa("%CONDUCTOR%, no voy bien centrado en el carril. Pídeme un reset o una calibración."),
        "descentrado_auto": casa("%CONDUCTOR%, no voy bien centrado. Estoy recalibrando el volante."),
        "volante_listo": "Calibración del volante lista. Suelta y vuelve a activarme para aplicarla.",
    },
    "karr": {
        "activa": "Yo conduzco.",
        "suelta": "Todo tuyo. Intenta no estrellarnos.",
        "manos": "Las manos en el volante. No lo repetiré.",
        "baja": "Sin manos, sin velocidad.",
        "calor": "Me sobrecaliento. Pronto será cosa tuya.",
        "lento": "Voy al límite. Atento.",
        "carga": "Me estás dejando sin energía. Reconecta el cable cuando pares.",
        "calibra": "Aún no veo bien. Conduce recto y déjame calibrar.",
        "lista": "Ya veo bien. Cuando quieras.",
        "colocada": "Así no veo nada. Recoloca el teléfono.",
        "panda": "Sin conexión con el coche. No puedo hacer nada.",
        "marcha": "Pon la D primero.",
        "puerta": "Cierra esa puerta.",
        "crucero": "Tu crucero está en fallo. No es cosa mía.",
        "direccion": "La dirección no responde.",
        "fuerza": "Suelta un poco el volante si quieres que conduzca yo.",
        "noconduce": "Ahora no.",
        "crucero_para": "Dejo la velocidad. Tu crucero, tu problema.",
        "crucero_on": "Crucero adaptativo en marcha.",
        "crucero_off": "Crucero adaptativo fuera. Todo tuyo.",
        "frena": "Frena tú. Ya.",
        "bateria": "Me quedo sin batería. Conéctame cuando pares.",
        "bateria_casi": "Batería al límite. Me apagaré pronto.",

        "descentrado": "Me estoy desviando del centro. Dime reset o calibra.",
        "descentrado_auto": "Me desvío del centro. Lo corrijo yo.",
        "volante_listo": "Volante corregido. Suéltame y vuelve a engancharme.",
    },
}


def _ends_in_silence(wav_bytes):
    """Una frase buena acaba en silencio; si acaba con voz, salió cortada a media sílaba."""
    import numpy as np
    w = wave.open(io.BytesIO(wav_bytes))
    x = np.abs(np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(float))
    return x.max() > 0 and x[-int(w.getframerate() * 0.03):].max() < 0.1 * x.max()


def synth_whole(text, profile, base_url, tries=4):
    for _ in range(tries):
        audio = synth(text, profile, base_url)
        if _ends_in_silence(audio):
            return audio
        print(f"   cortada, repito: {text}", flush=True)
    sys.exit(f"Siempre sale cortada: {profile} «{text}»")


def sin_nombre(texto):
    """«Alex, frena tú.» -> «Frena tú.»; «Lo siento, Alex. Ahora…» -> «Lo siento. Ahora…»."""
    texto = texto.replace(f", {CONDUCTOR}", "").replace(f"{CONDUCTOR}, ", "")
    return texto[:1].upper() + texto[1:]


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    dest = Path(args[0]) if args else DEST
    all_again = "--todas" in sys.argv
    only = next((a.split("=", 1)[1] for a in sys.argv[1:] if a.startswith("--solo=")), None)
    base_url = rt._find_voxcpm_url()
    if not base_url:
        sys.exit("No hay VoxCPM2 con clonación disponible")
    for profile, moments in FRASES.items():
        for moment, text in moments.items():
            path = dest / f"voz_{profile}_{moment}.wav"
            if only and f"{profile}_{moment}" != only:
                continue
            if "--sin-nombre" in sys.argv:
                if CONDUCTOR not in text:
                    continue
                text = sin_nombre(text)
            if all_again or only or "--sin-nombre" in sys.argv or not path.is_file():
                t = time.monotonic()
                path.write_bytes(synth_whole(text, profile, base_url))
                print(f"{path.name}: {text}  ({time.monotonic() - t:.1f} s)", flush=True)


if __name__ == "__main__":
    main()
