# Knight OS: manual

## The pieces

| Piece | What it does | What it needs |
|---|---|---|
| **KnightCorp Core** | PREX, your car assistant: conversation, memory, alerts and Guardian | 64-bit Linux or Windows 10/11, 8 GB of memory |
| **Local brain** | the intelligence behind PREX on your computer, no fees | NVIDIA graphics card, 6 GB or more |
| **Cloud brain** | PREX thinks over the internet, with OpenAI or Claude, pay per use | either of the two keys |
| **Cloned voice** | the voices of KITT, KARR and PREX | NVIDIA graphics card, 6 GB or more |
| **Night models** | tidy up the memory and review alerts at night | 12 GB graphics card and 32 GB of memory |
| **Own maps** | addresses, speed cameras, limits and routes for your area | 8 GB of memory |
| **Hearing** | understands speech for a PREX on another computer | better with a graphics card |
| **PrexPilot** | the driving assistant, on a phone inside the car | 64-bit Android phone (tested on the Huawei P30 Pro) |
| **The Forge** | the code and tools to adapt everything to your car | programming skills |

A 12 GB graphics card fits the brain and the voice at the same time.

## Requirements

### The computer

| | Minimum | Recommended |
|---|---|---|
| Processor | 64-bit (x86), 4 threads | 8 threads or more |
| Memory | 8 GB | 16 GB; 32 GB for the night models |
| Graphics card | none, if it thinks and speaks over the internet (the OpenAI key is enough; adding the Claude one gives it memory). Without the OpenAI one, it answers in writing. If the voice runs on another computer of yours and there is an OpenAI key, it speaks through OpenAI (which receives the text) when that computer has not answered for over 2 minutes, or does not answer at the start. To keep everything at home, leave that key out | NVIDIA with 12 GB: brain and voice together |
| System | Debian 13 or Ubuntu; Windows 10 (version 2004) or 11 | Debian 13, the one checked |

- The card must be **NVIDIA**, with 6 GB for the brain and another 6 for the voice. AMD and Intel cards do not work. It can be in another computer of yours.
- **Windows:** virtualisation enabled in the BIOS (WSL2 needs it) and the normal NVIDIA driver.
- **Disk:** system 3 GB, assistant 12, brain 8, voice 8, hearing 6, maps 6, Forge 14 and night models 34. About 90 GB for everything.
- The computer must be **on and connected to the internet** while you drive: the assistant lives there.

### The assistant's phone

- Android 8 or later, 64-bit (ARM), with a microphone and mobile data. There is no iPhone app.
- **Tailscale** installed and active, with the same account as the computer.
- To see it on the Tesla's screen: share the phone's internet (hotspot).
- For WhatsApp: WhatsApp or WhatsApp Business on that same phone.

### The car's data

Either one, or none: a **Tessie** account (paid), or a **Bluetooth ELM327 OBD** reader that pairs in Android's settings.

### PrexPilot

| Part | You need |
|---|---|
| Car | A 2012 to 2014 Tesla Model S **without Autopilot**, with working cruise control |
| OBD connector | With pins 1 and 9. Cars from before June 2013 usually lack them: they need a cable to the diagnostic connector, fitted by someone qualified |
| Panda | Red Panda, the one tested. White, Grey and Black are untested |
| Wiring | The one that joins the panda to pins 1 and 9 |
| A separate phone | Android 8 or later, 64-bit ARM, with OpenCL, USB OTG, camera, gyroscope and GPS; 20 GB free (6 at the very least). Tested on a Huawei P30 Pro |
| Mounting | A fixed windscreen mount and power |
| Steering | The program version PrexPilot knows. The assistant reads it, and stops if it is a different one |

Before buying anything, open **Know my car**: it checks your computer, your phone, your panda and your car.

## Parts list and where to buy

Many similar parts do not work: check the right-hand column. **As an Amazon Associate I earn from qualifying purchases.**

### For the assistant

