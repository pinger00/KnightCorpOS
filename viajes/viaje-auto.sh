#!/bin/bash
# Informe automático de cada viaje. Servicio de usuario (prexpilot-viaje-auto.service): cada minuto mira si el P30
# del piloto está en el PC; al conectarlo, por cada día con archivos CAN nuevos:
#   1. con un disco de copias (DISCO_EXTERNO en ~/.config/prex/maquina.env) copia allí el día entero con
#      copiar-viaje.sh (SHA-256, nunca borra nada del móvil): prexPilot2026/viajes/auto/<día>. Sin él, o sin montar,
#      baja solo lo que pide el informe;
#   2. informe_viaje.py: informe.txt/json en la carpeta del día y el último viaje para PREX y el salpicadero
#      (prex/server-data/ultimo_viaje.json).
# Estado: ~/.local/state/prexpilot-viaje-auto/hechos.txt (archivos CAN ya copiados). Registro: .../registro.log
#   viaje-auto.sh            bucle (lo que hace el servicio)
#   viaje-auto.sh --una-vez  una pasada y sale
#   viaje-auto.sh --sembrar  marca como hechos todos los CAN que hay ahora en el móvil (al instalar)
set -u
S=${P30_SERIAL:-${P30_SERIE:-}}
[ -n "$S" ] || { echo "falta el móvil de PrexPilot: P30_SERIE en ~/.config/prex/maquina.env"; exit 0; }
B=$HOME/Documents/KnightOS/prexpilot-build/viajes
PY=$HOME/Documents/KnightOS/prex/server/.venv/bin/python
PREX=$HOME/Documents/KnightOS/prex/server-data/ultimo_viaje.json
MB=${MB:-${DISCO_EXTERNO:-}}
R=/sdcard/Download/prexpilot
E=$HOME/.local/state/prexpilot-viaje-auto
mkdir -p "$E"; touch "$E/hechos.txt"
log() { echo "[$(date '+%F %T')] $*" | tee -a "$E/registro.log"; }
conectado() { [ "$(adb -s "$S" get-state 2>/dev/null)" = device ]; }
can_movil() { adb -s "$S" shell "ls $R/can" 2>/dev/null | tr -d '\r' | grep -E '^[0-9]{4}-[0-9]{2}-[0-9]{2}_.*\.csv$' | sort; }

pasada() {
    local lista nuevos dias d dest
    lista=$(can_movil) || return
    [ -n "$lista" ] || return
    nuevos=$(comm -23 <(printf '%s\n' "$lista") <(sort -u "$E/hechos.txt"))
    [ -n "$nuevos" ] || return
    dias=$(printf '%s\n' "$nuevos" | cut -c1-10 | sort -u)
    for d in $dias; do
        if [ -n "$MB" ] && mountpoint -q "$MB"; then
            dest="$MB/prexPilot2026/viajes/auto/$d"
            log "$d: copiando a $MB"
            if DEST="$dest" timeout 4h bash "$B/copiar-viaje.sh" "$d" >> "$E/registro.log" 2>&1; then
                printf '%s\n' "$lista" | grep "^$d" >> "$E/hechos.txt"
            else
                log "$d: la copia falló o tardó más de 4 h; se repite la próxima vez"
            fi
        else
            dest="$HOME/.cache/prexpilot-viaje-auto/$d"
            log "$d: sin disco de copias, solo los datos del informe (copia pendiente)"
            mkdir -p "$dest/prexpilot/can" "$dest/prexpilot/nap-control" "$dest/prexpilot/viajes"
            for f in $(printf '%s\n' "$lista" | grep "^$d"); do adb -s "$S" pull "$R/can/$f" "$dest/prexpilot/can/" >/dev/null; done
            adb -s "$S" pull "$R/nap-control/eventos.txt" "$dest/prexpilot/nap-control/" >/dev/null
            adb -s "$S" pull "$R/nap-control/crucero.csv" "$dest/prexpilot/nap-control/" >/dev/null 2>&1
            adb -s "$S" pull "$R/nap-control/centrado.csv" "$dest/prexpilot/nap-control/" >/dev/null 2>&1
            adb -s "$S" pull "$R/viajes/carga.csv" "$dest/prexpilot/viajes/" >/dev/null
        fi
        if nice "$PY" "$B/informe_viaje.py" "$dest" --prex "$PREX" >> "$E/registro.log" 2>&1; then
            log "$d: informe hecho ($(head -c 200 "$dest/informe.txt" | tr '\n' ' '))"
        else
            log "$d: el informe falló, ver arriba"
        fi
        [ "${dest#"$HOME/.cache/"}" != "$dest" ] && rm -rf "$dest/prexpilot/can"   # el PC va justo de disco
    done
}

case "${1:-}" in
    --sembrar) can_movil >> "$E/hechos.txt"; sort -u -o "$E/hechos.txt" "$E/hechos.txt"; log "sembrado: $(wc -l < "$E/hechos.txt") CAN"; exit ;;
    --una-vez) conectado && pasada; exit ;;
esac
antes=0
while true; do
    if conectado; then
        [ $antes = 0 ] && { log "P30 conectado"; pasada; }
        antes=1
    else
        antes=0
    fi
    sleep 60
done
