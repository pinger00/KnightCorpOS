# ----------------------------------------------------------------------------------------- prexpilot
if quiere prexpilot && $LICENCIAS_ANDROID; then
  paso 'prexpilot: compilar y firmar'
  llaves_propias
  [ -d "$NAP" ] || { di '  falta el repo de PrexPilot (módulo repos)'; exit 1; }
  faltan=$(binarios_que_faltan | sed -n 1,3p | tr '\n' ' ')
  [ -z "$faltan" ] || aviso 'faltan binarios de PrexPilot (módulo release): $faltan'
  if [ -f "$PB/prexpilot.keystore" ] && [ -f "$HOME/.config/prexpilot/firma.pass" ]; then
    # compilar.sh trabaja sin red; la primera vez gradle tiene que bajar sus dependencias.
    if ! (cd "$NAP" && herramientas/compilar.sh >/tmp/prexpilot-compilar.$$ 2>&1); then
      (cd "$NAP" && JAVA_HOME="$JDK11" ./gradlew -q :android:assembleRelease) >/dev/null 2>&1 || true
      (cd "$NAP" && herramientas/compilar.sh >/tmp/prexpilot-compilar.$$ 2>&1) || true
    fi
    if grep -q 'salida/PrexPilot-' /tmp/prexpilot-compilar.$$; then rm -f "$NAP/salida/no-compila"; tail -1 /tmp/prexpilot-compilar.$$ | sed 's/^/  /'
    else mkdir -p "$NAP/salida"; touch "$NAP/salida/no-compila"; tail -15 /tmp/prexpilot-compilar.$$; aviso 'PrexPilot NO compila: mira los errores de arriba'; fi
    rm -f /tmp/prexpilot-compilar.$$
  else
    if (cd "$NAP" && JAVA_HOME="$JDK11" ./gradlew -q :android:assembleRelease); then
      aviso 'sin la llave de firma de PrexPilot (kit privado): compilado SIN firmar; no podrá actualizar la app ya instalada'
    else aviso 'PrexPilot NO compila: mira los errores de arriba'; fi
  fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
