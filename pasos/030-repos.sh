# --------------------------------------------------------------------------------------------- repos
git_clonar() {   # git_clonar <origen> <destino> [rama]: también sobre una carpeta que ya tenga cosas (no borra nada)
  local origen=$1 destino=$2 rama=${3:-} tmp
  if [ ! -d "$destino" ] || [ -z "$(ls -A "$destino" 2>/dev/null)" ]; then
    git -c init.defaultBranch=main clone -q --single-branch ${rama:+-b "$rama"} "$origen" "$destino"; return
  fi
  # La carpeta ya existe (p. ej. el SDK de una pasada anterior): clonar aparte y traer solo .git
  tmp="$destino.clonando.$$"
  git -c init.defaultBranch=main clone -q --single-branch --no-checkout ${rama:+-b "$rama"} "$origen" "$tmp"
  mv "$tmp/.git" "$destino/.git" && rmdir "$tmp"
  git -C "$destino" checkout -q -f HEAD -- . && git -C "$destino" reset -q
}
clonar() {   # clonar <nombre> <ruta> <rama>
  local nombre=$1 ruta=$2 destino="$HOME/$2" rama=$3 b
  if [ -e "$destino/.git" ]; then
    for b in ${REPOS_DESDE:+"$REPOS_DESDE/$nombre.bundle"}; do [ ! -f "$b" ] || { poner_al_dia "$nombre" "$destino" "$b"; return; }; done
    di '  ya está: $ruta'; return
  fi
  mkdir -p "$(dirname "$destino")"
  if [ -n "$REPOS_DESDE" ]; then
    for b in "$REPOS_DESDE/$nombre.bundle" "$REPOS_DESDE/$(basename "$2").bundle"; do
      [ -f "$b" ] && { git_clonar "$b" "$destino" "$rama"; echo "  $(t 'clonado de') $(basename "$b"): $2"; return; }
    done
    aviso 'no encuentro el bundle de $nombre en $REPOS_DESDE'; return
  fi
  [ -n "$GH_USUARIO" ] || { aviso 'no sé de qué cuenta de GitHub clonar $nombre: repite con GH_USUARIO=<cuenta> delante'; return; }
  # Los públicos no piden nada; para los privados, gh da sus credenciales a git (gh auth login antes)
  command -v gh >/dev/null && gh auth status >/dev/null 2>&1 && gh auth setup-git >/dev/null 2>&1
  b=$nombre; [ "$nombre" != knightos-instalador ] || b=main
  GIT_TERMINAL_PROMPT=0 git_clonar "${REPOS_URL:-https://github.com/$GH_USUARIO/KnightCorpOS.git}" "$destino" "$b"
  [ "$b" = "$rama" ] || git -C "$destino" branch -q -m "$rama"
  di '  clonado de GitHub: $ruta'
}
deshacer_a_medias
if quiere repos; then
  paso 'repos: código'
  while read -r nombre ruta rama; do
    [[ -z "$nombre" || "$nombre" == \#* ]] && continue
    [ "$nombre" = knightos-instalador ] && [ "$(cd "$HOME/$ruta" 2>/dev/null && pwd)" = "$AQUI" ] && { di '  ya está: $ruta (es este)'; continue; }
    # Sin la Forja, este equipo no necesita el código de PrexPilot ni el de la app
    if ! $REPOS_FORJA; then case $nombre in knightos-server|atlas-recuerdos|knightos-instalador) ;; *) continue;; esac; fi
    clonar "$nombre" "$ruta" "$rama"
  done < "$AQUI/conf/repos.conf"
  actualizar_prex
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
