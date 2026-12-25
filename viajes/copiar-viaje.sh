#!/bin/bash
# Waits for the P30 on ADB and copies ONE day's trip to the PC: that day's sessions, CAN files and black-box
# windows from Download/prexpilot, its small top-level files (calibration, ghost photo, logs), camera videos of
# that day and the phone's logs. Checks SHA-256 file by file. Never deletes anything on the phone.
# Takes telefono.lock while copying.
#   copiar-viaje.sh [AAAA-MM-DD]            (por defecto, hoy)
#   P30_SERIAL=... copiar-viaje.sh ...      (por defecto, P30_SERIE)
set -u
DAY=${1:-$(date +%F)}
DAYC=${DAY//-/}
S=${P30_SERIAL:-${P30_SERIE:?falta P30_SERIE: el número de serie del móvil (adb devices)}}
DEST=${DEST:-$HOME/Documents/KnightOS/prexpilot-build/viajes/$DAY}   # viaje-auto.sh lo manda al disco de copias
LOCK=$HOME/Documents/KnightOS/telefono.lock
PY=$HOME/Documents/KnightOS/prex/server/.venv/bin/python
R=/sdcard/Download/prexpilot
# The continuous black box (1.37) is ~29 GB/h; SIN_CONTINUA=1 leaves its windows on the phone (plan-continuo, CAN
# and the rest are still copied). plan-continuo is copied too (it was missing).
CONTINUA=""
[ "${SIN_CONTINUA:-0}" = 1 ] && CONTINUA="! -name '*-continua*'"
a() { adb -s "$S" "$@"; }

echo "Esperando al P30 ($S)..."
until [ "$(adb -s "$S" get-state 2>/dev/null)" = device ]; do sleep 30; done
# Somebody else's lock that has not expired: wait for it.
while [ -e "$LOCK" ] && "$PY" -c '
import json, sys, datetime as d
l = json.load(open(sys.argv[1]))
sys.exit(0 if l.get("owner") != "viajes" and d.datetime.fromisoformat(l["expires"]) > d.datetime.now().astimezone() else 1)' "$LOCK" 2>/dev/null
do echo "P30 reservado: $(cat "$LOCK")"; sleep 60; done
printf '{"owner": "viajes", "serial": "%s", "purpose": "copiar al PC los datos del viaje %s (solo lectura)", "expires": "%s"}\n' \
    "$S" "$DAY" "$(date -d "+120 min" --iso-8601=seconds)" > "$LOCK"
trap '[ -e "$LOCK" ] && grep -q "\"owner\": \"viajes\"" "$LOCK" && rm -f "$LOCK"' EXIT

mkdir -p "$DEST"/{videos,prexpilot,logs}
# What belongs to that day, as paths relative to Download/prexpilot (every file inside those folders).
a shell "cd $R && { find . -maxdepth 1 -type f; \
  find ./viajes/v11 -maxdepth 1 -name '${DAY}_*' -exec find {} -type f \; ; \
  find ./can -maxdepth 1 -type f -name '${DAY}_*'; \
  find ./caja-negra -maxdepth 1 -name '${DAYC}-*' ! -name '.partial-*' $CONTINUA -exec find {} -type f \; ; \
  find ./plan-continuo -maxdepth 1 -name '${DAYC}-*' -exec find {} -type f \; ; \
  find ./pruebas-previas -maxdepth 1 -name '${DAY}_*' -exec find {} -type f \; ; \
  find ./nap-sombra -maxdepth 1 -type f -name '${DAYC}-*'; \
  ls ./nap-control/eventos.txt ./nap-control/paramsd.csv ./nap-control/crucero.csv ./nap-control/curvas.csv ./nap-control/centrado.csv ./viajes/carga.csv; } 2>/dev/null" \
    | tr -d '\r' | sed 's|^\./||' | sort > "$DEST/logs/lista-telefono.txt"
echo "Archivos de $DAY en el teléfono: $(wc -l < "$DEST/logs/lista-telefono.txt")"
fail=0
while read -r f; do
    mkdir -p "$DEST/prexpilot/$(dirname "$f")"
    a pull "$R/$f" "$DEST/prexpilot/$f" < /dev/null >/dev/null || { echo "FALLO copiando $f"; fail=1; }
done < "$DEST/logs/lista-telefono.txt"

# Videos of that day, wherever the camera or a screen recorder put them.
a shell "find /sdcard/DCIM /sdcard/Movies /sdcard/Pictures -type f \( -iname '*.mp4' -o -iname '*.3gp' -o -iname '*.mkv' -o -iname '*.mov' \) -exec stat -c '%y|%s|%n' {} +" 2>/dev/null \
    | tr -d '\r' | grep "^$DAY" > "$DEST/logs/videos-telefono.txt"
while IFS='|' read -r _ _ path; do
    rel=videos/${path#/sdcard/}      # con su carpeta: la cámara y la grabadora pueden repetir nombre
    mkdir -p "$DEST/$(dirname "$rel")"
    a pull "$path" "$DEST/$rel" < /dev/null >/dev/null || { echo "FALLO copiando $path"; fail=1; }
done < "$DEST/logs/videos-telefono.txt"

a logcat -d -v time > "$DEST/logs/logcat.txt"
a logcat -b crash -d -v time > "$DEST/logs/crash.txt"
a shell dumpsys thermalservice > "$DEST/logs/thermal.txt"
a shell dumpsys battery > "$DEST/logs/battery.txt"
a shell dumpsys usb > "$DEST/logs/usb.txt"
a shell ls -la /sdcard/flowpilot/ > "$DEST/logs/flags.txt"
a shell dumpsys package fyi.knightcorp.prexpilot | grep -m2 -e versionName -e versionCode > "$DEST/logs/version.txt"

# Same bytes on both sides, file by file (only the files copied above). What the app was still writing while it was
# copied (logs, CSV) differs: those files are copied again, up to twice.
en_pc() {
    (cd "$DEST/prexpilot" && sed 's|^|./|' "$DEST/logs/lista-telefono.txt" | xargs -r -d '\n' sha256sum | sed 's|  \./|  prexpilot/|')
    (cd "$DEST" && cut -d'|' -f3- logs/videos-telefono.txt | sed 's|^/sdcard/|videos/|' | xargs -r -d '\n' sha256sum)
}
en_telefono() {
    a shell "cd $R && sed 's|^|./|' | tr '\n' '\0' | xargs -0 sha256sum" < "$DEST/logs/lista-telefono.txt" | tr -d '\r' | sed 's|  \./|  prexpilot/|'
    while IFS='|' read -r _ _ path; do a shell "sha256sum $(printf %s "$path" | sed "s/'/'\\\\''/g; s/^/'/; s/\$/'/")" < /dev/null | tr -d '\r' | sed 's|  /sdcard/|  videos/|'; done < "$DEST/logs/videos-telefono.txt"
}
iguales=0
for vuelta in 1 2 3; do
    en_pc | sort -k2 > "$DEST/sha256-pc.txt"
    en_telefono | sort -k2 > "$DEST/sha256-telefono.txt"
    diff "$DEST/sha256-pc.txt" "$DEST/sha256-telefono.txt" > "$DEST/logs/sha256-diferencias.txt" && { iguales=1; break; }
    [ $vuelta = 3 ] && break
    sed -n 's/^[<>] [0-9a-f]*  //p' "$DEST/logs/sha256-diferencias.txt" | sort -u | while read -r f; do
        case $f in prexpilot/*) de=$R/${f#prexpilot/};; videos/*) de=/sdcard/${f#videos/};; *) continue;; esac
        a pull "$de" "$DEST/$f" < /dev/null >/dev/null
    done
done
if [ $fail = 0 ] && [ $iguales = 1 ]; then
    echo "SHA256 coinciden: $(wc -l < "$DEST/sha256-pc.txt") archivos"
else
    fail=1
    echo "SHA256 NO coinciden o hubo fallos, ver logs/sha256-diferencias.txt"
fi
echo "Sesiones: $(ls "$DEST/prexpilot/viajes/v11" 2>/dev/null | wc -l)  CAN: $(ls "$DEST/prexpilot/can" 2>/dev/null | wc -l)  ventanas caja negra: $(ls "$DEST/prexpilot/caja-negra" 2>/dev/null | wc -l)  videos: $(wc -l < "$DEST/logs/videos-telefono.txt")  tamaño: $(du -sh "$DEST" | cut -f1)"
[ $fail = 0 ] || { echo "Copia INCOMPLETA en $DEST: repítela"; exit 1; }
echo "Copiado en $DEST"
