# Llaves de firma propias para las apps que compila La Forja. Android solo actualiza una app con la misma llave que la firmó.
# «.provisional» dice que se crearon aquí: si luego llega un kit privado con las de siempre, ganan las del kit.
llave_nueva() {   # llave_nueva <almacén.jks> <alias> <fichero de la contraseña>
  local ks=$1 alias=$2 clave=$3
  mkdir -p "$(dirname "$ks")" "$(dirname "$clave")"
  ( umask 077
    head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-40 > "$clave"
    "$JDK17/bin/keytool" -genkeypair -keystore "$ks" -storetype PKCS12 -storepass:file "$clave" -alias "$alias" \
      -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=Knight OS" >/dev/null 2>&1 ) || return 1
  : > "$ks.provisional"
}
llaves_propias() {   # las que falten, si no hay kit privado de donde sacarlas
  [ -z "$KIT" ] || return 0
  if quiere prexpilot && [ ! -f "$PB/prexpilot.keystore" ]; then
    llave_nueva "$PB/prexpilot.keystore" prexpilot "$HOME/.config/prexpilot/firma.pass" && aviso 'llave de firma nueva para PrexPilot: guárdala con scripts/hacer-kit-privado.sh. Sin ella no podrás actualizar la app que instales'
  fi
  if quiere app && [ ! -f "$C/.signing/keystore.properties" ]; then
    local d="$C/.signing"
    llave_nueva "$d/knightos.jks" knightos "$d/clave" && ( umask 077; { echo "storeFile=$d/knightos.jks"; echo "storePassword=$(cat "$d/clave")"; echo "keyAlias=knightos"; echo "keyPassword=$(cat "$d/clave")"; } > "$d/keystore.properties" ) \
      && aviso 'llave de firma nueva para la app: guárdala con scripts/hacer-kit-privado.sh. Sin ella no podrás actualizar la app que instales'
  fi
  true
}