| Part | Where | What to look for |
|---|---|---|
| NVIDIA RTX 3060 graphics card with **12 GB**, or better (optional) | [Amazon: the one we use](https://link.amazon/B06OsK4oW) | To think and speak on your own computer, with no fees. It must say **12 GB**: there is also an 8 GB 3060, where the brain and the voice do not fit together. Check first that it fits in the case and that the power supply is enough: NVIDIA recommends 550 W |
| Bluetooth OBD reader (optional) | [Amazon: Nexas NexLink](https://www.amazon.es/s?k=nexas+nexlink+obd2+bluetooth&tag=knightcorpos-21) · [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) | The NexLink is the one tested. Model S and X up to 2021 only |
| Cable from the Model S/X diagnostic connector to OBD2 | [Amazon](https://www.amazon.es/s?k=tesla+model+s+x+obd2+cable+diagnostico&tag=knightcorpos-21) | The same one Scan My Tesla needs. It depends on the car's year: tell the seller |

### For PrexPilot

If you can, choose a **comma four** instead: [why, and the harness for each car](START-HERE.md#if-you-can-choose-a-comma-four-instead).

| Part | Where | What to look for |
|---|---|---|
| Red Panda | [konik.ai](https://konik.ai/shop/red-panda/) (ships from the EU) · [comma.ai](https://comma.ai/shop/red-panda) (USA) | The one tested. Comes with the USB-A to USB-A cable |
| Tesla Model S PreAP harness | [konik.ai](https://konik.ai/shop/tesla-preap-harness/) | Only if your OBD connector has pins 1 and 9 |
| Short USB-C to USB-C cable, about 50 cm | [konik.ai](https://konik.ai/shop/usb-c-cable/) | Goes from the harness to the panda. Choose **Short** |
| **Huawei P30 Pro**, second-hand or refurbished | [Back Market](https://www.backmarket.es/es-es/search?q=huawei%20p30%20pro) · [Amazon](https://www.amazon.es/s?k=huawei+p30+pro+reacondicionado&tag=knightcorpos-21) | The one we use and have tested. The normal P30 **should work**, because it has the same processor and a very similar main camera, but we have not tested it. Not the Lite: it is much slower |
| Long USB-A to USB-C data cable, about 2 m | [Amazon](https://www.amazon.es/s?k=ugreen+cable+usb+a+usb+c+datos+2m&tag=knightcorpos-21) | Goes from the panda, which sits by the OBD connector, to the phone on the windscreen. Ours is a 2 m UGREEN. It must carry **data**: charge-only cables do not work |
| USB-C adapter with USB-A and power input (optional) | [Amazon: ours](https://link.amazon/B0hGKNjmL) | Joins phone, panda and power. It must say **OTG** and **PD charging** at the same time. Read the warning below first |
| 100 W USB-C car charger (optional) | [Amazon: ours, with 6 ports](https://link.amazon/B0hfOCrUc) | Fast phone charging, but **only with the panda unplugged**. With it connected our car behaved oddly: read the warning below |
| Suction mount for the windscreen | [Amazon: ours, a magnetic Coolpow](https://link.amazon/B00zjO9Nc) | Any firm one will do. With a magnetic mount, a phone without MagSafe, such as the P30 Pro, needs a magnetic ring or case |

### Connection order

```text
Car (OBD connector) → harness → short USB-C to USB-C cable → panda → long USB-A to USB-C cable → phone
```

1. **Harness** to the car's OBD connector, under the steering wheel.
2. **Short cable, USB-C to USB-C:** from the harness to the panda's **USB-C** port.
3. **Long cable, USB-A to USB-C:** from the panda's **USB-A** port to the phone.

Do not swap them: the car's data comes in through the panda's USB-C, and goes out to the phone through its USB-A. The USB-A to USB-A cable that comes with the panda is for connecting it to the computer, not for the car.

**Where to put the phone.** Horizontal, with the camera facing forward and **as centred as possible** on the windscreen. Ours is just to the right of the mirror, below its lower edge: it does not block the view, and the camera is about 10 cm from the centre. Clean the glass, press the suction cup firmly and do not move it afterwards: if it moves, it has to be calibrated again.

> [!WARNING]
> **Charger and panda at the same time.** In our car, with the car charger, the adapter and the panda connected, the car stopped detecting the key and blocked the windows until we unplugged them. We are not sure of the cause. Since then we connect the phone **straight to the panda**. The phone does not charge while driving: set off with a full battery and, to charge it in the car, unplug the panda first.
>
> For the first tests leave **one window open** and stay near the car.

**What the konik.ai parts cost**, in December 2026: panda, €59; harness, €69; short cable, from €10. In total, **€138 plus shipping**, which depends on your country. The long cable, the phone and the mount are extra. A second-hand Huawei P30 Pro was around €100.

## What you need in the car

- **Nothing:** PREX talks, remembers, finds places and plays music, but knows nothing about the car.
- **Tessie** (paid service): battery, charging, trips, climate, location and alerts. Nothing to fit in the car.
- **ELM327 Bluetooth OBD reader:** live data. For Model S and X before the 2021 redesign; checked on a 2013 car.
- **CAN access** (panda, its wiring and preparing the steering): only for PrexPilot to drive. An advanced build that depends on
  the car model. Without it, PrexPilot shows what the camera sees but does not drive.

Before buying anything for PrexPilot, open **Know my car** (below): it tells you what you have and whether it is compatible.

> **Danger of death.** PrexPilot is for research on a closed circuit, not for open roads. Read its limits below.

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
- **It does not look to the sides.** It does not know if anyone is coming: if you use the indicator and nudge the wheel, it changes lane even with a car beside you. Always look first: [how to change lane](START-HERE.md#changing-lane).
- **It fails in:** tight bends, roadworks, worn lines, low sun, rain, fog and at night; with a dirty camera or a hot phone. It can let go of the wheel without warning.
- **Pressing the brake does not release the steering.** It lets go when you turn the wheel firmly, or with the cruise stalk. With only light force it gives way but stays active.
- **It does not check that you are paying attention.** It only feels whether you move the wheel: hands off, it warns at 30 and 45 seconds, and at 60 it lowers the speed.
- **Modifying the steering can leave it unusable or without assistance.** The wizard keeps the original and stops if anything does not match, but there is no guarantee. If you go back to the original steering, the app first takes steering away from PrexPilot.
- **Tested on a single car**, a 2013 Model S. This public version, only with simulators.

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

A match is a good sign, not proof: nobody has checked it on those cars yet. It is for reading data, not for driving. The signals are in [`forja/coches/`](../forja/coches/), ready for the Forge. [openpilot](https://comma.ai/vehicles) already supports the Model 3 and Model Y directly.

**Another car?** The Forge has a button, **Add another vehicle**, that guides the AI to adapt it. Reading its data on the on-screen display (dashboard) only listens. Making PrexPilot drive it is dangerous: the Forge does not forbid it, but shows a warning you have to accept every time.

## Know my car

It recognises your hardware, tells you whether it is compatible and checks that PrexPilot understands your car. It comes before
touching the steering. Open it from the applications menu or with `knightos-conocer`. It only looks and listens: nothing is sent to the car.

It is a wizard: each screen asks for one thing, and if you close it, it carries on where you left off. It asks about the car and
identifies the phone; the phone installs the program the panda needs (on the desk, and it can be undone); then it tells you what to do in the car and
analyses the recording. PrexPilot is made for the **Model S from 2012 to 2014 without Autopilot**.

The steering is then prepared **on the phone, inside the car**, with another wizard: the “PrexPilot EPAS” icon. Each step opens the next
one and is valid only for that day, that car and that panda. If something doesn't match, it stops and tells you what to do.

Recordings stay on the phone. The result, without positions or serial numbers, is kept in `~/.config/knightos/mi-coche.json`.

## Installing

**First time? Use [Start here](START-HERE.md)**: it goes step by step and needs no USB drive. What follows is for the Knight OS USB drive, without internet.

### Linux (Debian 13 or Ubuntu)

1. Plug in the USB drive and open a terminal in the `KnightOS-1.0` folder.
2. Run `bash instalar.sh` and type your password.
3. The wizard opens in the browser. Choose language, pieces and area. It only installs what you tick.

On other distributions (Fedora, Arch, openSUSE) it installs over the internet: `./instalar-desde-cero.sh --help`.

### Windows 10/11

1. Nothing to prepare: if WSL is missing or old, the installer updates it (with internet), asks for permission and maybe to restart. Then it goes on by itself.
2. Install the normal NVIDIA driver for Windows.
3. Double-click `Instalar en Windows.cmd` on the USB drive. The rest is the same as on Linux.
   With several drives, it asks which one to use: everything takes about 90 GB.

### What it asks

Your name, who usually rides with you, where you drive, and the keys for the services you use. Everything stays on your
computer. With the Tessie key and the VIN, PREX already knows the car's name and model. At first it **cannot touch anything in
the car**: you decide what it may control. It never unlocks the doors.

### Updating

Open the installer on the new USB, just like the first time, and under **Your computer** press **Update what is installed**. PREX stops for a few minutes.

- Your memories, keys and settings stay. Before starting, a copy is kept in `~/.local/share/knightos/antes-de-actualizar`.
- If you have changed the code, your changes are joined with the new ones. If they clash, your version stays and you are told which file.
- If the new version does not start, the previous one comes back by itself. If the power goes halfway, open the installer again: it repairs that first.
- LM Studio, the models and the phone apps do not change with that button.

Without windows: `/opt/knightos/instalador/instalar-desde-cero.sh --actualizar`

## Sharing it between computers

1. Install the pieces you want on each one.
2. On the computer that already works, open the Knight OS panel and press **+ Computer** and **Give me a code**.
3. On the new one, open its panel, press **+ Computer** and type the address and the code. It works once, for ten minutes.

From then on PREX finds the brain, the voice, the hearing and the maps by itself, wherever they are. The computers talk over
Tailscale or your home network, always with the key they exchanged.

## The Forge: keep developing

The Forge is the workshop where you improve your car: you write what you want to change and the AI of your choice prepares it.
Open it from the applications menu or with `knightos-forja`. Everything has a button:

- **Work:** opens the chat on whatever you chose to change.
- **Artificial intelligence:** at home or online; connect your account or paste a key here.
- **What to change:** PREX, the phone app, PrexPilot or the installer.
- **Add another vehicle:** explains what can be done with a different car, copies the request and opens the chat. The AI follows a step-by-step guide.
  Leave a recording of your car in `~/KnightOS/Forja/grabaciones`: without one, nothing can be checked.
- **Review the changes:** see what the AI did, and keep it or drop it (you can undo it). What you keep is stored apart: it does not start running by itself.
- **Put it to work:** appears when you keep something. With PREX, all its tests run first; if they fail or PREX does not start, everything stays as it was. With the apps, it builds them and leaves them in `~/KnightOS`: installing them on the phone is up to you. One button takes you back to before.
- **Bring up to date:** updates the copies with the latest.

To use your own background picture: `~/.config/knightos/forja-portada.jpg`.

| AI | What you need | What leaves home |
|---|---|---|
| Home (LM Studio) | a graphics card and the model loaded, with a context of 32,000 or more | nothing |
| ChatGPT, Copilot, Claude | your account | whatever the AI reads from the code copy |
| OpenAI, Anthropic, Google, OpenRouter… | an API key, pay per use | the same |

```
knightos-forja                  open it
knightos-forja chat             go straight to the chat
knightos-forja ia               see the AIs and choose one
knightos-forja ia fuera         allow online ones
knightos-forja entrar openai    connect your account or key
knightos-forja traer server     bring the work to a separate branch, without merging it
knightos-forja poner server     test it and put it to work
knightos-forja volver server    go back to before
```

- **Which one to choose:** it depends on your graphics card. With none, or a small one, use an online AI. At home, use the
  largest model that fits. You can switch at any time.
- The AI works on a copy, inside a jail: it cannot see your keys, memories or trips, nor reach what is running. With an
  online AI, it can only talk to that service and the others on the list.
- Anything that touches the steering (EPAS) or the panda can be brought over and put to work, but first a **danger of death** warning lists the files that change, and you have to accept it. In the terminal, with `--acepto-el-riesgo`.
- A small model makes mistakes and sometimes claims to have checked what it has not. Always review before merging.
- When PREX says it will ask The Forge, it uses the AI chosen here.
- To use your Claude account, Claude Code must be installed.

## Seeing it in the car

1. Install **Tailscale** on the PREX computer and on the phone, with the same account.
2. On the PREX computer: `tailscale serve --bg 8443`.
3. Send the **KnightCorp OS** app to the phone (the installer leaves it in `~/KnightOS/KnightCorp-OS.apk`), install it and type the `https://…ts.net` address Tailscale gave you and the code shown in **Control panel → Link a phone**.
4. **On the Tesla's screen:** share the phone's internet and connect the car to that network. In the app tap **Send to the Tesla**. In the car's browser open one of the two addresses shown in the app, and pick the words of the access phrase.

Both go straight from the car to the phone over the shared connection, without using the internet:

- **Tailscale** (`http://100.…`): try this one first. Tailscale must be active on the phone. Checked on a Model S with the MCU2 screen.
- **Local network** (`http://192.168.…`): it does not need Tailscale on the phone, but some Teslas do not open local addresses. The MCU2 refuses it; others have not been checked.

From the phone to your home it does use the internet, through Tailscale.

No domain or tunnel needed. The Cloudflare tunnel is an advanced option to open PREX in a browser without the app.

## WhatsApp by voice

It tells you about messages, reads them and replies with your permission. What you dictate is sent as you say it, without translating it.

**Setting it up**, once:

1. **Install** the KnightCorp OS app on the phone that has WhatsApp, and pair it. If Google's Play Protect says the app is unknown or blocks it, tap **More details → Install anyway**.
2. **Give the permission by hand.** The app cannot give it to itself: in Android's settings find **Notification access** (under Apps, Special access), open **KnightCorp OS** and turn it on.
3. **Is it greyed out, or does it say “Restricted setting”?** That happens from Android 13. Go to Settings, Apps, KnightCorp OS, the three dots at the top, **Allow restricted settings**, and repeat step 2.
4. Android will warn that the app can read your notifications, reply to messages and change settings. It is the same text for every app. Tap **Allow**.
5. Let WhatsApp show the content in its notifications. If they only say “new message”, there is nothing to read.
6. On some phones, mainly Huawei and Xiaomi, also turn off battery saving for KnightCorp OS.

**Why these warnings? Is it a virus?** No. Android shows them for any app that does not come from Google Play and asks to read notifications. Download it only from this project. KnightCorp OS looks only at WhatsApp and WhatsApp Business notifications, and sends them to your computer. If you chose an online AI or voice, the text goes through it too. If you do not want WhatsApp by voice, do not give the permission: everything else works the same.

**Using it**, with the voicebox open in the app:

| When | What you say |
|---|---|
| “You have a message from Marta. Shall I read it?” | “Yes” or “later” |
| “Do you want to reply to Marta?” | “Yes”, and you dictate the message |
| You want to know if there is anything | “Any messages?”, “read my messages” |
| You want to reply in one go | “Tell her I'll be there in ten minutes” |

Before sending, it repeats the text and waits for your “yes”.

**What it does not do**

- It does not write to people who have not written to you: it only replies to messages from the last two hours, while their notification is still on the phone.
- It cannot hear voice notes or see photos.
- It does not know about muted chats, or the one open on the screen: WhatsApp does not notify them.

**Privacy:** messages go from the phone to your computer. They do not go through the artificial intelligence, and what people write to you is not saved. The name of whoever wrote is saved, so that you can reply. To turn it off, remove the permission from step 2.

## Making it yours

- **Music:** three songs per voice are included. Create folders with yours in
  `~/Documents/KnightOS/prex/server/app/static/music/`: the folder name is what you ask for ("play rock").
- **KITT's voice:** in Spanish there are two, A and B, chosen on the **Name and voice** page of the voicebox help. In English there is one,
  from the original series.
- **Wallpaper:** chosen in the wizard: one of ours, a picture of yours, or black.
- **Language:** Spanish or English.
- **Maps:** the one for your area is downloaded when installing (internet needed) and updates itself every week. To do it now:
  in the panel, click a map and **Update maps**. The old one keeps working while the new one is prepared.

## Backups

`scripts/hacer-kit-privado.sh <folder>` saves your keys, memories, music and settings. To restore them, choose that folder in
the wizard. Do not upload it anywhere: it contains your keys.

## Faults and battery

Panel 4 of the voicebox has an **AVERIAS** (faults) tab: temperatures, the spread between modules and between cells, and the car's own
alerts that are still open.

- **Mark an alert as resolved:** with the car stopped, tap the panel to enlarge it, tap **RESUELTO** (resolved) and tap again on
  **¿SEGURO?** (sure?). **DESHACER** (undo) stays for 20 seconds. If the alert comes back, it reopens by itself.
- **Battery cells:** you need an OBD reader (OBDLink or ELM327 type) paired with the phone. They are read on their own with the car on and
  still for about 3 minutes. For now, only on older Tesla Model S and X.
- **Before worrying about the cells**, do a slow charge (at home or at an AC post) to 90 % or more and look again. After weeks of fast
  charging only, some spread is normal.
- **Car alerts, capacity and parked consumption** come from Tessie; without it you only see what the OBD gives.

The colour limits are a guide, not the manufacturer's. They do not replace a workshop.

## Uninstalling

- **Linux:** `knightos-desinstalar`. It removes programs, services and shortcuts. Your data stays, and it tells you which folders it is in.
- **Windows:** **Settings > Apps > Knight OS**, or double-click `Desinstalar de Windows.cmd` on the USB. The whole Knight OS Linux
  is deleted, memories included; first it offers to save a copy in Documents. That copy holds your keys: do not share it.

## If something fails

- The panel says what works and what does not. Click a piece to restart it or see its log.
- Repeating the installation is safe: whatever is already there is skipped.
- Anything left to do by hand is listed at the end, under **Pending**.

## Thanks

Knight OS would not exist without the work of others. Thanks to:

**PrexPilot**

- [NotAutopilot](https://notautopilot.com): how to steer a Model S without Autopilot: control, safety, the steering patch and its [manual](https://notautopilot.com/wiki), which guides “Know my car”.
- [openpilot, panda and opendbc](https://github.com/commaai/openpilot) (comma.ai): the driving models, the panda and the base of everything else.
- [flowpilot](https://github.com/flowdriveai/flowpilot) (Flowdrive): openpilot on an Android phone: PrexPilot was born from it.
- [Tinkla](https://github.com/boggyver/openpilot) (BogGyver): the first work on these Teslas and the meaning of much of the car’s data.
- [tesla-pre-ap-epas-patch](https://github.com/gregjhogan/tesla-pre-ap-epas-patch) (Greg Hogan): the original steering patch.
- [xnor wiki](https://wiki.xnor.shop): the car’s connector, cables and buses.
- [MNN](https://github.com/alibaba/MNN) (Alibaba): runs the models on the phone.

**PREX and the app**

- [Castla](https://castla.app) (Suprhimp): the app KnightCorp OS starts from.
- [Shizuku](https://github.com/RikkaApps/Shizuku) (Rikka): the permissions to mirror the phone screen.
- [cloudflared](https://github.com/cloudflare/cloudflared) (Cloudflare) and [Tailscale](https://tailscale.com): the way from the car to your home.
- [Kitt dashboard](https://codepen.io/afalchi82/pen/GybmqO) (afalchi82): the voicebox design.
- [OVMS](https://www.openvehicles.com): how to read the battery and motor through OBD.
- [tesla-alerts-dictionary](https://github.com/core-hacked/tesla-alerts-dictionary): what each car alert means.
- [engine-sim](https://github.com/ange-yaghi/engine-sim) (Ange Yaghi): the V8 sound.
- [VoxCPM](https://github.com/OpenBMB/VoxCPM) (OpenBMB): the voices.
- [Whisper](https://github.com/openai/whisper), [faster-whisper](https://github.com/SYSTRAN/faster-whisper), [Vosk](https://alphacephei.com/vosk), [Parakeet](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) (NVIDIA), [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) and [SpeechBrain](https://speechbrain.github.io): understanding what you say and knowing who is speaking.
- [Gemma](https://ai.google.dev/gemma) (Google) and [Qwen](https://github.com/QwenLM) (Alibaba), with [LM Studio](https://lmstudio.ai): the home brain.
- [Tessie](https://tessie.com): the car’s data over the internet.
- [OpenStreetMap](https://www.openstreetmap.org/copyright) and its contributors, [OSRM](https://github.com/Project-OSRM/osrm-backend), [Nominatim](https://github.com/osm-search/Nominatim) and [Overpass](https://github.com/drolbr/Overpass-API): the maps, addresses and routes.

**The Forge**

- [OpenCode](https://github.com/anomalyco/opencode): the coding chat.

And to the series *Knight Rider*, for KITT. The full licences and notices come with the code of each part.

None of these projects is responsible for Knight OS or endorses it. Neither does Tesla.
