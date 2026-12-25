# KnightCorp Core: the server

[Castellano](README.md) · English

The assistant that talks to you in the car. It goes by the name you give your car; inside the code it is called "PREX".

- Voice conversation with three personalities (KITT, KARR and its own), using a local model in LM Studio or Claude over the internet.
- Its own memory, which starts empty, and the stories from the series (`atlas-recuerdos` branch).
- Warnings about the route: traffic, speed cameras, limits, parking.
- **Guardian** (`guardian/`): the state of the car, its trends and a PDF report. It informs; it sends nothing to the car.
- The dashboard and the voicebox for the Tesla's screen.

## Installing it

The normal way is the installer ([`main`](../../tree/main)): it prepares Python, the models and the services, and asks for the car's name, yours and your
keys.

By hand, on Linux with Python 3.11 or later:

```bash
./install.sh
cp .env.example .env    # password, keys and services; each option is explained there (in Spanish)
./exec.sh
```

It opens at the address it prints when it starts. `/nombre` is where you adjust how the car's name is pronounced and heard.
For English, set `PREX_DEFAULT_LANGUAGE=en` in `.env`.

## Where things are

| Folder | What it holds |
|---|---|
| `app/` | the server (Flask), the pages and the sample voices |
| `app/idiomas/`, `app/static/idioma-en.js` | the languages: what it says and understands, and the pages |
| `guardian/` | Guardian, a separate service that only listens on this computer |
| `tts/` | the cloned voice (VoxCPM2), another service |
| `prototipos/salpicadero/` | where the dashboard comes from: change it here and run `construir.py` |
| `tools/` | utilities: recorded phrases, replaying conversations, pairing a phone |
| `tests/`, `guardian/tests/` | the tests |

What is yours (name, passwords, memories, trips) is kept in `../server-data` and in `.env`, never in the repository.

## Testing

```bash
.venv/bin/python -m pytest -q tests
(cd guardian && ../.venv/bin/python -m pytest -q tests)
node --test tests/*.cjs
```

Login security is described in [`docs/LOGIN_SECURITY.md`](docs/LOGIN_SECURITY.md) and third-party licences in
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). The projects it builds on, with links: [on the front page](../../blob/main/README.en.md).
