# --------------------------------------------------------------------------------------- herramientas
# Sin sudo y sin depender de la distribución: uv (Python exacto), gh y cloudflared en ~/.local/bin
if quiere herramientas; then
  paso 'herramientas: uv, Python 3.13, gh, cloudflared (en ~/.local/bin, sin sudo)'
  mkdir -p "$HOME/.local/bin"
  [ "$(uname -m)" = x86_64 ] || aviso 'procesador $(uname -m): Knight OS se compila y se prueba en x86-64; aquí solo los papeles prex u oido'
  if [ ! -x "$HOME/.local/bin/uv" ] || llenando_sin "herramientas/uv-$UV_VERSION-$(uname -m).tar.gz"; then
    t=$(mktemp -d); traer "https://github.com/astral-sh/uv/releases/download/$UV_VERSION/uv-$(uname -m)-unknown-linux-gnu.tar.gz" "$t/uv.tgz" "herramientas/uv-$UV_VERSION-$(uname -m).tar.gz" || { di '  no se pudo traer uv'; exit 1; }
    tar -C "$t" -xzf "$t/uv.tgz"; install -m 755 "$t"/uv-*/uv "$t"/uv-*/uvx "$HOME/.local/bin/"; rm -r "$t"
  fi
  # Python: del almacén si está (uv lo lee como «espejo» local), si no de internet
  ESPEJO=""; for a in "${ALMACENES[@]}"; do [ -d "$a/python" ] && { ESPEJO="file://$a/python"; break; }; done
  "$HOME/.local/bin/uv" python install -q ${ESPEJO:+--mirror "$ESPEJO"} "$PY_VERSION"
  if [ "${KNIGHTOS_LLENAR:-}" = 1 ] && [ -n "${KNIGHTOS_ALMACEN:-}" ]; then   # para el kit: el Python que uv usaría
    u=$("$HOME/.local/bin/uv" python list "$PY_VERSION" --show-urls --only-downloads 2>/dev/null | grep -m1 -- "-linux-$(uname -m)-gnu " | sed 's/.* //' || true)
    r=${u#*/releases/download/}; r=${r//%2B/+}
    [ -n "$u" ] && [ ! -f "$KNIGHTOS_ALMACEN/python/$r" ] && { mkdir -p "$KNIGHTOS_ALMACEN/python/${r%/*}"; curl -fsSL -o "$KNIGHTOS_ALMACEN/python/$r" "$u"; }
  fi
  di '  uv $("$HOME/.local/bin/uv" --version | cut -d" " -f2), Python $PY_VERSION'
  if { ! command -v gh >/dev/null && [ ! -x "$HOME/.local/bin/gh" ]; } || llenando_sin "herramientas/gh_${GH_VERSION}_linux_amd64.tar.gz"; then
    t=$(mktemp -d); traer "https://github.com/cli/cli/releases/download/v$GH_VERSION/gh_${GH_VERSION}_linux_amd64.tar.gz" "$t/gh.tgz" "herramientas/gh_${GH_VERSION}_linux_amd64.tar.gz" || { di '  no se pudo traer gh'; exit 1; }
    tar -C "$t" -xzf "$t/gh.tgz"; install -m 755 "$t"/gh_*/bin/gh "$HOME/.local/bin/gh"; rm -r "$t"
  fi
  if { ! command -v cloudflared >/dev/null && [ ! -x "$HOME/.local/bin/cloudflared" ]; } || llenando_sin "herramientas/cloudflared-$CLOUDFLARED_VERSION-linux-amd64"; then
    # Versión fija (la del PC de casa), comprobada por su huella
    traer "https://github.com/cloudflare/cloudflared/releases/download/$CLOUDFLARED_VERSION/cloudflared-linux-amd64" \
      "$HOME/.local/bin/cloudflared" "herramientas/cloudflared-$CLOUDFLARED_VERSION-linux-amd64" "$CLOUDFLARED_SHA256" \
      && chmod 755 "$HOME/.local/bin/cloudflared" || aviso 'cloudflared: no se pudo traer o la huella no cuadra; no se instala'
  fi
  di '  gh y cloudflared: listos'
fi
true   # el paso termina bien aunque su última comprobación diga que no (si no, set -e pararía aquí)
