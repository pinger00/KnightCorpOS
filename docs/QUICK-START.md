# Quick start: talk to your car

[Castellano](GUIA-RAPIDA.md) · [Full guide](START-HERE.md)

The bare minimum to try it on your computer. No car and no parts needed.

| To… | You need |
|---|---|
| **Talk to it** (this guide) | A computer with Windows 10/11, Debian 13 or Ubuntu |
| **Take it in the car** | The above, switched on at home, and an Android phone |
| **PrexPilot:** steering and adaptive cruise control | A 2012 to 2014 Model S without Autopilot, a separate phone, a panda and its wiring. **It moves the steering wheel and does not brake for you:** it is experimental software, for closed circuits only. [Read this first](START-HERE.md#7-prexpilot) |

## 1. Download this

- **Windows:** [KnightOS-Windows.zip](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS-Windows.zip). Right click → **Extract all**, then double click **Instalar en Windows.cmd**. If Windows blocks it: **More info → Run anyway**.
- **Linux:** [KnightOS.deb](https://github.com/pinger00/KnightCorpOS/releases/download/v1.0/KnightOS.deb). In a terminal, in the download folder, and then open **Knight OS · Install modules**:

```bash
sudo apt update && sudo apt install -y ./KnightOS.deb
```

## 2. Set this up

| Your graphics card | What you need |
|---|---|
| NVIDIA with 12 GB or more | Its [driver](https://www.nvidia.com/en-us/drivers/). No keys |
| A smaller one, another brand or none | Just one key, from [OpenAI](https://platform.openai.com/api-keys) with credit. Pay as you go; a ChatGPT subscription does not work. This way it has no memory |

In the wizard that opens:

1. **Components:** leave what is already ticked.
2. **Services:** your name, your car's name, where you drive and, if you need it, the OpenAI key. The rest can stay empty.
3. **Your data:** leave "New installation".
4. **Passwords:** your computer's and a new one to get in. Write it down.
5. **Install.** Without NVIDIA, about 10 minutes. With NVIDIA it downloads many gigabytes: leave it alone.

## 3. Talk to it

1. Press **Open PREX** and type your new password.
2. Allow the microphone.
3. Say your car's name and a question: "Kira, who are you?".

**If it answers, you are done.** If not, see [what it could be](START-HERE.md#5-check-that-it-works).

**Knight OS · Control panel** shows your computers and what is working on each. One computer is enough:

![The control panel, with two computers and a phone as an example](img/panel-en.jpg)

## Did you like it?

- [Take it to the car](START-HERE.md#6-take-it-to-the-car), with an Android phone.
- Let it know the battery and your trips: [add the Tessie key](START-HERE.md#2-get-the-keys).
