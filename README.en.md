![Knight OS](docs/img/portada.jpg)

# Knight OS

**Your car talks to you, knows you and helps you drive.**

[Castellano](README.md) · **English**

Knight OS turns a Tesla into something close to the car from Knight Rider: an assistant with its own voice and memory, called whatever you call your car, and driver assistance for the Model S cars that left the factory without Autopilot. It runs on your computer: what it knows about you stays at home.

## What it does

- **Talks with you.** Call it by your car's name and it answers with KITT's voice, KARR's or its own. In Spanish or English.
- **Remembers.** It has its own memory, separate for each personality. It starts empty.
- **Warns you about the route:** traffic, speed cameras and limits. When you park, it tells you if something is very close.
- **Guardian checks the car's health:** battery, charging, consumption and trends, with a PDF report. It only informs: it is not an anti-theft alarm.
- **KITT-style display on the Tesla screen (dashboard):** lights that move with your car's voice and, around them, speed, battery and alerts. It opens in the car's browser; no part is replaced.
- **PrexPilot** keeps the car in its lane from an Android phone on the windscreen.
- **The Forge:** a workshop to change everything with the AI you choose.
- **Reads and answers your WhatsApp messages** by voice, with your permission ([how to set it up](docs/MANUAL.en.md#whatsapp-by-voice)).

| The on-screen display (dashboard), in demo mode | Guardian, with a sample car |
|---|---|
| ![The on-screen display (dashboard), in demo mode](docs/img/salpicadero.jpg) | ![Guardian, with a sample car](docs/img/guardian.jpg) |

> [!TIP]
> **Questions?** Ask the AI you trust. Give it [this file](docs/FOR-YOUR-AI.md): it explains everything and is made for it.
>
> **Buying parts for driving?** If you can, choose an [original comma four over our inventions](docs/START-HERE.md#if-you-can-choose-a-comma-four-instead). The harness for each car is there too.

## Danger of death: read this before using PrexPilot

> [!CAUTION]
> **DANGER OF DEATH.** PrexPilot turns the steering wheel of a car weighing over two tonnes. A failure can cause a crash with injuries or deaths.
>
> **Research and development software.** It is not a product or an autopilot. **Not fit for open roads: closed circuit only**, with no traffic and no people.
>
> **You are always the driver:** hands on the wheel, eyes on the road and ready to correct at any moment.
>
> **You can take back control at any moment:** turn the wheel firmly and PrexPilot lets go. From then on, you steer.
>
> **You use it at your own risk**, with no warranty of any kind. Obeying the law where you are is up to you.

Its limits:

- **It does not brake for you.** It raises or lowers the cruise control speed, but it does not press the brake or come to a full stop.
- **It does not see hazards.** It does not stop for stationary cars, pedestrians, animals, obstacles, traffic lights or signs, and it does not avoid anything.
- **It does not look to the sides.** It does not know if anyone is coming: if you use the indicator and nudge the wheel, it changes lane even with a car beside you. Always look first: [how to change lane](docs/START-HERE.md#changing-lane).
- **It fails in:** tight bends, roadworks, worn lines, low sun, rain, fog and at night; with a dirty camera or a hot phone. It can let go of the wheel without warning.
- **Pressing the brake does not release the steering.** It lets go when you turn the wheel firmly, or with the cruise stalk. With only light force it gives way but stays active.
- **It does not check that you are paying attention.** It only feels whether you move the wheel: hands off, it warns at 30 and 45 seconds, and at 60 it lowers the speed.
- **Modifying the steering can leave it unusable or without assistance.** The wizard keeps the original and stops if anything does not match, but there is no guarantee.
- **Tested on a single car**, a 2013 Model S. This public version, only with simulators.

## What you need

| For | You need |
|---|---|
| The assistant | A 64-bit PC with Linux or Windows 10/11 and 8 GB of memory |
| Thinking and speaking on your PC | An NVIDIA card with 6 GB or more (12 GB fits both the brain and the voice) |
| Thinking and speaking over the internet, without a card | An Anthropic key to think and an OpenAI key to speak, pay as you go |
| Knowing how the car is | A Tessie account (paid) or a Bluetooth ELM327 OBD reader |
| PrexPilot | A 2012 to 2014 Model S **without Autopilot**, a 64-bit Android phone (tested on a **Huawei P30 Pro**, around €100 second-hand) and a panda with its wiring |

Full detail, with disks, phones and wiring: **[requirements](docs/MANUAL.en.md#requirements)**.

You do not need all of it: it installs in parts, on one computer or spread over several.

**[The parts list and where to buy them](docs/START-HERE.md#where-to-buy):** graphics card, OBD reader, Red Panda, harness, phone and mount, with links.

## Compatibility

✅ checked · 🟡 should work, not checked · ❌ no

| Car | Years | Assistant | Data from Tessie | Data from OBD | PrexPilot |
|---|---|:-:|:-:|:-:|:-:|
| Tesla Model S without Autopilot | 2013 | ✅ | ✅ | ✅ | ✅ ¹ |
| Tesla Model S without Autopilot | 2012 and 2014 | 🟡 | 🟡 | 🟡 | 🟡 |
| Tesla Model S with Autopilot | late 2014 to 2021 | 🟡 | 🟡 | 🟡 | ❌ |
| Tesla Model X | 2015 to 2021 | 🟡 | 🟡 | 🟡 | ❌ |
| Redesigned Tesla Model S and X | from 2021 | 🟡 | 🟡 | ❌ | ❌ |
| Tesla Model 3, Model Y and Cybertruck | all | 🟡 | 🟡 | ❌ | ❌ |
| Other makes | all | 🟡 | ❌ | ❌ | ❌ |

- Autopilot hardware began in late 2014. A Model S from that year only suits PrexPilot if it does not have it: “Know my car” checks this.
- ¹ PrexPilot has been tested with a single 2013 Model S. This public version, only with simulators.
- On other makes the conversation, memory, route and music work; the car data has to be added.

| Part | Version | Runs on |
|---|---|---|
| Knight OS | 1.0 | Debian 13 (checked) and Ubuntu; 64-bit Windows 10 from version 2004 and Windows 11 |
| KnightCorp OS (app) | 1.0.25 | Android 8 or later |
| PrexPilot (app) | 2.32.5 | Android 8 or later, 64-bit; checked on a Huawei P30 Pro with Android 10 |

### Signals of older Teslas

The on-screen display (dashboard) uses 17 of the car’s messages. Compared with those published by [Tinkla](https://github.com/BogGyver/openpilot) and [comma.ai](https://github.com/commaai/openpilot):

| Car | Approx. years | Messages that match |
|---|---|---|
| Model S without Autopilot | 2012 to 2014 | All 17, checked on a 2013 car |
| Model S with Autopilot 1 | 2014 to 2016 | All 17 |
| Model S with Autopilot 2 or 2.5 | 2016 to 2019 | All 17 |
| Model S Raven | 2019 to 2021 | 15: the seat belt and the steering status differ |
| Model X with Autopilot 1, 2 or 2.5 | 2015 to 2019 | 16: the seat belt is missing |
| Model X Raven | 2019 to 2021 | Nothing has been published |

A match is a good sign, not proof: nobody has checked it on those cars yet. It is for reading data, not for driving. The signals are in [`forja/coches/`](forja/coches/), ready for the Forge. [openpilot](https://comma.ai/vehicles) already supports the Model 3 and Model Y directly.

**Another car?** The Forge has a button, **Add another vehicle**, that guides the AI to adapt it. Reading its data on the on-screen display (dashboard) only listens. Making PrexPilot drive it is dangerous: the Forge does not forbid it, but shows a warning you have to accept every time.

## Install

**⚡ [Quick start](docs/QUICK-START.md):** download this, set this up and talk to it. The bare minimum to try it.

**First time? Follow [Start here](docs/START-HERE.md):** step by step, no knowledge needed, with the keys, the shopping list and how to tell whether it worked.

**Windows 10/11:** download [KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip), extract all of it and double-click `Instalar en Windows.cmd`.

**Debian 13 or Ubuntu:** in a terminal,

```bash
wget -O /tmp/KnightOS.deb https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb
sudo apt update
sudo apt install -y /tmp/KnightOS.deb
knightos-instalar
```

Both open this wizard in the browser, where you choose:

![The setup wizard](docs/img/asistente.jpg)

**The phone apps:** [KnightCorp OS](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightCorp-OS.apk) and [PrexPilot](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/PrexPilot.apk).

> PrexPilot also needs about 300 MB of models that are not in the APK. The installer on the computer adds them, with the phone connected by USB: tick **PrexPilot on the phone**.

<details><summary>Without windows, or on another Linux distribution</summary>

```bash
git clone --single-branch https://github.com/pinger00/KnightCorpOS.git ~/Documents/KnightOS/instalador
cd ~/Documents/KnightOS/instalador
./instalar-desde-cero.sh --raiz --modulos base          # system packages; asks for your password
./instalar-desde-cero.sh --raiz --papeles prex,llm,voz  # the assistant, its brain and its voice
```

`prex` alone, without `llm` or `voz`, neither thinks nor speaks: use it if those parts are on another computer. Keys go in `~/Documents/KnightOS/prex/server/.env`. `--help` explains the rest.

</details>

Everything else: **[the manual](docs/MANUAL.en.md)**.

## The voices

They come inside and install by themselves. To hear or change them:

- **KITT, KARR and PREX:** the [samples](../../tree/knightos-server/app/private_voices) the graphics card imitates.
- **The sounds and lines from the series:** [the assistant's audio](../../tree/knightos-server/app/audio).
- **PrexPilot's alerts:** in [English](../../tree/prexpilot/android/res/raw) and in [Spanish](../../tree/prexpilot/android/res/raw-es).

## What has been tested

- The assistant and Guardian: in daily use in one car. Installation, tested from scratch on Debian 13.
- PrexPilot: development, with **a single car** and a Huawei P30 Pro. **This public version, only with simulators:** not yet in a real car.
- Windows: tested on a single computer, with an earlier version. If something fails, tell us in [Issues](../../issues).

## Your data

Your memories, keys and trips are stored on your computer. What leaves home is what the services you turn on need: Tessie, traffic or a cloud brain. At first the assistant cannot touch anything in the car; you decide what it may control. It never opens the doors.

## The parts

Everything is in this project. Each part has its own branch, and the installer downloads only the ones it needs.

| Branch | What it holds |
|---|---|
| [main](../../tree/main) | This one: the installer, the manual and the Forge |
| [knightos-server](../../tree/knightos-server) | The assistant, Guardian and the on-screen display (dashboard) |
| [knightos-app](../../tree/knightos-app) | KnightCorp OS, the phone app |
| [prexpilot](../../tree/prexpilot) | Driver assistance |
| [prexpilot-banco](../../tree/prexpilot-banco) | PrexPilot's test benches |
| [atlas-recuerdos](../../tree/atlas-recuerdos) | The stories from the series that the assistant knows |
| [castla-relay](../../tree/castla-relay) | The link that shows the phone on the car screen |

## Inside

| Folder | What it holds |
|---|---|
| `grafico/` | the setup wizard |
| `nodo/` | the control panel and the links between computers |
| `instalar-desde-cero.sh`, `pasos/`, `lib/` | what each step does; works without the wizard |
| `conf/` | single lists: components, services, areas, languages, versions |
| `paquetes/` | how the `.deb` packages and the signed repository are built |
| `servicios/`, `scripts/linux/` | what stays running |
| `windows/` | the same, inside WSL2 |
| `tests/` | `python3 -m unittest discover -s tests` |

**Add an area:** one line in `conf/zonas.json`. **Add a language:** `conf/idiomas/<code>.json` and `.tsv` here, and `app/idiomas/<code>.json` in the server. For a voice without an accent, you need a sample of each character in that language.

## Thanks

Knight OS builds on the work of others:

| For | Projects |
|---|---|
| PrexPilot and the steering | [NotAutopilot](https://notautopilot.com) · [openpilot, panda and opendbc](https://github.com/commaai/openpilot) · [flowpilot](https://github.com/flowdriveai/flowpilot) · [Tinkla](https://github.com/boggyver/openpilot) · [Greg Hogan](https://github.com/gregjhogan/tesla-pre-ap-epas-patch) · [xnor](https://wiki.xnor.shop) · [MNN](https://github.com/alibaba/MNN) |
| The app and the voicebox | [Castla](https://castla.app) · [Kitt dashboard](https://codepen.io/afalchi82/pen/GybmqO) · [Shizuku](https://github.com/RikkaApps/Shizuku) |
| Voice, hearing and sound | [VoxCPM](https://github.com/OpenBMB/VoxCPM) · [Whisper](https://github.com/openai/whisper) · [Parakeet](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) · [Vosk](https://alphacephei.com/vosk) · [SpeechBrain](https://speechbrain.github.io) · [engine-sim](https://github.com/ange-yaghi/engine-sim) |
| The brain at home | [Gemma](https://ai.google.dev/gemma) · [Qwen](https://github.com/QwenLM) · [LM Studio](https://lmstudio.ai) |
| The car's data | [OVMS](https://www.openvehicles.com) · [tesla-alerts-dictionary](https://github.com/core-hacked/tesla-alerts-dictionary) · [Tessie](https://tessie.com) |
| Maps | [OpenStreetMap](https://www.openstreetmap.org/copyright) · [OSRM](https://github.com/Project-OSRM/osrm-backend) |
| The Forge | [OpenCode](https://github.com/anomalyco/opencode) |

What each one brings: [in the manual](docs/MANUAL.en.md#thanks). None of them is responsible for Knight OS or endorses it.

A hobby project, not related to Tesla or to the owners of *Knight Rider*.
