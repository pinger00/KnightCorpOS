"""Is it open now? A small reader for OpenStreetMap opening_hours ("Mo-Fr 09:00-14:00,17:00-20:00;
Sa 10:00-14:00", "24/7", "Mo-Su 08:00-22:00", "PH off"). Anything it cannot read is unknown,
never a guess (say «horario desconocido» rather than invent)."""
import re
from datetime import datetime

DAYS = ["mo", "tu", "we", "th", "fr", "sa", "su"]


def _days(spec):
    out = set()
    for part in spec.split(","):
        part = part.strip().lower()
        if "-" in part:
            a, b = part.split("-", 1)
            if a in DAYS and b in DAYS:
                i, j = DAYS.index(a), DAYS.index(b)
                out.update(DAYS[k % 7] for k in range(i, i + ((j - i) % 7) + 1))
            else:
                return None
        elif part in DAYS:
            out.add(part)
        else:
            return None
    return out


def is_open(value, now=None):
    """True / False when the rule says so; None when unknown or not understood."""
    if not value:
        return None
    now = now or datetime.now()
    text = str(value).strip()
    if text == "24/7":
        return True
    today = DAYS[now.weekday()]
    minutes = now.hour * 60 + now.minute
    verdict = None
    for rule in text.split(";"):
        rule = rule.strip()
        if not rule or rule.lower().startswith("ph"):
            continue
        m = re.fullmatch(r"(?:([A-Za-z,\- ]+?)\s+)?((?:\d{1,2}:\d{2}-\d{1,2}:\d{2}(?:\s*,\s*)?)+|off|closed)", rule)
        if not m:
            return None
        days = _days(m.group(1)) if m.group(1) else set(DAYS)
        if days is None:
            return None
        if today not in days:
            continue
        if m.group(2) in ("off", "closed"):
            verdict = False
            continue
        verdict = False
        for a, b in re.findall(r"(\d{1,2}:\d{2})-(\d{1,2}:\d{2})", m.group(2)):
            h1, m1 = map(int, a.split(":"))
            h2, m2 = map(int, b.split(":"))
            start, end = h1 * 60 + m1, h2 * 60 + m2
            if (start <= minutes < end) or (end <= start and (minutes >= start or minutes < end)):
                verdict = True
                break
    return verdict if verdict is not None else (False if any(r.strip() for r in text.split(";")) else None)
