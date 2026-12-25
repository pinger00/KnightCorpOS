import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CHECK_PATHS = [ROOT / 'README.md', ROOT / '.env.example', *sorted((ROOT / 'docs').glob('*.md'))]
SECRET_PATTERNS = [
    re.compile(r'sk-[A-Za-z0-9_-]{20,}'),
    re.compile(r'(?i)\b(?:OPENAI_API_KEY|TESSIE_API_KEY|TESSIE_TOKEN|GOOGLE_PLACES_API_KEY|TIMEZONEDB_API_KEY|ELEVEN_LABS_API_KEY)=[^\s#]+'),
    re.compile(r'(?i)\bBearer\s+[A-Za-z0-9._-]{20,}'),
]


def test_documentation_does_not_contain_obvious_secrets():
    findings = []
    for path in CHECK_PATHS:
        text = path.read_text(errors='replace')
        for pattern in SECRET_PATTERNS:
            for match in pattern.finditer(text):
                value = match.group(0)
                if value.endswith('=') or value.split('=', 1)[-1] in {'', 'true', 'false'}:
                    continue
                findings.append(f'{path.relative_to(ROOT)}:{text[:match.start()].count(chr(10)) + 1}')
    assert findings == []
