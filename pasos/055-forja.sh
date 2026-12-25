# --------------------------------------------------------------------------------------------- forja
# OpenCode, el programa con el que la Forja trabaja con la IA que elija cada uno (de casa o de fuera).
# Versión fija y comprobada; corre siempre dentro de una jaula (forja/knightos_forja.py), nunca suelto en el PATH.
if quiere forja; then
  paso 'forja: OpenCode y su jaula'
  OC="$HOME/.local/lib/knightos/opencode"
  if [ "$("$OC" --version 2>/dev/null | grep -oE '[0-9]+(\.[0-9]+)+')" = "$OPENCODE_VERSION" ] && ! llenando_sin "forja/opencode-$OPENCODE_VERSION-linux-x64.tar.gz"; then di '  ya está: OpenCode $OPENCODE_VERSION'
  elif [ "$(uname -m)" != x86_64 ]; then aviso 'OpenCode: solo se instala en x86-64'
  else
    t=$(mktemp -d); rc=0
    # «baseline»: funciona también en procesadores sin AVX2
    traer "https://github.com/anomalyco/opencode/releases/download/v$OPENCODE_VERSION/opencode-linux-x64-baseline.tar.gz" "$t/oc.tgz" \
      "forja/opencode-$OPENCODE_VERSION-linux-x64.tar.gz" "$OPENCODE_SHA256" || rc=$?
    if [ $rc -eq 0 ]; then
      tar -C "$t" -xzf "$t/oc.tgz" opencode; install -D -m 755 "$t/opencode" "$OC.nuevo"; mv -f "$OC.nuevo" "$OC"; di '  OpenCode $OPENCODE_VERSION: listo'
    elif [ $rc -eq 2 ]; then aviso 'OpenCode: no cuadra la huella; no se instala'
    else aviso 'no se pudo traer OpenCode (repite «--modulos forja» más tarde)'; fi
    rm -r "$t"
  fi
  # Con los paquetes, la orden ya está en /usr/bin; instalando desde el código, se pone aquí
  if [ ! -x /usr/bin/knightos-forja ]; then
    mkdir -p "$HOME/.local/bin"
    printf '#!/bin/sh\nexec /usr/bin/python3 -I "%s" "$@"\n' "$AQUI/forja/knightos_forja.py" > "$HOME/.local/bin/knightos-forja"; chmod 755 "$HOME/.local/bin/knightos-forja"
  fi
  mkdir -p "$HOME/.local/share/applications"
  sed "s#^Exec=.*#Exec=$([ -x /usr/bin/knightos-forja ] && echo /usr/bin/knightos-forja || echo "$HOME/.local/bin/knightos-forja")#" "$AQUI/forja/knightos-forja.desktop" > "$HOME/.local/share/applications/knightos-forja.desktop"
  # Hay distribuciones que no dejan crear la jaula sin permiso: mejor saberlo ahora
  if ! command -v bwrap >/dev/null; then aviso 'falta bubblewrap: sin él la Forja no arranca'
  elif ! bwrap --unshare-all --ro-bind / / true 2>/dev/null; then aviso 'este sistema no deja crear la jaula de la Forja (bubblewrap): la Forja no arrancará hasta permitirlo'
  else di '  jaula: funciona. Elige la IA con «knightos-forja ia» y ábrela con «knightos-forja»'; fi
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
