# ---------------------------------------------------------------------------------------------- base
if quiere base; then
  paso 'base: paquetes del sistema ($DISTRO_NOMBRE)'
  [ -n "$FAMILIA" ] || { aviso 'distribución no reconocida ($DISTRO_NOMBRE): instala a mano los paquetes de conf/paquetes.conf'; }
  if [ -n "$FAMILIA" ]; then
    pkgs=$(paquetes_de "$FAMILIA")
    case $FAMILIA in
      debian)   cmd_pkgs="env DEBIAN_FRONTEND=noninteractive apt-get install -y -q $pkgs";;
      fedora)   cmd_pkgs="dnf install -y $pkgs";;
      arch)     cmd_pkgs="pacman -S --needed --noconfirm $pkgs";;
      opensuse) cmd_pkgs="zypper --non-interactive install $pkgs";;
    esac
    faltan=1
    if [ "$FAMILIA" = debian ]; then   # con el paquete base ya están: sin internet, «apt update» tardaría una eternidad en rendirse
      faltan=""; for p in $pkgs; do [ "$(dpkg-query -W -f '${db:Status-Status}' "$p" 2>/dev/null)" = installed ] || faltan+=" $p"; done
    fi
    if [ -z "$faltan" ]; then di '  ya están todos'
    elif ! $RAIZ; then
      aviso 'base necesita sudo: repite con --raiz, o ejecuta a mano: sudo $cmd_pkgs'
    else
      SUDO=""; [ "$(id -u)" -eq 0 ] || SUDO=sudo; [ -n "$SUDO" ] && [ -n "${SUDO_ASKPASS:-}" ] && SUDO="sudo -A"
      case $FAMILIA in debian) $SUDO env DEBIAN_FRONTEND=noninteractive dpkg --configure -a; $SUDO apt-get update -q;; arch) $SUDO pacman -Sy --noconfirm >/dev/null;; esac
      $SUDO $cmd_pkgs
    fi
  fi
  command -v tailscale >/dev/null || aviso 'Para el móvil y el coche hace falta Tailscale: instálalo con las instrucciones de tailscale.com/download/linux y entra con «sudo tailscale up» (y «sudo tailscale set --operator=$USER»)'
  # KNIGHTOS_SIN_GPU: lo pone el asistente si no se ha elegido nada que la use
  if [ -z "${KNIGHTOS_SIN_GPU:-}" ] && { quiere ia || $VENV_TTS; }; then nvidia-smi >/dev/null 2>&1 || aviso 'No veo la tarjeta NVIDIA. El cerebro local y la voz clonada la necesitan: instala su controlador, o elige el cerebro en la nube'; fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
