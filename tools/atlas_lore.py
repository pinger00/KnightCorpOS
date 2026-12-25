"""Build Atlas "memories" from the Knight Rider scripts, from KITT's or KARR's point of view.

The local LM Studio model reads each script in chunks and writes short first-person memories
in Spanish (Spain); the result is one Markdown file per episode under <out>/<character>/.
Atlas (ATLAS_ROOT) searches those files line by line, so every line must stand on its own
and carry the episode and the names it talks about.

Usage: python tools/atlas_lore.py --character kitt --out ../server-data/atlas Goliath_819.pdf ...
"""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

import requests

SCRIPTS = Path.home() / "Baixades/KITT/scripts"
CHUNK_CHARS = 11000
CUE = re.compile(r"^(K\.?I\.?T\.?T\.?|K\.?A\.?R\.?R\.?)(\s*\(.*\))?$")

VOICES = {
    "kitt": ("KITT", "la inteligencia del Knight Industries Two Thousand"),
    "karr": ("KARR", "el Knight Automated Roving Robot, el prototipo anterior a KITT"),
}


def script_text(pdf):
    raw = subprocess.run(["pdftotext", "-layout", str(pdf), "-"], capture_output=True, text=True, check=True).stdout
    lines = []
    for line in raw.splitlines():
        line = line.strip()
        if not line or re.fullmatch(r"(\d+\.?|\(?CONTINUED\)?|CUT TO:|FADE (IN|OUT)[:.]?|DISSOLVE TO:|OMITTED)", line):
            continue
        lines.append(line)
    return "\n".join(lines)


def chunks(text):
    parts, current = [], []
    size = 0
    for line in text.splitlines():
        if size + len(line) > CHUNK_CHARS and current:
            parts.append("\n".join(current))
            current, size = [], 0
        current.append(line)
        size += len(line) + 1
    if current:
        parts.append("\n".join(current))
    return parts


def ask(url, model, system, user, max_tokens=500):
    response = requests.post(f"{url}/v1/chat/completions", json={
        "model": model, "temperature": 0.2, "max_tokens": max_tokens,
        "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
    }, timeout=300)
    response.raise_for_status()
    text = response.json()["choices"][0]["message"]["content"]
    return re.sub(r"<think>.*?</think>", "", text, flags=re.S).strip()


def episode_memories(pdf, character, url, model):
    name, who = VOICES[character]
    title = re.sub(r"_\d+$", "", pdf.stem)
    title = re.sub(r"(?<=[a-z])(?=[A-Z0-9])", " ", title)
    system = (
        f"Eres {name}, {who}. Lees un fragmento del guion (en inglés) del episodio «{title}» de tu pasado "
        "y escribes tus recuerdos en español de España, en primera persona. "
        "Solo hechos que aparecen en el fragmento: no inventes nada. Sin citas literales largas. "
        "Devuelve de 3 a 6 líneas que empiecen por '- '. Cada línea debe entenderse sola: "
        f"empieza por «{title}:» y nombra a los personajes, lugares y vehículos de los que habla. "
        "Distingue bien quién hace cada cosa: usa «yo» solo para lo que haces tú; lo que hacen Michael "
        "u otros personajes, cuéntalo con su nombre. "
        "Si en el fragmento no sales tú ni pasa nada importante, resume la trama en 1 o 2 líneas."
    )
    lines = []
    for number, part in enumerate(chunks(script_text(pdf)), 1):
        answer = ask(url, model, system, f"/no_think\nFragmento {number}:\n{part}")
        for line in answer.splitlines():
            line = re.sub(r"^\s*(?:[-*•]|\d+[.)])\s*", "", line).strip()
            if len(line) < 25 or line.lower().startswith(("fragmento", "aquí", "recuerdos")):
                continue
            if not line.startswith(f"{title}:"):
                line = f"{title}: {line}"
            lines.append(f"- {line}")
        print(f"  {title} fragmento {number}: {len(lines)} recuerdos", file=sys.stderr)
    summary = ask(url, model,
                  f"Eres {name}. Resume en 2 frases, en español de España y en primera persona, de qué trata "
                  f"el episodio «{title}» según estos recuerdos. Empieza por «{title}:». No inventes nada.",
                  "/no_think\n" + "\n".join(lines), max_tokens=200)
    return title, summary, lines


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--character", choices=sorted(VOICES), required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--url", default="http://127.0.0.1:1234")
    parser.add_argument("--model", default="qwen3.5-4b")
    parser.add_argument("scripts", nargs="+")
    args = parser.parse_args()
    out = Path(args.out).expanduser() / args.character
    out.mkdir(parents=True, exist_ok=True)
    for item in args.scripts:
        pdf = Path(item) if Path(item).is_file() else SCRIPTS / item
        title, summary, lines = episode_memories(pdf, args.character, args.url, args.model)
        name = VOICES[args.character][0]
        text = f"# {title} — recuerdos de {name}\n\n{summary.strip()}\n\n" + "\n".join(lines) + "\n"
        (out / f"{pdf.stem}.md").write_text(text, encoding="utf-8")
        print(json.dumps({"episode": title, "memories": len(lines), "file": str(out / f'{pdf.stem}.md')}, ensure_ascii=False))


if __name__ == "__main__":
    main()
