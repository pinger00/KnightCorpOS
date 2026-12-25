"""The driver's real phrases: fill the permanent corpus from the old logs and replay it against PREX's
rules.

  frases_historico.py rellenar   copies the phrase lines of the server's logs to
  prex_corpus.CORPUS
  frases_historico.py probar     replays every phrase through the rules that need no model and lists
                                 what they would do: web searches, profile switches and Parakeet's
                                 transcripts sent to Whisper

Old logs may also hold test runs: seconds with 9 or more phrase lines, and two seconds around them, are
dropped; nobody talking produces more than 7 in a second.
"""
import ast
import collections
import json
import os
import re
import sys
from pathlib import Path

SERVER = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SERVER))
os.environ.setdefault("PREX_STARTUP_CHECKS", "false")
os.environ.setdefault("PREX_TTS_PREWARM", "false")
os.environ.setdefault("PREX_MEMORY_BACKGROUND", "false")
os.environ.setdefault("PREX_MEMORY_AUTO", "false")
os.environ.setdefault("PREX_RUNTIME_LOG", "/tmp/prex-frases-historico.log")   # replaying must not touch the real log

from app import prex_corpus  # noqa: E402

LOGS = [SERVER / "instance" / n for n in ("prex-runtime.log.2", "prex-runtime.log.1", "prex-runtime.log")]
BURST = 9
QUOTED = re.compile(r""": (['"].*['"])(?: \(voz=.*)?$""")


def _second(t):
    return t[:19]


def from_logs():
    rows = []
    for log in LOGS:
        if not log.exists():
            continue
        for line in log.read_text(encoding="utf-8", errors="ignore").splitlines():
            m = prex_corpus.LOG_LINE.match(line)
            if m and prex_corpus.kind_of(m.group(2)):
                rows.append({"t": m.group(1), "tipo": prex_corpus.kind_of(m.group(2)), "msg": m.group(2)})
    per_second = collections.Counter(_second(r["t"]) for r in rows)
    from datetime import datetime, timedelta
    bad = set()
    for sec, n in per_second.items():
        if n >= BURST:
            at = datetime.strptime(sec, "%Y-%m-%d %H:%M:%S")
            bad.update((at + timedelta(seconds=d)).strftime("%Y-%m-%d %H:%M:%S") for d in range(-2, 3))
    # What the transcribers heard is kept even inside a burst, unless the same text repeats there like a test
    # fixture («qué hora es» six times).
    in_burst = collections.Counter(r["msg"].split(":", 1)[-1] for r in rows if _second(r["t"]) in bad)
    heard = {"whisper", "parakeet", "pregunta"}
    kept, seen = [], set()
    for r in sorted(rows, key=lambda r: r["t"]):
        key = (r["t"], r["msg"])
        test_line = _second(r["t"]) in bad and (r["tipo"] not in heard or in_burst[r["msg"].split(":", 1)[-1]] >= 3)
        if test_line or key in seen:
            continue
        seen.add(key)
        kept.append(r)
    return kept, len(rows) - len(kept)


def fill():
    corpus = prex_corpus.CORPUS
    existing = [json.loads(l) for l in corpus.read_text(encoding="utf-8").splitlines()] if corpus.exists() else []
    known = {(r["t"], r["msg"]) for r in existing}
    old, dropped = from_logs()
    new = [r for r in old if (r["t"], r["msg"]) not in known]   # the live handler writes the same t and msg
    corpus.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = corpus.with_suffix(".tmp")
    with tmp.open("w", encoding="utf-8") as out:
        for r in sorted(new + existing, key=lambda r: r["t"]):
            out.write(json.dumps(r, ensure_ascii=False) + "\n")
    tmp.replace(corpus)
    kinds = collections.Counter(r["tipo"] for r in new)
    print(f"{len(new)} líneas añadidas ({dict(kinds)}); {dropped} descartadas como pruebas o repetidas; "
          f"desde {new[0]['t'][:10] if new else '-'} en {corpus}")


def said(row):
    """The phrase a pregunta or whisper line carries, or None."""
    m = re.match(r"Pregunta perfil=\w+ origen=[\w/]+: (.+)$", row["msg"]) if row["tipo"] == "pregunta" else None
    raw = m.group(1) if m else (QUOTED.search(row["msg"]).group(1) if row["tipo"] == "whisper" and QUOTED.search(row["msg"]) else None)
    try:
        return str(ast.literal_eval(raw)).strip() if raw else None
    except (ValueError, SyntaxError):
        return None


def replay():
    from app import prex_parakeet, prex_realtime as rt
    rows = [json.loads(l) for l in prex_corpus.CORPUS.read_text(encoding="utf-8").splitlines()]
    has_questions = {r["t"][:10] for r in rows if r["tipo"] == "pregunta"}
    phrases = []   # (t, text): questions, or Whisper's transcripts on days logged before «Pregunta perfil»
    for r in rows:
        text = said(r)
        if text and (r["tipo"] == "pregunta" or (r["t"][:10] not in has_questions and r["msg"].startswith("Whisper local"))):
            phrases.append((r["t"], text))
    print(f"{len(rows)} líneas, {len(phrases)} frases del {phrases[0][0][:10]} al {phrases[-1][0][:10]}\n")

    rt._last_web_search.update(query="", at=0.0)
    searches, switches, history = [], collections.Counter(), []
    clock = {"now": 0.0}
    rt.time.monotonic = lambda: clock["now"]   # replay with the log's own clock
    from datetime import datetime
    model_searches = {r["t"]: m.group(1) for r in rows if r["msg"].startswith("LM Studio solicita herramienta search_web")
                      for m in [re.search(r'"query":\s*"([^"]*)"', r["msg"])] if m}
    for t, text in phrases:
        clock["now"] = datetime.strptime(t[:19], "%Y-%m-%d %H:%M:%S").timestamp()
        call = rt._web_search_call(text, history)
        if call == "model":
            searches.append((t, text, "(el modelo escribe la consulta)"))
        elif call:
            q = json.loads(call["function"]["arguments"])["query"]
            searches.append((t, text, q))
            rt._remember_web_search(q)
        profile = rt._requested_profile(text)
        if profile:
            switches[(profile, text[:70])] += 1
        history = (history + [{"role": "user", "content": text}])[-6:]
        for mt, q in model_searches.items():   # the model's own searches after this phrase also open the window
            if mt[:16] == t[:16] and mt > t and q:
                rt._remember_web_search(q)

    print(f"BÚSQUEDAS DIRECTAS ({len(searches)}):")
    for t, text, q in searches:
        print(f"  {t[:16]}  «{text[:70]}»  ->  {q[:70]}")
    print(f"\nCAMBIOS DE PERFIL ({sum(switches.values())}):")
    for (p, text), n in sorted(switches.items()):
        print(f"  {p:5} x{n}  «{text}»")
    heard = [(r["t"], said({"tipo": "whisper", "msg": r["msg"]})) for r in rows if r["tipo"] == "parakeet"]
    heard = [(t, h) for t, h in heard if h]
    sent = [(t, h) for t, h in heard if not prex_parakeet.good_enough(h) and len(h.split()) >= 2]
    print(f"\nPARAKEET -> WHISPER por frase de 2+ palabras incompleta o no castellana ({len(sent)} de {len(heard)}):")
    for t, h in sent:
        print(f"  {t[:16]}  «{h[:70]}»")


if __name__ == "__main__":
    {"rellenar": fill, "probar": replay}.get(sys.argv[1] if len(sys.argv) > 1 else "", lambda: sys.exit(__doc__))()
