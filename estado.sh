#!/usr/bin/env bash
# Qué hay y qué falta: en ESTE equipo y en los demás de la red (Tailscale o casa). Solo lee, no cambia nada.
# Uso: ./estado.sh            (cualquier equipo; si es el de PREX, también prueba los servicios remotos de su .env)
set -uo pipefail
AQUI=$(cd "$(dirname "$0")" && pwd); . "$AQUI/lib/idioma.sh"
[ "${1:-}" = --idioma ] && IDIOMA=${2:-}
elegir_idioma
C="$HOME/Documents/KnightOS"; SERVER="$C/prex/server"; PB="$C/prexpilot-build"; NAP="$PB/nap-java"
si()  { printf '  \033[32m✔\033[0m %-30s %s\n' "$(t "$1")" "${2:-}"; }
no()  { printf '  \033[31m✘\033[0m %-30s %s\n' "$(t "$1")" "${2:-}"; }
med() { printf '  \033[33m~\033[0m %-30s %s\n' "$(t "$1")" "${2:-}"; }
tit() { printf '\n\033[1m%s\033[0m\n' "$(t "$1")"; }
hay() { command -v "$1" >/dev/null 2>&1; }

tit 'Este equipo: $(uname -n)'
. /etc/os-release 2>/dev/null; si 'Sistema' "${PRETTY_NAME:-?} ($(uname -m))"
si 'CPU / RAM' "$(nproc) $(t 'hilos'), $(free -g | awk '/^Mem/{print $2}') GB"
si 'Disco libre (casa)' "$(df -h "$HOME" | awk 'NR==2{print $4}')"
VRAM=0
if hay nvidia-smi && nvidia-smi >/dev/null 2>&1; then
  g=$(nvidia-smi --query-gpu=name,memory.total --format=csv,noheader,nounits | sed -n 1p)
  m=${g##*, }; [[ "$m" =~ ^[0-9]+$ ]] || m=0; VRAM=$(( (m + 512) / 1024 )); si 'GPU NVIDIA' "${g%%,*} (${VRAM} GB)"
else no 'GPU NVIDIA' "$(t 'sin GPU o sin driver: no puede llevar LLM ni voz clonada')"; fi
ADB=$(command -v adb || echo "$PB/sdk/platform-tools/adb"); if [ -x "$ADB" ]; then
  for s in $("$ADB" devices 2>/dev/null | awk 'NR>1 && $2=="device"{print $1}'); do
    si 'Teléfono por USB' "$s ($("$ADB" -s "$s" shell getprop ro.product.model 2>/dev/null | tr -d '\r'))"
  done
fi

tit 'Software'
for p in git gh python3 node podman adb cloudflared tailscale; do
  hay $p && si "$p" "$($p --version 2>/dev/null | sed -n 1p | cut -c1-50)" || no "$p"
done
[ -x "$HOME/.lmstudio/bin/lms" ] && si 'LM Studio' || no 'LM Studio'
hay tailscale && { ts=$(tailscale status --self --json 2>/dev/null | python3 -c 'import json,sys;print(json.load(sys.stdin)["Self"]["DNSName"].rstrip("."))' 2>/dev/null); [ -n "$ts" ] && si 'Nombre en Tailscale' "$ts"; }

tit 'Piezas de Knight OS instaladas aquí'
for r in prex/server prex/app prexpilot-build prexpilot-build/nap-java prex-instalador; do
  [ -e "$C/$r/.git" ] && si 'repo $r' "$(git -C "$C/$r" log --oneline -1 | cut -c1-45)" || no 'repo $r'
done
[ -x "$SERVER/.venv/bin/python" ] && si 'Entorno PREX (.venv)' || no 'Entorno PREX (.venv)'
[ -x "$SERVER/.venv-tts/bin/python" ] && si 'Entorno voz clonada (.venv-tts)' || no 'Entorno voz clonada (.venv-tts)'
[ -f "$SERVER/.env" ] && si 'Configuración (.env)' || no 'Configuración (.env)' "$(t 'del kit privado')"
[ -f "$C/prex/server-data/prex.sqlite3" ] && si 'Memorias de PREX' || no 'Memorias de PREX' "$(t 'del kit privado')"
n=$(find "$HOME/.lmstudio/models" -name '*.gguf' 2>/dev/null | wc -l); [ "$n" -gt 0 ] && si 'Modelos de LM Studio' "$(t '$n ficheros GGUF')" || no 'Modelos de LM Studio'
[ -x "$PB/jdk-11.0.32.1+1/bin/java" ] && [ -x "$PB/jdk-17.0.20.1+1/bin/java" ] && si 'JDK 11 y 17' || no 'JDK 11 y 17'
[ -d "$PB/sdk/ndk/21.1.6352462" ] && si 'SDK y NDK de Android' || no 'SDK y NDK de Android'
[ -f "$PB/prexpilot.keystore" ] && si 'Llave de firma PrexPilot' || no 'Llave de firma PrexPilot' "$(t 'del kit privado')"
[ -f "$C/.signing/keystore.properties" ] && si 'Llave de firma app' || no 'Llave de firma app' "$(t 'del kit privado')"
a=$(ls -t "$NAP"/salida/*.apk 2>/dev/null | sed -n 1p); [ -n "$a" ] && si 'APK PrexPilot' "$(basename "$a")" || no 'APK PrexPilot'
[ -f "$PB/release-p30/models/scarab/policy.mnn" ] && si 'Modelos de conducción' || no 'Modelos de conducción'

tit 'Servicios en marcha aquí'
for u in prex prex-tunnel prexpilot-viaje-auto castla-relay prex-whisper prex-voxcpm; do
  st=$(systemctl --user is-active "$u" 2>/dev/null); [ "$st" = active ] && si "$u" || { systemctl --user cat "$u" >/dev/null 2>&1 && no "$u" "$st" || med "$u" "$(t 'no instalado')"; }
done

tit 'Qué papeles puede llevar este equipo'
[ "$VRAM" -ge 6 ] && si 'llm (LM Studio, gemma)' "$(t 'GPU de ${VRAM} GB')" || no 'llm' "$(t 'pide GPU NVIDIA >= 6 GB')"
[ "$VRAM" -ge 6 ] && si 'voz (voz clonada VoxCPM2)' || no 'voz' "$(t 'pide GPU NVIDIA >= 6 GB')"
[ "$VRAM" -ge 4 ] && si 'oido (Whisper en GPU)' || med 'oido' "$(t 'sin GPU: Whisper en CPU (lento) o Parakeet')"
si 'prex (servidor, memoria, Guardián)' "$(t 'cualquier Linux; mejor junto al llm')"
hay podman && si 'mapas (Nominatim/Overpass/OSRM)' || no 'mapas' "$(t 'pide Podman y ~60 GB')"
si 'compilar (PrexPilot y app)' "$(t 'cualquier Linux x86-64')"

# Si este equipo lleva PREX, comprobar dónde está cada pieza que usa (aquí o en otro equipo de la red)
if [ -f "$SERVER/.env" ]; then
  tit 'Piezas que usa PREX (según server/.env), estén donde estén'
  val() { grep -E "^$1=" "$SERVER/.env" | tail -1 | cut -d= -f2- | sed 's/[[:space:]]*#.*//'; }
  probar() {   # probar <nombre> <url> <ruta-de-salud>
    local n=$1 u=$2 p=$3; [ -z "$u" ] && { med "$n" "$(t 'sin configurar')"; return; }
    local donde; donde=$(t 'otro equipo'); case $u in *127.0.0.1*|*localhost*) donde=$(t 'aquí');; esac
    if curl -s -m4 -o /dev/null "$u$p"; then si "$n" "$donde: $u"; else no "$n" "$(t '$donde: $u no responde')"; fi
  }
  probar "PREX"                   "http://127.0.0.1:$(val PREX_PORT)" /health
  probar "LLM (LM Studio)"        "$(val LMSTUDIO_URL)" /v1/models
  probar "Oído (Whisper)"         "$(val FASTER_WHISPER_URL)" /health
  probar "Oído remoto (Whisper)"  "$(val PREX_WHISPER_REMOTE_URL)" /health
  probar "Voz clonada (VoxCPM2)"  "$(val VOXCPM_URL)" /health
  probar "Guardián"               "$(val GUARDIAN_URL)" /health
  probar "Mapas: direcciones"     "$(val PREX_NOMINATIM_URL)" /status
  probar "Mapas: radares/lugares" "$(val PREX_OVERPASS_URL)" /api/status
  probar "Mapas: rutas"           "$(val PREX_OSRM_URL)" /
  [ -n "$(val TESSIE_API_KEY)" ] && si 'Tessie (coche)' "$(t 'clave puesta (remoto)')" || no 'Tessie (coche)' "sin TESSIE_API_KEY"
  [ -f "$HOME/.config/prex/claude-token" ] && si 'Delegar a Claude' "$(t 'token puesto (remoto)')" || med 'Delegar a Claude' "sin token"
  [ -f "$HOME/.config/prex/tunnel-token" ] && si 'Túnel Cloudflare' "$(t 'token puesto')" || no 'Túnel Cloudflare' "sin token"
fi
echo
