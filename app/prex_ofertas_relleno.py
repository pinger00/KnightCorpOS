"""Filler help offers at the end of an answer («¿Quieres que revise algo más?», «Si necesitas algo, dímelo»)."""
import re

_HELP_OFFER = re.compile(
    r"^(?:"
    r"¿?(?:quieres|te gustaría|prefieres|necesitas|deseas) que (?:te )?(?:revise|mire|analice|compruebe|consulte|investigue|haga|busque|ayude|cuente|explique)\b[^?]*\b(?:algo|alg[uú]n|otra cosa|más|en particular|en concreto|específic)[^?]*\??"
    r"|¿?(?:qu[eé]|en qu[eé]) (?:más|otra cosa)\b[^?]*\??"
    r"|¿?(?:hay )?algo más (?:que|en lo que)\b[^?]*\??"
    r"|¿?(?:necesitas|quieres) algo más\b[^?]*\??"
    r"|(?:pero |y |así que )?(?:si|cuando) (?:quieres|quieras|necesitas|necesites|prefieres|te interesa)\b[^.?!]*\b(?:d[ií]melo|dime|av[ií]same|ind[ií]camelo|ind[ií]came|me lo dices|me dices|solo tienes que|p[ií]demelo|aqu[ií] estoy|lo miramos|lo vemos)\b[^.?!]*"
    r"|(?:solo )?tienes que (?:dec[ií]rmelo|indic[aá]rmelo|ped[ií]rmelo)\b[^.?!]*"
    r"|dime qu[eé] (?:dato |quieres|necesitas|te interesa)[^.?!]*"
    r"|si quieres saber (?:algo|alg[uú]n|m[aá]s)\b[^.?!]*\bpregunta\b[^.?!]*"
    r"|(?:let me know|just let me know|tell me) (?:if|what|whenever)\b[^.?!]*"
    r"|(?:is there )?anything else[^.?!]*\??"
    r"|would you like me to (?:check|look|review) (?:anything|something) (?:else|more)[^.?!]*\??"
    r")[.!?…]*['\"]?$", re.I)
_SENTENCE = re.compile(r"[^.?!…]+(?:[.?!…]+|$)")


def is_help_offer(sentence):
    return bool(_HELP_OFFER.match(str(sentence or "").strip(" ¡\"'")))


def drop_help_offers(text):
    """Models close many answers with «¿Necesitas algo más?» / «Si quieres…, dímelo» despite the rule. Removed in code;
    kept only when it is the whole answer."""
    parts = [p.strip() for p in _SENTENCE.findall(text) if p.strip()]
    keep = [p for p in parts if not _HELP_OFFER.match(p.strip(" ¡\"'"))]
    return " ".join(keep) if keep and len(keep) < len(parts) else text
