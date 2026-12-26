# Start here

[Castellano](EMPIEZA-AQUI.md) · [Back to the front page](../README.en.md)

For people who have never installed anything like this. No programming needed. Follow the steps in order: each one says what you should see.

## 1. Choose what you want

| I want… | I need | Time |
|---|---|---|
| **A. To talk to my car** | A Windows or Linux computer and an Android phone. With a 12 GB **NVIDIA** graphics card there are no fees; without it, you pay per use | An afternoon |
| **B. It to know the battery, trips and faults** | What A needs and a Tessie account (paid), or an OBD reader | 10 more minutes |
| **C. PrexPilot: steering and adaptive cruise control** (it does not brake for you) | A 2012 to 2014 Model S without Autopilot, a separate phone (tested on a Huawei P30 Pro, around €100 second-hand), parts, and experience with wiring | Several days |

Start with A. You can add the rest whenever you like without deleting anything.

**Do you have an NVIDIA card?** How it thinks and speaks depends on it:

| Card | Thinks | Speaks |
|---|---|---|
| NVIDIA, 12 GB or more | On your computer | With the KITT, KARR and PREX voices |
| NVIDIA, 6 to 11 GB | One of the two on your computer | The other, over the internet |
| Another one, or none | Over the internet, with OpenAI or Claude | Over the internet, with an OpenAI voice |

