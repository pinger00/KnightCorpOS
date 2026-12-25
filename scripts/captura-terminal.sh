#!/bin/bash
# Convierte la salida de una terminal (con colores ANSI) en una captura PNG con aspecto de ventana.
# Uso: captura-terminal.sh salida.txt captura.png "Título de la ventana" [ancho]
# Necesita: aha, chromium, ImageMagick. Lo usa docs/MANUAL-INSTALACION.md para rehacer sus capturas.
set -euo pipefail
ent=$1; sal=$2; titulo=$3; ancho=${4:-960}
t=$(mktemp -d)
lineas=$(sed "s/\x1b\[[0-9;]*m//g" "$ent" | awk -v c=$(( (ancho - 54) / 8 )) '{n+=int((length($0)+c-1)/c); if(!length($0))n++} END{print n}')
alto=$(( lineas * 19 + 400 ))
{
cat <<E
<!doctype html><meta charset="utf-8"><style>
body{margin:0;background:#fff;padding:12px}
.v{border-radius:12px 12px 0 0;overflow:hidden;box-shadow:0 2px 10px rgba(0,0,0,.4);background:#1d1d20;border:1px solid #111}
.b{background:#2e2e32;color:#eee;font:bold 13px "Cantarell","DejaVu Sans",sans-serif;padding:10px 12px;position:relative;text-align:center}
.b i{position:absolute;right:10px;top:6px;font-style:normal}
.b i b{display:inline-block;width:22px;height:22px;line-height:22px;border-radius:50%;margin-left:8px;background:#45454b;color:#ddd;font:13px sans-serif}
pre{margin:0;padding:10px 14px;color:#e6e6e6;font:13.5px/19px "DejaVu Sans Mono",monospace;white-space:pre-wrap}
</style><div class="v"><div class="b"><i><b>&#8212;</b><b>&#9633;</b><b>&#10005;</b></i>$(printf '%s' "$titulo" | sed 's/&/\&amp;/g;s/</\&lt;/g')</div><pre>
E
aha --no-header --black < "$ent" | sed 's/color:white;/color:#e6e6e6;/g'
echo '</pre></div>'
} > "$t/c.html"
chromium --headless --disable-gpu --hide-scrollbars --no-sandbox --force-device-scale-factor=1 \
  --window-size="$ancho,$alto" --screenshot="$sal" "file://$t/c.html" >/dev/null 2>&1
magick "$sal" -trim -bordercolor white -border 12 "$sal"
rm -rf "$t"
echo "$sal"
