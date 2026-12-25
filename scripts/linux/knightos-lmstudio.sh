#!/usr/bin/env bash
# Deja LM Studio en marcha y escuchando en 127.0.0.1:1234, haya o no pantalla. Si ya lo está, no hace nada.
#
# LM Studio no arranca sin pantalla, y la primera vez hay que abrir el programa antes de poder usar «lms». En un equipo sin
# sesión gráfica (un servidor, o al encender sin entrar) se le da una virtual (xvfb).
set -uo pipefail
LMS="${PREX_LMS_BIN:-$HOME/.lmstudio/bin/lms}"; APP=/opt/LM-Studio/lm-studio
responde() { curl -sf -m2 http://127.0.0.1:1234/v1/models >/dev/null; }
responde && exit 0
[ -x "$LMS" ] || { echo "este equipo no tiene LM Studio"; exit 0; }
hay_pantalla() {
  local d=${DISPLAY:-}; d=${d#*:}; d=${d%%.*}
  { [ -n "$d" ] && [ -S "/tmp/.X11-unix/X$d" ]; } || { [ -n "${WAYLAND_DISPLAY:-}" ] && [ -S "${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/$WAYLAND_DISPLAY" ]; }
}
if hay_pantalla && [ -f "$HOME/.lmstudio/.internal/app-install-location.json" ]; then
  systemd-run --user --scope --collect -q "$LMS" server start
elif [ -x "$APP" ]; then
  orden=("$APP" --run-as-service); entorno=()
  if hay_pantalla; then for v in DISPLAY WAYLAND_DISPLAY XAUTHORITY; do [ -n "${!v:-}" ] && entorno+=("--setenv=$v=${!v}"); done
  elif command -v xvfb-run >/dev/null; then orden=(xvfb-run -a "${orden[@]}")
  else echo "sin pantalla, LM Studio necesita el paquete xvfb"; exit 1; fi
  systemctl --user is-active -q knightos-lmstudio.service || systemd-run --user --collect -q --unit=knightos-lmstudio "${entorno[@]}" "${orden[@]}"
  for _ in $(seq 30); do sleep 2; "$LMS" server start >/dev/null 2>&1 && break; done
fi
for _ in $(seq 15); do responde && exit 0; sleep 2; done
echo "LM Studio no responde"; exit 1
