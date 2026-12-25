"""Las frases de PrexPilot en otros idiomas (hoy, inglés), con la voz de cada perfil.

Android elige la carpeta por el idioma del teléfono: res/raw (inglés, el que sale por defecto) y res/raw-es.
Mismos momentos que tools/frases_prexpilot.py, que tiene las castellanas.

    .venv/bin/python tools/frases_prexpilot_idiomas.py <carpeta res de PrexPilot> [--todas] [--perfil=kitt]
"""
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import frases_aparcar as fa  # noqa: E402
import frases_prexpilot as fp  # noqa: E402

FRASES = {
    "en": {
        "prex": {
            "activa": "Automatic steering active.", "suelta": "You have control.", "manos": "Hands on the wheel, please.", "baja": "Hands off. Slowing down.",
            "calor": "I'm getting hot. I may let go.", "lento": "I'm short on processing power. Stay alert.", "carga": "I'm not charging. Reconnect the cable when you stop.",
            "calibra": "Calibrating the camera. Drive straight for a moment.", "lista": "Camera calibrated. I can drive now.", "colocada": "The phone is badly placed. Reposition it when you stop.",
            "panda": "I have no connection to the car.", "marcha": "Shift to drive.", "puerta": "A door is open.", "crucero": "The car's cruise control has a fault.",
            "direccion": "The steering is not responding.", "fuerza": "Ease your grip on the wheel and try again.", "noconduce": "I can't drive right now.",
            "crucero_para": "I'm no longer adjusting the speed. Cruise control is all yours.", "crucero_on": "Adaptive cruise on.", "crucero_off": "Adaptive cruise off.", "frena": "Brake now.",
            "bateria": "My battery is low. Plug me in when you stop.", "bateria_casi": "Battery almost empty. I will shut down soon.",
            "descentrado": "I'm not well centred. Say reset, or say calibrate.", "descentrado_auto": "I'm not well centred. Recalibrating the wheel.", "volante_listo": "Wheel calibrated. Disengage and engage again to apply it.",
        },
        "kitt": {
            "activa": "Automatic control engaged.", "suelta": "The control is yours.", "manos": "Hands on the wheel, please.", "baja": "Reducing speed until you return to the wheel.",
            "calor": "My circuits are heating up. Prepare to take control.", "lento": "My processor is struggling. Stay alert.", "carga": "I'm receiving no power. Reconnect the cable when we stop.",
            "calibra": "I'm calibrating the camera. Drive straight for a moment.", "lista": "Calibration complete. Whenever you're ready.", "colocada": "The phone is badly placed. Reposition it when we stop.",
            "panda": "I have lost the connection to the car.", "marcha": "I need you to shift to drive.", "puerta": "There is a door open.", "crucero": "The car's cruise control has a fault.",
            "direccion": "The steering is not responding to me.", "fuerza": "You're gripping the wheel too hard. Ease off a little and try again.", "noconduce": "I'm sorry. I can't drive right now.",
            "crucero_para": "I'm no longer adjusting the speed. Cruise control is in your hands.", "crucero_on": "Adaptive cruise engaged.", "crucero_off": "Adaptive cruise disengaged.", "frena": "Brake now.",
            "bateria": "My battery is low. Plug me in when we stop.", "bateria_casi": "Battery almost exhausted. I will have to shut down soon.",
            "descentrado": "I'm not well centred in the lane. Ask me for a reset or a calibration.", "descentrado_auto": "I'm not well centred. I'm recalibrating the wheel.", "volante_listo": "Wheel calibration ready. Disengage and engage me again to apply it.",
        },
        "karr": {
            "activa": "I'm driving.", "suelta": "All yours. Try not to crash us.", "manos": "Hands on the wheel. I won't say it again.", "baja": "No hands, no speed.",
            "calor": "I'm overheating. Soon it will be your problem.", "lento": "I'm at my limit. Stay alert.", "carga": "You're starving me of power. Reconnect the cable when you stop.",
            "calibra": "I can't see properly yet. Drive straight and let me calibrate.", "lista": "I can see now. Whenever you like.", "colocada": "I can't see a thing like this. Reposition the phone.",
            "panda": "No connection to the car. There's nothing I can do.", "marcha": "Shift to drive first.", "puerta": "Close that door.", "crucero": "Your cruise control has a fault. Not my doing.",
            "direccion": "The steering is not responding.", "fuerza": "Loosen your grip if you want me to drive.", "noconduce": "Not now.",
            "crucero_para": "I'm leaving the speed alone. Your cruise, your problem.", "crucero_on": "Adaptive cruise running.", "crucero_off": "Adaptive cruise off. All yours.", "frena": "Brake. Now.",
            "bateria": "I'm running out of battery. Plug me in when you stop.", "bateria_casi": "Battery at its limit. I'll shut down soon.",
            "descentrado": "I'm drifting off centre. Tell me reset or calibrate.", "descentrado_auto": "I'm drifting off centre. I'll fix it myself.", "volante_listo": "Wheel corrected. Disengage me and engage me again.",
        },
    },
}
CARPETA = {"en": "raw"}


def sin_ruta(texto, perfil, original):
    """El servidor de voz solo lee muestras de su carpeta: si la de aquí no está allí, se le manda dentro de la petición."""
    p = original(texto, perfil)
    if str(fa.ROOT) in (p.get("prompt_wav_path") or ""):
        p.pop("prompt_wav_path"); p.pop("prompt_text", None)
    return p


def main():
    res = Path(next(a for a in sys.argv[1:] if not a.startswith("--")))
    url = fa.rt._find_voxcpm_url() or sys.exit("No hay VoxCPM2 con clonación disponible")
    original = fa.rt._localize_spoken_text
    solo = next((a.split("=", 1)[1].split(",") for a in sys.argv if a.startswith("--perfil=")), None)
    payload = fa.rt._voxcpm_payload
    fa.rt._voxcpm_payload = lambda texto, perfil: sin_ruta(texto, perfil, payload)
    for idioma, perfiles in FRASES.items():
        fa.rt._localize_spoken_text = lambda texto, _es, i=idioma: original(texto, i)      # los números y siglas, en su idioma
        (res / CARPETA[idioma]).mkdir(exist_ok=True)
        for perfil, momentos in perfiles.items():
            assert set(momentos) == set(fp.FRASES[perfil]), (idioma, perfil)
            if solo and perfil not in solo:
                continue
            voz = perfil + "_en" if idioma == "en" else perfil      # el acento lo pone la muestra
            for momento, texto in momentos.items():
                f = res / CARPETA[idioma] / f"voz_{perfil}_{momento}.ogg"
                if f.is_file() and "--todas" not in sys.argv:
                    continue
                with tempfile.NamedTemporaryFile(suffix=".wav") as w:
                    w.write(fp.synth_whole(texto, voz, url)); w.flush()
                    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", w.name, "-map_metadata", "-1", "-c:a", "libvorbis", "-q:a", "6", str(f)], check=True)
                print(idioma, perfil, momento, flush=True)


if __name__ == "__main__":
    main()
