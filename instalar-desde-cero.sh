#!/usr/bin/env bash
# Knight OS desde cero: reconstruye el PC principal a partir de GitHub + la Release + el kit privado.
# Idempotente: lo que ya está, se salta. Se puede repetir tantas veces como haga falta.
#
# Uso:
#   ./instalar-desde-cero.sh --privado <kit> [--modulos a,b,c] [--release <carpeta>] [--repos-desde <carpeta>]
#                            [--raiz] [--sin-arrancar] [--forzar]
#
#   --privado <kit>        el kit privado (disco externo). Sin él no hay claves, memorias ni firma: se avisa.
#   --modulos              por defecto todos menos «base» y «p30» (esos tocan el sistema o el teléfono).
#   --release <carpeta>    usar los paquetes de la Release desde una carpeta (disco externo) en vez de GitHub.
#   --repos-desde <dir>    clonar de copias .bundle en vez de GitHub. Para pruebas o sin internet.
#   --modelos-desde <dir>  copiar los modelos de LM Studio de una carpeta (misma estructura que ~/.lmstudio/models)
#                          en vez de bajarlos; se comprueba igual su huella. Para instalar sin internet.
#   Almacén: lo que se baja de internet se toma antes de /opt/knightos/almacen (paquetes knightos-module-*)
#   o de KNIGHTOS_ALMACEN=<carpeta>. Con KNIGHTOS_LLENAR=1 lo que se baja se guarda allí (así se hace el kit).
#   --actualizar           pone al día lo que ya hay instalado (código y librerías), sin tocar tus datos;
#                          si la versión nueva no arranca, vuelve sola la de antes
#   --raiz                 permite al módulo «base» usar sudo (paquetes del sistema, cloudflared, Tailscale).
#   --sin-arrancar         instala los servicios pero no los arranca.
#   --forzar               el kit privado sobrescribe lo que ya exista.
#   --idioma es|en         idioma del instalador y de PREX (si no se da, lo pregunta al empezar).
#   --acepto-licencias-android  aceptas las licencias del SDK de Android (sin terminal no se pueden preguntar).
#   --plan                 solo dice qué instalaría, sin tocar nada. Para ver qué HAY: ./estado.sh
#
# Módulos, en orden, y qué necesitan (detalle y qué pide cada función: docs/MANUAL.md):
#   base       Debian 13 x86-64, sudo (--raiz), internet
#   repos      git; con el USB, nada; si los repositorios son privados, gh auth login
#   privado    el kit privado (disco externo)
#   release    ~25 GB libres
#   forja      bubblewrap; OpenCode (130 MB), para programar con la IA que elijas
#   servidor   GPU NVIDIA con CUDA y su driver (voz clonada VoxCPM2, Whisper), ~8 GB
#   ia         GPU NVIDIA >= 12 GB, LM Studio, ~25 GB
#   android    ~6 GB; aceptar las licencias del SDK
#   prexpilot  llave de firma de PrexPilot (kit)
#   app        llave de firma de la app (kit)
#   servicios  cloudflared + token (kit), Tailscale, node
#   p30        Huawei P30 de pruebas por USB (P30_SERIE en maquina.env); nunca el móvil del día a día
#   comprobar  nada
#
# Repartir en varios equipos de la red: --papeles en vez de --modulos (./estado.sh dice qué puede llevar cada uno)
#   prex       servidor PREX, memoria, Guardián, túnel        cualquier Linux; con el kit privado
#   llm        LM Studio + modelo de día (Gemma)               GPU NVIDIA >= 6 GB
#   noche      + modelos de noche (Qwen3.5 y Qwen4, ~33 GB)    GPU NVIDIA >= 12 GB y 32 GB de RAM (30 útiles)
#   voz        voz clonada VoxCPM2 (.venv-tts)                 GPU NVIDIA >= 6 GB
#   oido       Whisper (servicio prex-whisper, con token)      GPU (o CPU, lento)
#   compilar   la Forja: OpenCode, JDK, SDK, PrexPilot y app   cualquier Linux x86-64; llaves del kit
#   p30        subir modelos y APK al P30                      el equipo al que esté enchufado el P30
#   mapas      mapas propios de tu zona (--mapas cataluna,andorra)   8 GB de RAM; Linux con Podman
# Ej.: PC de la GPU «--papeles prex,llm,voz,compilar»; otro equipo «--papeles oido». En el equipo de PREX,
# server/.env dice dónde está cada pieza (LMSTUDIO_URL, FASTER_WHISPER_URL, VOXCPM_URL, PREX_*_URL) y
# PREX_*_MANAGED=false para lo que no arranque él.
set -euo pipefail
umask 022
AQUI=$(cd "$(dirname "$0")" && pwd)
. "$AQUI/lib/idioma.sh"
TODOS=(base herramientas repos privado release forja servidor ia android prexpilot app servicios mapas p30 comprobar)
POR_DEFECTO=(herramientas repos privado release forja servidor ia android prexpilot app servicios comprobar)

