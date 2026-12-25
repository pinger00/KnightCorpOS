# ------------------------------------------------------------------------------------------------ ia
if quiere ia; then
  paso 'ia: modelos de LM Studio'
  # LM Studio (el programa que mueve los modelos en la GPU): el .deb oficial, versión fija, en Debian/Ubuntu
  if [ ! -x /opt/LM-Studio/lm-studio ]; then
    if [ "$FAMILIA" = debian ]; then
      deb="LM-Studio-$LMSTUDIO_VERSION-x64.deb"; cache="$HOME/.cache/knightos"; mkdir -p "$cache"
      if [ ! -f "$cache/$deb" ]; then
        rc=0; traer "https://installers.lmstudio.ai/linux/x64/$LMSTUDIO_VERSION/$deb" "$cache/$deb" "lmstudio/$deb" "$LMSTUDIO_SHA256" || rc=$?
        [ $rc -eq 2 ] && aviso 'no cuadra la huella de $deb'
      fi
      if [ -f "$cache/$deb" ]; then
        if $RAIZ || [ "$(id -u)" -eq 0 ]; then
          S=""; [ "$(id -u)" -eq 0 ] || S="sudo ${SUDO_ASKPASS:+-A}"
          $S env DEBIAN_FRONTEND=noninteractive apt-get install -y -q "$cache/$deb" && di '  LM Studio $LMSTUDIO_VERSION instalado'
        else
          aviso 'LM Studio: instálalo con «sudo apt install $cache/$deb» (o repite con --raiz)'
        fi
      else aviso 'no se pudo bajar LM Studio (repite «--modulos ia» más tarde)'; fi
    else
      aviso 'LM Studio: en esta distribución, bájalo de lmstudio.ai (versión $LMSTUDIO_VERSION) y ábrelo una vez'
    fi
  fi
  # Su herramienta de terminal (lms), con la que PREX carga los modelos
  if [ ! -x "$HOME/.lmstudio/bin/lms" ] && [ -x /opt/LM-Studio/resources/app/.webpack/lms ]; then
    mkdir -p "$HOME/.lmstudio/bin" && cp /opt/LM-Studio/resources/app/.webpack/lms "$HOME/.lmstudio/bin/lms" && di '  lms listo'
  fi
  M="$HOME/.lmstudio/models"
  while read -r grupo origen carpeta fichero sha version; do
    [[ -z "$grupo" || "$grupo" == \#* ]] && continue
    [ "$grupo" = noche ] && ! $MODELOS_NOCHE && continue
    f="$M/$carpeta/$fichero"
    if [ -f "$f" ]; then di '  ya está: $carpeta/$fichero'; continue; fi
    repo=$(echo "$carpeta" | cut -d/ -f1-2); sub=$(echo "$carpeta" | cut -s -d/ -f3-)
    mkdir -p "$M/$carpeta"
    # Versión fija de HuggingFace: el autor puede cambiar el fichero luego (unsloth cambió Qwen4 el). Con el
    # módulo del cerebro instalado, el modelo ya está en /opt/knightos/almacen (comprobado al instalarlo): LM
    # Studio lo lee de ahí por un enlace, sin copiar decenas de GB
    if src=$(en_almacen "modelos/$carpeta/$fichero") && [ "${src#/opt/knightos/almacen/}" != "$src" ]; then
      ln -sfn "$src" "$f" && di '  enlazado del almacén: $carpeta/$fichero'; continue
    fi
    # «|| rc=»: si uno no se puede bajar se avisa y se sigue con los demás (con set -e, sin esto se pararía todo)
    rc=0; traer "https://huggingface.co/$repo/resolve/${version:-main}/${sub:+$sub/}$fichero" "$f" "modelos/$carpeta/$fichero" "$sha" || rc=$?
    case $rc in
      0) di '  listo: $carpeta/$fichero';;
      2) aviso 'no cuadra la huella de $fichero';;
      *) aviso 'no se pudo bajar $fichero (repite «--modulos ia» más tarde: sigue donde se quedó)';;
    esac
  done < "$AQUI/conf/lmstudio-modelos.txt"
  [ -x "$HOME/.lmstudio/bin/lms" ] || aviso 'LM Studio no está instalado: sin él no hay cerebro en este equipo'
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
