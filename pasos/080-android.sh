# ------------------------------------------------------------------------------------------- android
if quiere android; then
  paso 'android: JDK 11 y 17, SDK de Android'
  mkdir -p "$PB"
  for par in "11.0.32.1+1|$JDK11" "17.0.20.1+1|$JDK17"; do
    v=${par%%|*}; dir=${par#*|}
    [ -x "$dir/bin/java" ] && { di '  ya está: JDK $v'; continue; }
    t=$(mktemp -d); traer "https://api.adoptium.net/v3/binary/version/jdk-${v/+/%2B}/linux/x64/jdk/hotspot/normal/eclipse" "$t/jdk.tar.gz" "android/jdk-$v-linux-x64.tar.gz" || { di '  no se pudo traer el JDK $v'; exit 1; }
    tar -C "$PB" -xzf "$t/jdk.tar.gz"; rm -rf "$t"; "$dir/bin/java" -version 2>&1 | sed -n 1p | sed 's/^/  /'
  done
  if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    t=$(mktemp -d); traer https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip "$t/ct.zip" android/commandlinetools-linux-11076708_latest.zip || { di '  no se pudo traer el SDK de Android'; exit 1; }
    mkdir -p "$SDK/cmdline-tools"; unzip -q "$t/ct.zip" -d "$t"; mv "$t/cmdline-tools" "$SDK/cmdline-tools/latest"; rm -rf "$t"
  fi
  SDKM() { JAVA_HOME="$JDK17" "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" "$@"; }
  # Primero lo que venga en el almacén: así las licencias se pueden leer y aceptar también sin internet
  PAQ=("platform-tools" "build-tools;30.0.3" "build-tools;34.0.0" "build-tools;29.0.2" "platforms;android-31" "platforms;android-35" "ndk;21.1.6352462" "cmake;3.10.2.4988404")
  falta=(); for p in "${PAQ[@]}"; do [ -d "$SDK/${p//;//}" ] || falta+=("$p"); done
  if [ ${#falta[@]} -gt 0 ] && x=$(en_almacen android/sdk-paquetes.tar); then   # sin red: los paquetes ya instalados en otro equipo
    tar -C "$SDK" -xf "$x" --exclude=licenses && di '  SDK sacado del almacén'
    falta=(); for p in "${PAQ[@]}"; do [ -d "$SDK/${p//;//}" ] || falta+=("$p"); done
  fi
  # Las licencias del SDK las acepta quien instala: con terminal, se preguntan; sin terminal, solo con
  # --acepto-licencias-android (dicho por esa persona). Si no, no se compila nada de Android.
  LIC="$SDK/licenses/android-sdk-license"; L() { python3 -I "$AQUI/lib/licencias_android.py" "$SDK" "$1"; }
  if [ ! -f "$LIC" ]; then
    if [ ${#falta[@]} -eq 0 ]; then
      if $ACEPTO_LICENCIAS; then L --aceptar || true
      elif [ -t 0 ]; then L --leer | ${PAGER:-more} || true; read -r -p "  $(t '¿Aceptas las licencias del SDK de Android? [s/N]') " r; [[ "$r" =~ ^[sSyY] ]] && L --aceptar || true
      fi
    elif $ACEPTO_LICENCIAS; then { yes 2>/dev/null || true; } | SDKM --licenses >/dev/null || true
    elif [ -t 0 ]; then SDKM --licenses
    fi
  fi
  [ -f "$LIC" ] || { LICENCIAS_ANDROID=false; aviso 'licencias del SDK de Android sin aceptar: repite con terminal, o con --acepto-licencias-android si las aceptas; hasta entonces no se compila PrexPilot ni la app'; }
  if [ ${#falta[@]} -eq 0 ]; then di '  SDK completo'
  elif $LICENCIAS_ANDROID; then SDKM --install "${falta[@]}" >/dev/null; di '  instalado: ${falta[*]}'; fi
  if [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ] && [ ! -f "$KNIGHTOS_ALMACEN/android/sdk-paquetes.tar" ]; then
    mkdir -p "$KNIGHTOS_ALMACEN/android"; (cd "$SDK" && tar -cf "$KNIGHTOS_ALMACEN/android/sdk-paquetes.tar" --exclude=licenses .) \
      && (cd "$KNIGHTOS_ALMACEN" && sha256sum android/sdk-paquetes.tar >> SHA256SUMS)
  fi
  for d in "$NAP" "$APP"; do [ -d "$d" ] && echo "sdk.dir=$SDK" > "$d/local.properties"; done
fi

# Dependencias de gradle: del almacén si este equipo no las tiene (para compilar sin red)
if { quiere prexpilot || quiere app; } && $LICENCIAS_ANDROID && [ ! -d "$HOME/.gradle/caches/modules-2" ] && x=$(en_almacen android/gradle.tar); then
  mkdir -p "$HOME/.gradle" && tar -C "$HOME/.gradle" -xf "$x" && di '  dependencias de gradle sacadas del almacén'
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