KIT=""; MODULOS=""; PAPELES=""; PLAN=false; ACEPTO_LICENCIAS=false; LICENCIAS_ANDROID=true; RELEASE_DIR=""; REPOS_DESDE=""; MODELOS_DESDE=""; ZONA_MAPAS=""; RAIZ=false; ARRANCAR=true; FORZAR=false; ACTUALIZAR=false
while [ $# -gt 0 ]; do
  case "$1" in
    --privado) KIT=$(cd "$2" && pwd); shift 2;;
    --modulos) MODULOS=$2; shift 2;;
    --papeles) PAPELES=$2; shift 2;;
    --release) RELEASE_DIR=$(cd "$2" && pwd); shift 2;;
    --repos-desde) REPOS_DESDE=$(cd "$2" && pwd); shift 2;;
    --modelos-desde) MODELOS_DESDE=$(cd "$2" && pwd); shift 2;;
    --mapas) ZONA_MAPAS=$2; shift 2;;
    --raiz) RAIZ=true; shift;;
    --sin-arrancar) ARRANCAR=false; shift;;
    --forzar) FORZAR=true; shift;;
    --actualizar) ACTUALIZAR=true; shift;;
    --plan) PLAN=true; shift;;
    --acepto-licencias-android) ACEPTO_LICENCIAS=true; shift;;
    --idioma) IDIOMA=$2; shift 2;;
    -h|--help) sed -n "2,52p" "$0"; exit 0;;
    *) opcion=$1; di 'Opción desconocida: $opcion'; exit 2;;
  esac
done
elegir_idioma interactivo
if [ -n "$MODULOS" ] && [ -n "$PAPELES" ]; then di 'Usa --modulos o --papeles, no los dos.'; exit 2; fi
# Rutas fijas de la casa (los repos las dan por hechas)
C="$HOME/Documents/KnightOS"
SERVER="$C/prex/server"; APP="$C/prex/app"
PB="$C/prexpilot-build"; NAP="$PB/nap-java"
. "$AQUI/lib/actualizar.sh"
if $ACTUALIZAR; then
  [ -z "$MODULOS$PAPELES" ] || { di '--actualizar va solo: pone al día lo que ya hay.'; exit 2; }
  PAPELES=$(lo_instalado); [ -n "$PAPELES" ] || { di 'Aquí no hay nada instalado que actualizar.'; exit 1; }
fi
# Qué entornos de Python hacen falta en este equipo (sin --papeles: los dos)
VENV_PREX=true; VENV_TTS=true; SERVICIO_OIDO=false; MODELOS_NOCHE=true; REPOS_FORJA=true; RELEASE_TODO=true; MODELOS_CONDUCCION=true
if [ -n "$PAPELES" ]; then
  VENV_PREX=false; VENV_TTS=false; MODELOS_NOCHE=false; REPOS_FORJA=false; RELEASE_TODO=false; MODELOS_CONDUCCION=false; m=()
  IFS=, read -r -a P <<< "$PAPELES"
  for p in "${P[@]}"; do
    case $p in
      prex)     m+=(herramientas repos privado release servidor servicios); VENV_PREX=true;;
      llm)      m+=(ia servicios);;                                  # cerebro de día (grupo «base» de lmstudio-modelos.txt)
      noche)    m+=(ia servicios); MODELOS_NOCHE=true;;               # + limpieza de memorias y revisor de Guardián (opcional, ~33 GB)
      voz)      m+=(herramientas repos privado release servidor servicios); VENV_TTS=true;;   # privado: referencias de voz para clonar
      oido)     m+=(herramientas repos privado release servidor servicios); VENV_PREX=true; SERVICIO_OIDO=true;;
      compilar) m+=(herramientas repos privado release forja android prexpilot app); REPOS_FORJA=true; RELEASE_TODO=true; MODELOS_CONDUCCION=true;;
      mapas)    m+=(mapas);;                                         # la zona, con --mapas <id de conf/zonas.json>[,otra]
      p30)      m+=(release p30); MODELOS_CONDUCCION=true;;   # sin compilar: la app ya hecha
      *) di 'Papel desconocido: $p (prex llm noche voz oido compilar mapas p30)'; exit 2;;
    esac
  done
  # en el orden de TODOS y sin repetir
  orden=(); for t in "${TODOS[@]}"; do for x in "${m[@]}" comprobar; do [ "$t" = "$x" ] && { orden+=("$t"); break; }; done; done
  if $ACTUALIZAR; then   # solo lo que cambia con cada versión: ni LM Studio ni los modelos, ni compilar las apps
    x=(); for t in "${orden[@]}"; do case $t in repos|release|forja|servidor|servicios|comprobar) x+=("$t");; esac; done; orden=("${x[@]}")
  fi
  MODULOS=$(IFS=,; echo "${orden[*]}")
  di 'Papeles: $PAPELES  ->  módulos: $MODULOS'
