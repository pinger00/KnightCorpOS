#!/bin/sh
# NapScarabTest con el lazo entero: scarab.sh <can.csv> <engancha|espera> <carpeta que hace de /sdcard, con Scarab elegido>
set -eu
cd "$(dirname "$0")/../.."; JDK=${PB:-$(cd .. && pwd)}/jdk-11.0.32.1+1/bin
D=""; [ "$2" = espera ] && D="-Dprex.nap.dormir.s=8"
exec bwrap --unshare-net --die-with-parent --tmpfs / --ro-bind /usr /usr --symlink usr/lib /lib --symlink usr/lib64 /lib64 --ro-bind /etc /etc --ro-bind "$(pwd)" "$(pwd)" \
  --ro-bind "$(dirname "$JDK")" "$(dirname "$JDK")" --ro-bind "$(dirname "$1")" /can --bind "$3" /sdcard --dev /dev --proc /proc --chdir "$(pwd)" "$JDK/java" $D -cp build/nap-control-tests NapScarabTest "/can/$(basename "$1")" "$2"
