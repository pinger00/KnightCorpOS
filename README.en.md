# PrexPilot

[Castellano](README.md) · English

Driving assistance for a Tesla Model S **without Autopilot**, on an Android phone mounted on the windscreen and connected to the car with a panda.
The phone sees the road, works out where to go and turns the wheel within the limits of the car's steering.

> [!CAUTION]
> **DANGER OF DEATH.** It is an aid, not a self-driving car. You are always the driver: hands on the wheel, eyes on the road. It can be wrong or let go at
> any moment. Patching the steering can leave it unusable. Not fit for open roads. **Read [the risks and limits](PELIGRO.md) before you start.**

## What is tested and what is not

- Tested on the road with **a single car**, a pre-Autopilot Model S, and a Huawei P30 Pro.
- This version for everyone (with the assistant that checks the car and programs the panda and the steering step by step) has been tested with simulators
  of the car, the panda and the steering. **It has not been used in a real car yet.**
- **It does not look to the sides.** Before changing lane: look, use the indicator, look again, and only then nudge the wheel gently to that side.
  If you do not look, it changes even with a car coming. [Step by step](../../blob/main/docs/START-HERE.md#changing-lane).
- The assistant stops if the car is not the expected one. Other models, other years or cars with Autopilot are untested.

## Getting started

1. On the computer, "Know my car" (it comes with [the installer](../../tree/main)) checks what you have and what is missing.
2. Install the app on the phone that goes in the car. It shows its texts and speaks in the phone's language: Spanish if it is in Spanish, English otherwise.
3. The app's assistant guides the rest. It saves the original steering program before changing anything and knows how to put it back.

## Building and testing

How to build it: [`COMPILAR.md`](COMPILAR.md) (in Spanish). The tests are in `evals/`: some simulate the steering and the panda;
`nap-control/` compares the control, step by step, with NotAutopilot; `idiomas/` checks that every warning is translated.

## Where it comes from

[flowpilot](README.flowpilot.md) (Flowdrive), [openpilot](https://github.com/commaai/openpilot) (comma.ai) and [NotAutopilot](https://notautopilot.com).
All the sources are in the acknowledgements of the installer's manual.
