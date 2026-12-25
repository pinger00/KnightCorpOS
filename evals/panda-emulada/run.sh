#!/bin/sh
# La app de verdad contra los binarios de verdad de la panda, sin nada real enchufado.
#   1. PandaPrograma graba la panda emulada con cuatro arranques reales y cortes en cada orden (TODO=1: los 3654).
#   2. EpasFlasher atraviesa el programa real de la panda y su CAN hasta una dirección simulada.
# Con un Android emulado (a mano): android/ lleva el cable USB/IP (enchufe.c, dentro del emulador, con setenforce 0 y
# android.hardware.usb.host declarado), el APK sin lib/ (apk_sin_lib.py) y los recorridos (feos.py, asistente.py);
# en el PC, COCHE=<lectura> EPAS_CLAVE=<Clave.java> panda.py usbip 3240 <arranque> comma. Siempre adb -s emulator-XXXX.
# No demuestra: la electrónica, los tiempos exactos ni la memoria real de la panda y de la dirección, ni el USB de cada móvil.
set -eu
cd "$(dirname "$0")/../.."
B=${PB:-$(cd .. && pwd)}; J=$B/jdk-11.0.32.1+1/bin; O=build/panda-emulada; mkdir -p "$O"; C=common/java/ai.flow.common; T=evals/panda-emulada
export PANDA_SO=$PWD/$O/h7.so
"$J/javac" -nowarn -d "$O" $C/EpasPanda.java $C/EpasUds.java $C/EpasFlasher.java $C/EpasGuard.java $C/EpasCoche.java $C/EpasPasos.java $C/EpasEnsayo.java $C/PandaPrograma.java $C/nap/NapArming.java $T/PandaRealTest.java $T/CadenaTest.java
P=deps/nap-openpilot
for a in $P/panda/board/obj/bootstub.panda_h7.bin panda-miercoles/build-2b70/tests/hitl/known_bootstub/bootstub.panda_h7.bin \
    flowpilot/panda/tests/automated/known_bootstub/bootstub.panda_h7.bin $P/selfdrive/pandad/tests/bootstub.panda_h7.bin; do
  echo "== arranque $a"; "$J/java" -cp "$O" ai.flow.common.PandaRealTest android/res/raw $T/panda.py "$B/$a" $([ "${TODO:-}" ] && echo 1 || echo 30)
done
rm -rf "$O/fw"; "$J/java" -cp "$O" ai.flow.common.CadenaTest $T/panda.py $B/$P/panda/board/obj/bootstub.panda_h7.bin $B/$P/scripts/nap/firmware/epas-firmware-0x7000-0x45fff.bin android/res/raw/epas_bootloader.bin "$O/fw"