fi
if [ -n "$MODULOS" ]; then IFS=, read -r -a ELEGIDOS <<< "$MODULOS"; else ELEGIDOS=("${POR_DEFECTO[@]}"); fi
if $PLAN; then di 'Instalaría (sin tocar nada): ${ELEGIDOS[*]} | entorno PREX: $VENV_PREX, voz: $VENV_TTS, servicio oído: $SERVICIO_OIDO'; exit 0; fi
# Versiones fijas de lo que el instalador baja por su cuenta (cambiarlas aquí y volver a probar)
UV_VERSION=0.14.0; GH_VERSION=2.108.0; PY_VERSION=3.13.5
CLOUDFLARED_VERSION=2026.12.0
OPENCODE_VERSION=2.6.6        # el programa con el que la Forja usa la IA que se elija (huella de su publicación en GitHub)
OPENCODE_SHA256=66c939505a2f03124afbe472501be419ab12c41458563ae09932c8bc6aa5072e
LMSTUDIO_VERSION=0.4.30-2   # El .deb oficial; md5 = etag del servidor de LM Studio (comprobado)
LMSTUDIO_SHA256=d337d5684afc8b6b2c92338b8845f360463d5f088e21be2bcb0842d8ba723e18
CLOUDFLARED_SHA256=55a73f40dfac9bee4a3bde83d8e8ff9364ba35816c4921adca949dc4fb9ba3ef
# Familia de Linux: debian, fedora, arch, opensuse (o vacío si no se reconoce)
DISTRO_NOMBRE=desconocida; FAMILIA=""
if [ -f /etc/os-release ]; then
  . /etc/os-release; DISTRO_NOMBRE=${PRETTY_NAME:-$ID}
  for x in ${ID:-} ${ID_LIKE:-}; do
    case $x in debian|ubuntu) FAMILIA=debian;; fedora|rhel|centos) FAMILIA=fedora;; arch|archlinux|manjaro) FAMILIA=arch;; opensuse*|suse|sles) FAMILIA=opensuse;; esac
    [ -n "$FAMILIA" ] && break
  done
fi
paquetes_de() {   # sin awk ni paste: en un sistema recién instalado puede no haberlos
  local col g d f a o lista=()
  case $1 in debian) col=1;; fedora) col=2;; arch) col=3;; opensuse) col=4;; esac
  while read -r g d f a o; do
    [[ -z "$g" || "$g" == \#* ]] && continue
    case $col in 1) lista+=("$d");; 2) lista+=("$f");; 3) lista+=("$a");; 4) lista+=("$o");; esac
  done < "$AQUI/conf/paquetes.conf"
  echo "${lista[*]}"
}
export PATH="$HOME/.local/bin:$PATH"
NO_HACEN_FALTA='laika_repo/examples/|panda/docs/|selfdrive/assets/videos/|selfdrive/boardd/tests/|system/hardware/tici/'
binarios_que_faltan() { (cd "$NAP" 2>/dev/null && sha256sum -c --quiet BINARIOS.sha256 2>/dev/null | grep -vE "$NO_HACEN_FALTA") || true; }
quiere() { local m; for m in "${ELEGIDOS[@]}"; do [ "$m" = "$1" ] && return 0; done; return 1; }
paso()   { printf '\n\033[1m== %s\033[0m\n' "$(t "$1")"; }
aviso()  { local m; m=$(t "$1"); printf '  \033[33m! %s\033[0m\n' "$m"; AVISOS+=("$m"); }
AVISOS=()

. "$AQUI/lib/almacen.sh"

JDK11="$PB/jdk-11.0.32.1+1"; JDK17="$PB/jdk-17.0.20.1+1"; SDK="$PB/sdk"

# Datos de la casa: del kit, o ya restaurados de una pasada anterior
MAQ="$HOME/.config/prex/maquina.env"
[ -n "$KIT" ] && [ -f "$KIT/maquina.env" ] && MAQ_ORIGEN="$KIT/maquina.env" || MAQ_ORIGEN="$MAQ"
if [ -f "$MAQ_ORIGEN" ]; then set -a; . "$MAQ_ORIGEN"; set +a; fi
# La cuenta de GitHub de donde vino este instalador; sin git (paquete o USB), la de conf/github.conf
[ -n "${GH_USUARIO:-}" ] || GH_USUARIO=$(git -C "$AQUI" remote get-url origin 2>/dev/null | sed -nE 's#^(https://github\.com/|git@github\.com:)([A-Za-z0-9-]+)/.*#\2#p') || true
[ -n "$GH_USUARIO" ] || GH_USUARIO=$(sed -nE 's/^cuenta=([A-Za-z0-9-]+)$/\1/p' "$AQUI/conf/github.conf")
RELEASE_TAG=${RELEASE_TAG:-v1.0}

. "$AQUI/lib/entornos.sh"
. "$AQUI/lib/llaves.sh"
# Un fichero por paso, en orden; cada uno mira con «quiere» si le toca
for fichero_paso in "$AQUI"/pasos/*.sh; do . "$fichero_paso"; done

if [ ${#AVISOS[@]} -gt 0 ]; then paso 'Pendiente'; printf '  - %s\n' "${AVISOS[@]}"; fi
echo; di 'Terminado.'