**Over the internet, one key is enough: the OpenAI one.** It thinks and speaks, but has no memory. The Claude key is optional: if you add it, Claude thinks, with memory, and OpenAI only provides the voice. With the Claude key alone, it answers **in writing**. The KITT and KARR voices only work with NVIDIA; if you have one in another computer, you can [share the work between both](MANUAL.en.md#sharing-it-between-computers).

The computer must stay **on and connected to the internet** while you drive.

## 2. Get the keys

A key is a long password that a service gives you. Have them copied before you start, and show them to nobody. They are all optional.

| Key | What for | Where |
|---|---|---|
| **Tessie** | Data from your Tesla | Sign up at [tessie.com](https://www.tessie.com), connect your car and create the key in [Settings → API](https://dash.tessie.com/settings/api) |
| **Vehicle identification number (VIN)** | Goes with Tessie | In the Tesla app or the car papers: 17 letters and digits |
| **Claude** | Optional: so it can think with memory, if your card cannot | [console.anthropic.com](https://console.anthropic.com/settings/keys). Pay per use: add credit first |
| **OpenAI** | So it can speak, if your card cannot. This key alone is enough: it also thinks, but has no memory | [platform.openai.com](https://platform.openai.com/api-keys). Pay per use, with credit. A ChatGPT subscription does not count |

## 3. Prepare the graphics card

If it is not NVIDIA, skip this step.

- **Windows:** install the [NVIDIA driver](https://www.nvidia.com/en-us/drivers/) and restart.
- **Ubuntu:** open **Software & Updates → Additional Drivers**, choose the recommended NVIDIA one and restart.
- **Debian:** follow the [Debian guide](https://wiki.debian.org/NvidiaGraphicsDrivers) and restart.

**How do I know it worked?** Open a terminal, type `nvidia-smi` and press Enter. You should see a table with the name of your card.

## 4. Install

### On Windows 10 or 11

1. Download **[KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip)**.
2. Right-click the file → **Extract All**. Do not open it from inside the ZIP.
3. In the new folder, double-click **Instalar en Windows.cmd**.
4. If Windows says it protected your PC, press **More info → Run anyway**. It appears because the program is new and has no paid signature.
5. A black window opens. Answer the language and the drive. If it asks for permission, say yes. If it asks to restart, restart: it then goes on by itself.

Do not click inside the black window: that pauses it. If it happens, press Esc.

### On Debian 13 or Ubuntu

1. Open the **Terminal**: look for it in the applications menu.
2. Copy these three lines one at a time and press Enter after each. It asks for your password; nothing shows while you type it, which is normal.

```bash
wget -O /tmp/KnightOS.deb https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb
```

```bash
sudo apt update
```

```bash
sudo apt install -y /tmp/KnightOS.deb
```

3. Open **Knight OS · Install modules** in the applications menu, or type `knightos-instalar`.

If it says your user is not in "sudoers" (it happens on Debian if you set a "root" password when installing it), type this, restart and try again:

```bash
su -c "/usr/sbin/usermod -aG sudo $USER"
```

### The wizard, the same on both

It opens in the browser. Keep pressing **Next**:

1. **Components:** leave what is already ticked. It has looked at your computer and knows what it can run.
2. **Services:** your name, your car's name (the assistant will be called that), where you drive, and the keys from step 2.
3. **Your data:** leave "New installation".
4. **Passwords:** your computer's, and a **new** one you make up. Write the new one down: you will need it to get in.
5. **Install.** Without a graphics card it takes about 10 minutes on a good connection. With the brain and voice it downloads many gigabytes: leave it alone.

If it is interrupted, open the wizard again with the same choices: it goes on where it stopped.

## 5. Check that it works

1. When it finishes, press **Open PREX**. You can also type `http://localhost:8443` in that computer's browser. The first time takes a couple of minutes.
2. Where it says **Access code**, type the new password from the previous step.
3. The voicebox appears: the bars of light, as in the series. Wait until it has checked its systems.
4. Allow the microphone and say your car's name and a question: "Kira, who are you?".

**It worked** if it answers. With the online voice, the **ALT** and speaker buttons change the voice.

| If you see… | It means… |
|---|---|
| "Voice: unavailable" | The voice is still starting. Wait five minutes. If it stays, go back to step 3 |
| It answers in writing | There is no NVIDIA card and no OpenAI key |
| "La voz de OpenAI no responde" | The OpenAI voice does not answer: the key is wrong or has no credit |
| The page does not open | It is still starting. Wait two minutes and reload |
| It does not hear you | The browser may not use the microphone, or another microphone is selected |
| It says it cannot think | The Claude key is wrong or has no credit, or the local brain is still loading |

**Knight OS · Control panel** shows what is working and what is not, and lets you restart each part. If you share the work between several computers, they all appear:

![The control panel, with two computers and a phone as an example](img/panel-en.jpg)

## 6. Take it to the car

The phone is the bridge between the car and your home. **Tailscale** is a free private network that joins them.

1. Install [Tailscale](https://tailscale.com/download) on the computer and on the phone, and sign in to both with the **same account**. On Windows, install the Windows one.
2. On the computer, open a terminal and type the lines for your system. If it gives you a link to turn on HTTPS, open it, accept and repeat.

Linux:

```bash
sudo tailscale up
```

```bash
sudo tailscale serve --bg 8443
```

Windows:

```
tailscale serve --bg 8443
```

3. It answers with an address ending in `.ts.net`. Write it down.
4. On the phone, download **[KnightCorp OS](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightCorp-OS.apk)** and open it. Android asks whether the browser may install apps: say yes. If Play Protect stops it, **More details → Install anyway**.
5. On the computer, open **Knight OS · Control panel** and press **Link a phone**. It shows a code that works once, for ten minutes.
6. In the app, type the address and that code. You can now talk to it from anywhere.

**On the Tesla's screen:**

1. Share the phone's internet (hotspot) and connect the car to that Wi-Fi.
2. In the app, open **Settings** and generate the access phrase. Then press **Send to the Tesla**.
3. Open the address shown by the app in the car's browser, and pick the words of the phrase.

The app shows two addresses. Both go straight from the car to the phone over the shared connection, without using the internet:

- **Tailscale** (`100.…`): try this one first. Checked on a Model S with the MCU2 screen.
- **Local network** (`192.168.…`): it does not need Tailscale on the phone, but some Teslas refuse it. The MCU2 certainly does.

## 7. PrexPilot

> [!CAUTION]
> **DANGER OF DEATH.** PrexPilot moves the steering wheel. It is research software, for closed circuits only. Read [the warnings](../README.en.md#danger-of-death-read-this-before-using-prexpilot) first.
>
> The wiring and the steering are not for beginners. If you do not know what a CAN bus is, do not do it: find someone who does.

**Buying something? Look at the comma four first.** It is a better choice than PrexPilot, for an old Model S too: [why, and which harness each car takes](#if-you-can-choose-a-comma-four-instead).

**Without buying anything**, you can install it on an Android phone with "PrexPilot on the phone" and see what the camera sees. It does not drive.

For the rest, in this order:

1. **Check your car:** a 2012 to 2014 Model S, without Autopilot and with cruise control. Look inside the OBD connector, under the steering wheel: holes **1 and 9 must have metal in them**. If they are empty, the harness below will not work.
2. **Buy the parts** ([list](#where-to-buy)).
3. **Open "Know my car"** on the computer. It checks the phone, the panda and the car, and guides you. It only listens: it sends nothing to the car.
4. **Connect it in the car:** harness to the OBD connector, short cable (USB-C to USB-C) from the harness to the panda, and long cable (USB-A to USB-C) from the panda to the phone. [Diagram and order](#connection-order). Before plugging in a charger, read [the warning](#for-prexpilot).
5. **Prepare the steering** with "PrexPilot EPAS", on the phone and with the car parked. This is the step that can ruin it.
6. **Test on a closed circuit**, hands on the wheel.

### Changing lane

PrexPilot **does not see if anyone is coming**: it has no rear camera and no side sensors. You are the one who looks, before and during the change:

1. **Look** at the mirrors and the blind spot, turning your head. If anyone is coming, do nothing.
2. Only if it is clear, **use the indicator**.
3. **Look again.** Someone may have appeared in those seconds.
4. If it is still clear, **give the wheel a small nudge** towards the side you want to go. That starts the change.
5. Keep your hands on the wheel, and keep looking until you are centred in the new lane.

The indicator alone, without the nudge, does not change lane. Nor does it below 32 km/h (20 mph). With the indicator on, do not push the wheel unless you want to change.

> [!WARNING]
> **If you change your mind halfway, turning the indicator off does not stop it.** Turn the wheel **firmly** yourself: PrexPilot lets go and you are in control. This works here and at any other moment. The cruise stalk releases it too.

## Where to buy

Many similar parts do not work: check the right-hand column. **As an Amazon Associate I earn from qualifying purchases.**

### For the assistant

| Part | Where | What to look for |
|---|---|---|
| NVIDIA RTX 3060 graphics card with **12 GB**, or better (optional) | [Amazon: the one we use](https://link.amazon/B06OsK4oW) | To think and speak on your own computer, with no fees. It must say **12 GB**: there is also an 8 GB 3060, where the brain and the voice do not fit together. Check first that it fits in the case and that the power supply is enough: NVIDIA recommends 550 W |
| Bluetooth OBD reader (optional) | [Amazon: Nexas NexLink](https://www.amazon.es/s?k=nexas+nexlink+obd2+bluetooth&tag=knightcorpos-21) · [OBDLink MX+](https://www.obdlink.com/products/obdlink-mxp/) | The NexLink is the one tested. Model S and X up to 2021 only |
| Cable from the Model S/X diagnostic connector to OBD2 | [Amazon](https://www.amazon.es/s?k=tesla+model+s+x+obd2+cable+diagnostico&tag=knightcorpos-21) | The same one Scan My Tesla needs. It depends on the car's year: tell the seller |

### If you can, choose a comma four instead

Before PrexPilot, look at the **[comma four](https://comma.ai/shop/comma-four)** from comma.ai. It is a device made for this, with its own cameras, a panda inside and a camera that checks you are paying attention. Far more people use and test it than ours. PrexPilot is an experiment with an old phone: it makes sense if you already have the parts or enjoy tinkering.

The comma four cost $999 in December 2026, with the harness included for the cars on its list. The Knight OS assistant works just the same with it: they are separate things.

> [!NOTE]
> **PrexPilot does not work on the comma four**, because we do not have one to adapt it and test it. Today it is an Android app, and the comma uses the software in the table. Adapting it is possible: both come from openpilot. If someone gives or lends us one, we will be delighted to try 🙂 Write to us in [Issues](../../../issues).

**Which harness each Tesla takes:**

| Your car | Harness | Software for the comma |
|---|---|---|
| Model S from 2012 to October 2014, without Autopilot | [xnor: Model S preAP](https://xnor.shop/products/model-s-preap-kit) · [konik: Model S PreAP](https://konik.ai/shop/tesla-preap-harness/). **Check pins 1 and 9 first** | [NotAutopilot](https://notautopilot.com/wiki/getting-started/what-you-need) |
| Model S with Autopilot 1 (2014 to 2016) | [xnor: Model S AP1](https://xnor.shop/products/model-s-ap1-development-harness-harnessbox) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model X with Autopilot 1 (up to 2016) | [xnor: Model X AP1](https://xnor.shop/products/model-x-hw1-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model S and X with Autopilot 2 or 2.5 (2016 to 2019) | [xnor: Model S and X AP2](https://xnor.shop/products/model-s-hw2-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model S with the HW3 computer | [xnor: Model S HW3](https://xnor.shop/products/model-s-hw3-raven-kit) | [xnor](https://github.com/xnor-tech/openpilot) |
| Model X with the HW3 computer | We have not found one: ask xnor | — |
| Model 3 from 2019 to 2023 and Model Y from 2020 to 2024, with HW2.5 or HW3 | **Tesla A**, included with the comma four | [openpilot](https://comma.ai/vehicles) |
| Model 3 from 2024 and 2025 and Model Y from 2023 to 2025, with HW4 | **Tesla B**, included with the comma four | [openpilot](https://comma.ai/vehicles) |
| Model Y with HW4.5 (since December 2025 in the US and April 2026 in Berlin) | [xnor: Model Y HW4.5](https://xnor.shop/products/model-y-hw4-5-harness) | Ask xnor |
| Model S and X with HW4 | [xnor: HW4](https://xnor.shop/products/model-3-y-hw4-harness) | In openpilot, the Model X only records. The Model S is not on its list |
| Cybertruck | We have not found one | — |

- **Which computer do I have?** Cars with Autopilot show it on the screen: Software → Additional Vehicle Information → Autopilot computer. In 2023 and 2024 cars were built with either.
- **Pins 1 and 9** are often missing on Model S cars built before June 2013. Without them, wires must be added inside the car: leave that to a professional.
- **A Model S without Autopilot** also needs a cable of about 2 metres from the OBD connector to the windscreen: [comma's OBD-C cable](https://comma.ai/shop/obd-c-cable). With a comma you do not need to buy a panda.
- We read this on the shops' and projects' pages in December 2026; we only have the 2013 Model S. Confirm with the seller before paying. It is experimental software too: the same safety warnings apply.

### For PrexPilot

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

## If you get stuck

**Ask the AI you trust.** Give it this link, which explains everything in a single file, and tell it which computer, phone and car you have:

```text
Read https://raw.githubusercontent.com/pinger00/KnightCorpOS/main/docs/FOR-YOUR-AI.md and help me install Knight OS step by step. Ask me first what I have.
```

If your AI cannot open links, download [that file](FOR-YOUR-AI.md) and attach it. Never give it keys, passwords or the VIN. An AI also makes mistakes with wiring and steering: confirm with a person who knows.

Still stuck? Copy the message you see and tell us in [Issues](../../../issues), with your system and your graphics card. **First remove** keys, addresses, the VIN and names.

The details of each part are in the [manual](MANUAL.en.md).
