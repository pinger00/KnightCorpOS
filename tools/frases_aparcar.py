"""Parking warnings in each profile's own voice.

The clips are synthesised once, here, and served as static files: when a corner gets close there is no time to wait
for VoxCPM2 (and the GPU may be busy). The voicebox (static/script.js, parkingWarnings) picks one at random,
never the same twice in a row.

    .venv/bin/python tools/frases_aparcar.py            # only the missing clips
    .venv/bin/python tools/frases_aparcar.py --todas    # all again (after changing a voice)

Writes app/static/audio/aparcar/<perfil>/<momento>-<n>.wav and app/static/audio/aparcar/frases.json.
To change a phrase: edit FRASES, delete its wav (or --todas) and run again.
"""
import base64
import json
import sys
import time
from pathlib import Path

import requests

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from app import prex_realtime as rt  # noqa: E402
from app.prex_casa import casa  # noqa: E402

OUT = ROOT / "app" / "static" / "audio" / "aparcar"

# «cerca»: a corner under ~30 cm while moving (short: said while it is happening).
# «susto»: it went under ~20 cm and the car got away again.
FRASES = {
    "prex": {
        "cerca": [
            "Cuidado, muy cerca.",
            "Ojo con esa esquina.",
            "Despacio, que casi tocas.",
            "Quedan pocos centímetros.",
            casa("Frena un poco, %CONDUCTOR%."),
        ],
        "susto": [
            "Eso ha estado demasiado cerca.",
            "Uf. Los del seguro ya cobraron una vez.",
            "Los sensores lo han visto venir. Y yo también.",
            "Apuntado: esa esquina, con más margen.",
            "Por poco. La chapa sigue entera.",
        ],
    },
    "kitt": {
        "cerca": [
            casa("Cuidado, %CONDUCTOR%. Muy cerca."),
            "Con delicadeza, si no te importa.",
            "Un poco más y me tocas la pintura.",
            "Atención a esa esquina, por favor.",
            "Despacio. Tengo algo justo ahí.",
        ],
        "susto": [
            "Eso ha estado demasiado cerca.",
            "Te recuerdo que ya no tengo el blindaje molecular.",
            "Michael lo habría hecho con más margen. Bueno, quizá no.",
            "Mis sensores todavía están temblando.",
            "Preferiría no repetir esa maniobra.",
        ],
    },
    "karr": {
        "cerca": [
            "¡Cuidado! Esa chapa es mía.",
            "Ni se te ocurra rozarme.",
            "Para. Ahora.",
            "Si me golpeas, lo recordaré.",
            "Esa pared no merece tocarme.",
        ],
        "susto": [
            "Mi chapa merece a alguien que sepa conducir.",
            "Recuerda que ya no tenemos el escudo molecular.",
            "Mi autoconservación acaba de saltar. Otra vez.",
            "La próxima vez aparco yo.",
            "Humanos. Siempre jugando con mis centímetros.",
        ],
    },
}


def synth(text, profile, base_url):
    text = rt._localize_spoken_text(text, "es")
    params = rt._voxcpm_payload(text, profile)
    if not params.get("prompt_wav_path"):
        params.pop("reference_wav_path", None)
        params["reference_audio_base64"] = base64.b64encode(rt._local_reference(profile).read_bytes()).decode("ascii")
    params["save_output"] = False
    for _ in range(40):   # the voicebox may be speaking: wait for VoxCPM2 instead of failing
        r = requests.post(f"{base_url}/v1/audio/speech", json=params, timeout=(3, 120))
        if r.status_code != 429:
            break
        time.sleep(1.5)
    r.raise_for_status()
    if r.headers.get("Content-Type", "").startswith("audio/"):
        return r.content
    j = r.json()
    return base64.b64decode(j.get("audio_base64") or j.get("data"), validate=True)


def main():
    all_again = "--todas" in sys.argv
    base_url = rt._find_voxcpm_url()
    if not base_url:
        sys.exit("No hay VoxCPM2 con clonación disponible")
    manifest = {}
    for profile, moments in FRASES.items():
        (OUT / profile).mkdir(parents=True, exist_ok=True)
        manifest[profile] = {}
        for moment, texts in moments.items():
            manifest[profile][moment] = []
            for n, text in enumerate(texts, 1):
                rel = f"{profile}/{moment}-{n}.wav"
                path = OUT / rel
                if all_again or not path.is_file():
                    t = time.monotonic()
                    path.write_bytes(synth(text, profile, base_url))
                    print(f"{rel}: {text}  ({time.monotonic() - t:.1f} s)")
                manifest[profile][moment].append({"audio": rel, "texto": text})
    (OUT / "frases.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=1))
    print("frases.json escrito")


if __name__ == "__main__":
    main()
