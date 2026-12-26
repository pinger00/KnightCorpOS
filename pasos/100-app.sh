# ----------------------------------------------------------------------------------------------- app
if quiere app && $LICENCIAS_ANDROID; then
  paso 'app: KnightCorp OS'
  [ -d "$APP" ] || { di '  falta el repo de la app (módulo repos)'; exit 1; }
  # Sin esto la app compila igual, pero sin entender la voz cuando no hay conexión: que no pase en silencio
  [ -f "$APP/app/src/main/assets/vosk-es/uuid" ] || aviso 'la app se compila SIN voz sin conexión: falta el modelo de Vosk (herramientas/bajar-vosk.sh)'
  [ -f "$APP/app/src/main/jniLibs/arm64-v8a/libcloudflared.so" ] || aviso 'la app se compila sin túnel propio: falta libcloudflared.so'
  llaves_propias
  # El fondo elegido va también dentro de la app: se pone solo mientras se compila, para no cambiar el código
  W="$SERVER/app/static/wallpaper-ligero.webp"; F="$C/prex/server-data/fondo.webp"
  [ -f "$F" ] && [ -f "$W" ] && cp "$F" "$W"
  if [ -f "$C/.signing/keystore.properties" ]; then
    (cd "$APP" && JAVA_HOME="$JDK17" ANDROID_HOME="$SDK" ./gradlew -q -PsinPiezas assembleRelease) || aviso 'la app NO compila: mira los errores de arriba'
    ls -1 "$APP"/app/build/outputs/apk/release/*.apk 2>/dev/null | sed 's/^/  /'
  else
    if (cd "$APP" && JAVA_HOME="$JDK17" ANDROID_HOME="$SDK" ./gradlew -q -PsinPiezas assembleDebug); then
      aviso 'sin la llave de firma de la app (kit privado): compilada solo la versión de pruebas (debug), que no actualiza la instalada'
    else aviso 'la app NO compila: mira los errores de arriba'; fi
  fi
  if [ -f "$F" ] && [ -d "$SERVER/.git" ]; then git -C "$SERVER" checkout -q -- app/static/wallpaper-ligero.webp || true; fi
fi

# Los compiladores se quedan abiertos por si se compila otra vez, con casi 6 GB de memoria: fuera
if quiere prexpilot || quiere app; then pkill -u "$(id -u)" -f "$PB/jdk-.*(GradleDaemon|KotlinCompileDaemon)" || true; fi

if [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ] && { quiere prexpilot || quiere app; } && [ -d "$HOME/.gradle/caches/modules-2" ]; then
  mkdir -p "$KNIGHTOS_ALMACEN/android"; rm -f "$KNIGHTOS_ALMACEN/android/gradle.tar"
  (cd "$HOME/.gradle" && tar -cf "$KNIGHTOS_ALMACEN/android/gradle.tar" caches/modules-2 wrapper/dists 2>/dev/null)
  (cd "$KNIGHTOS_ALMACEN" && grep -v '  android/gradle.tar$' SHA256SUMS > SHA256SUMS.n 2>/dev/null; sha256sum android/gradle.tar >> SHA256SUMS.n; mv SHA256SUMS.n SHA256SUMS)
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
