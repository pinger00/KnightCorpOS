"""Builds the dashboard panels for PREX (app/static/salpicadero/) from the car-test prototype (prueba-coche/).

  python3 prototipos/salpicadero/construir.py

The prototype stays the single source: this copies only what the real page needs, without the test bar, the
demo, the trip replay or the KITT/PREX/KARR buttons (PREX already switches the voicebox profile itself).
Writes paneles.html (the four panels), salpicadero.css and salpicadero.js (with the phase-3 Tessie feed). cargador.js is written by hand: it
is the only file the page loads, and it does nothing unless the panels were turned on in that browser.
"""
import pathlib
import re

HERE = pathlib.Path(__file__).resolve().parent
SRC = HERE / "prueba-coche"
OUT = HERE.parents[1] / "app" / "static" / "salpicadero"
PANELS = ["kp-left", "kp-right", "kp-left2", "kp-right2"]


def block(html, ident):
    m = re.search(r'<div class="kp-panel[^"]*" id="%s"' % ident, html)
    start, depth = m.start(), 0
    for tag in re.finditer(r"<div\b|</div>", html[start:]):
        depth += 1 if tag.group().startswith("<div") else -1
        if depth == 0:
            return html[start:start + tag.end()]
    raise ValueError(ident)


def main():
    page = (SRC / "index.html").read_text()
    # Panels, each tagged with its short name for turning it on or off.
    names = {"kp-left": "vel", "kp-right": "rpm", "kp-left2": "aut", "kp-right2": "mod"}
    parts = []
    for ident in PANELS:
        b = block(page, ident)
        parts.append(b.replace(f'id="{ident}"', f'id="{ident}" data-panel="{names[ident]}"', 1))
    (OUT / "paneles.html").write_text("<!-- Built by prototipos/salpicadero/construir.py; edit the prototype. -->\n" + "\n".join(parts) + "\n")

    # CSS: the panels' own file (fonts now local) + the page rules the panels need, scoped to html.prex-paneles.
    css = (SRC / "kitt-paneles.css").read_text()
    css = css.replace("https://cdn.jsdelivr.net/npm/dseg@0.46.0/fonts/DSEG7-Classic/", "fonts/")
    css = css.replace("https://cdn.jsdelivr.net/npm/dseg@0.46.0/fonts/DSEG14-Classic/", "fonts/")
    style = re.search(r"<style>(.*?)</style>", page, re.S).group(1)
    keep = [line for line in style.splitlines()
            if re.match(r"\s*#(kp-gear|kp-auto|kp-nap|kp-acc|kp-dist|kp-cruise|kp-rows|kp-band|kp2-lamps|kp2-power)\b", line)]
    css += """
/* ---- On the real page. Only with html.prex-paneles (cargador.js); without it nothing here applies. ----
   The panels are siblings of .container in body, which style.css already lays out as a flex row: no node of the
   voicebox is moved. «Parejas» layout approved on the car's portrait screen: speed | rpm, voicebox, range | modules. */
html.prex-paneles { --kp-zoom: .8; --vb-zoom: var(--vb-z, 1.3); }   /* voicebox bigger, the screen had room */
html.prex-paneles:not(.prex-carrusel) body { flex-wrap: wrap; align-content: center; justify-content: center; gap: 12px 8px;
    height: auto; min-height: 100vh; overflow: auto; box-sizing: border-box; padding: 8px 0; }
html.prex-paneles:not(.prex-carrusel) body > .container { order: 3; flex-basis: 100%; justify-content: center; zoom: var(--vb-zoom); }
html.prex-paneles #kp-left { order: 1; } html.prex-paneles #kp-right { order: 2; }
html.prex-paneles #kp-left2 { order: 4; } html.prex-paneles #kp-right2 { order: 5; }
html.prex-paneles .kp-panel { zoom: var(--kp-zoom); width: calc((100vw - 40px) / 2 / var(--kp-zoom)); }
html.prex-paneles .kp-panel.kp-off { display: none; }
/* the panels were too big beside the voicebox, and LO/HI/CRUISE, CHARGE/LOCK… too small
   to read through the video, even more so when off. Smaller panels, bigger labels, off ones still readable. */
html.prex-paneles { --kp-zoom: var(--kp-z, .66); }
html.prex-paneles .kp-panel { width: calc(min(42vw, 470px) / var(--kp-zoom)); }
html.prex-paneles #kp-band span { font-size: 17px; padding: 8px 0; color: #b4b4ac; background: #34342f; }
html.prex-paneles #kp-band span.on { color: #111; }
html.prex-paneles #kp2-lamps span { font: bold 17px Arial, sans-serif; padding: 8px 2px; color: #d08a8c; background: #3a0c10; }
html.prex-paneles #kp2-lamps span.on { color: #fff; } html.prex-paneles #kp2-lamps span.on.amb { color: #2a1500; }
html.prex-paneles #kp-gear span { font-size: 15px; color: #a8a8a0; }
html.prex-paneles #kp-gear span.on { color: #111; }
/* KM / TRIP / RANGE unreadable through the video: same style as the lamps below. */
html.prex-paneles #kp-sel { gap: 6px !important; }
html.prex-paneles #kp-sel > div { min-width: 72px; }
html.prex-paneles #kp-sel span { font: bold 16px Arial, sans-serif !important; color: #c8c8c0 !important; }
html.prex-paneles #kp-sel > div > div { width: 100% !important; height: 7px !important; }
/* the unit tags (KM/H, RPM x100, BATT %, KM, kWh) were unreadable in blue and red: bigger, bold,
   white text; KARR's amber keeps dark text, which already read well. */
html.prex-paneles .kp-unit { font: bold 16px Arial, sans-serif; padding: 6px 8px; --kp-unit-text: #ffffff; }
html.prex-paneles[data-theme="karr"] .kp-unit { --kp-unit-text: #1e1200; }
/* Panel 4 as Guardian's screen: tabs and the green line drawing from the prototype. */
#kp-right2 { --g: #3cff6e; --g-dim: #155a28; --g-faint: #0b2a14; --amb: #ffb020; --red: #ff3a48; }
#kp-right2 .p4-tabs { display: flex; gap: 3px; margin-left: 6px; }
#kp-right2 .p4-tabs button { font: bold 13px Arial, sans-serif; letter-spacing: .5px; background: #111; color: #9a9a92; border: 1px solid #333; padding: 3px 7px; cursor: pointer; }
#kp-right2 .p4-tabs button.on { color: #000; background: var(--g); border-color: var(--g); }
#kp-right2 .p4-tabs button.alert { color: #000; background: var(--amb); border-color: var(--amb); }
#kp-right2 .p4-tabs button.alert.crit { background: var(--red); border-color: var(--red); }
#kp-right2 .vista { flex: 1; display: none; flex-direction: column; min-height: 0; }
#kp-right2 .vista.on { display: flex; }
#kp-right2 svg.coche { width: 100%; flex: 1; min-height: 0; display: block; }
#kp-right2 svg.coche .l { fill: none; stroke: var(--g-dim); stroke-width: 1.2; }
#kp-right2 svg.coche .z { fill: var(--g-faint); stroke: var(--g); stroke-width: 1; filter: drop-shadow(0 0 2px rgba(60, 255, 110, .55)); }
#kp-right2 svg.coche .z.warn { fill: rgba(255, 176, 32, .35); stroke: var(--amb); filter: drop-shadow(0 0 4px rgba(255, 176, 32, .9)); animation: p4parp 1.2s steps(2) infinite; }
#kp-right2 svg.coche .z.crit { fill: rgba(255, 58, 72, .45); stroke: var(--red); filter: drop-shadow(0 0 5px rgba(255, 58, 72, 1)); animation: p4parp .6s steps(2) infinite; }
#kp-right2 svg.coche text { font: 8px Arial, sans-serif; fill: var(--g); letter-spacing: .5px; }
#kp-right2 svg.coche .grid { stroke: var(--g-faint); stroke-width: .5; }
@keyframes p4parp { 50% { opacity: .35; } }
/* AVERIAS: six figures and the car's pending alerts. */
#kp-right2 .p4-datos { display: grid; grid-template-columns: repeat(3, 1fr); gap: 5px; margin: 6px 0; }
#kp-right2 .p4-dato { border: 1px solid #3a3a36; border-radius: 3px; padding: 3px 6px; display: flex; flex-direction: column; }
#kp-right2 .p4-dato span { font: bold 13px Arial, sans-serif; color: #b8b8b0; white-space: nowrap; }
#kp-right2 .p4-dato b { font: bold 22px Arial, sans-serif; color: #8a8a84; white-space: nowrap; }
#kp-right2 .p4-dato.ok { border-color: #2f7d42; } #kp-right2 .p4-dato.ok b { color: #5dd35d; } #kp-right2 .p4-dato.uso b { color: #e8e2c8; }
#kp-right2 .p4-dato.warn { border-color: #f0a53a; } #kp-right2 .p4-dato.warn b { color: #f0a53a; }
#kp-right2 .p4-dato.crit { border-color: #ff4a5a; } #kp-right2 .p4-dato.crit b { color: #ff4a5a; }
#kp-right2 .p4-av { flex: 1; min-height: 0; overflow: hidden; font: bold 15px/1.2 Arial, sans-serif; color: #b8b8b0; }
#kp-right2 .p4-av .fila { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 3px 0; border-top: 1px solid #2a2a28; }
#kp-right2 .p4-av .fila.warn { color: #f0a53a; } #kp-right2 .p4-av .fila.crit { color: #ff4a5a; } #kp-right2 .p4-av .fila.hecho { color: #5dd35d; }
#kp-right2 .p4-av small { font: 12px Arial, sans-serif; color: #8a8a84; margin-left: 8px; white-space: nowrap; }
#kp-right2 .p4-av button { display: none; font: bold 20px Arial, sans-serif; background: #111; color: #e8e2c8; border: 1px solid #8a8a84; border-radius: 4px; padding: 9px 16px; flex: none; }
#kp-right2 .p4-av button.seguro { background: #f0a53a; color: #111; border-color: #f0a53a; }
#kp-right2 .p4-av .pie { font-size: 12px; color: #8a8a84; padding-top: 5px; }
html.prex-paneles #kp-right2.kp-grande .p4-av { overflow-y: auto; max-height: 52vh; font-size: 24px; }
html.prex-paneles #kp-right2.kp-grande .p4-av button { display: inline-block; }
html.prex-paneles #kp-right2.kp-grande .p4-av small, html.prex-paneles #kp-right2.kp-grande .p4-av .pie { font-size: 18px; }
html.prex-paneles #kp-right2.kp-grande .p4-dato span { font-size: 20px; } html.prex-paneles #kp-right2.kp-grande .p4-dato b { font-size: 34px; }
#kp-right2 .incid { border-top: 1px solid var(--g-dim); margin-top: 3px; padding-top: 4px; font: bold 13px/1.35 "Courier New", monospace; color: var(--g); min-height: 40px; }
#kp-right2 .incid .warn { color: var(--amb); } #kp-right2 .incid .crit { color: var(--red); } #kp-right2 .incid .ok { color: var(--g); opacity: .8; }
/* Guardian's findings unreadable. Bigger text in the panel, and a tap enlarges the
   whole panel over the voicebox (kp-grande, from the page script): drawing and findings at about three times the size. */
html.prex-paneles #kp-right2 .incid { font-size: 18px; line-height: 1.25; }
html.prex-paneles #kp-right2 .vista { cursor: zoom-in; }
html.prex-paneles #kp-right2.kp-grande { position: fixed; z-index: 60; left: 50%; top: 50%; transform: translate(-50%, -50%);
    zoom: 1; width: 94vw; height: auto; max-height: 94vh; overflow-y: auto; padding: 18px; background: rgba(4, 6, 10, .94);
    box-shadow: 0 0 0 100vmax rgba(0, 0, 0, .6); }
/* with a fixed height the findings ran out of the panel and hid ✕ CERRAR. The drawing keeps its own
   proportions and the panel grows with the text (scrolling only if it ever passes the screen). */
html.prex-paneles #kp-right2.kp-grande .vista { flex: none; }
html.prex-paneles #kp-right2.kp-grande svg.coche { flex: none; height: auto; aspect-ratio: 280 / 178; }
html.prex-paneles #kp-right2.kp-grande #p4v-celdas { min-height: 50vw; }
/* Cell voltage spread: dimmed while charging or driving; the reason only in the enlarged panel (no room). */
#kp-right2 .kp2-volt.uso { opacity: .55; }
/* Per module, right of its bar: temperature + mean cell voltage; 6 cells only in the enlarged panel. */
#kp-right2 .kp2-val { display: flex; gap: 6px; font: bold 10px "Courier New", monospace; color: #c8c8c0; white-space: nowrap; }
#kp-right2 .kp2-val .c6 { display: none; gap: 5px; }
#kp-right2 .kp2-val b { font-weight: bold; } #kp-right2 .kp2-val b.lo { color: #4f8fff; } #kp-right2 .kp2-val b.hi { color: #ff4a5a; }
html.prex-paneles #kp-right2 .kp2-val { font-size: 15px; }
html.prex-paneles #kp-right2.kp-grande .kp2-val { font-size: 19px; gap: 12px; }
html.prex-paneles #kp-right2.kp-grande .kp2-val .m { display: none; }
html.prex-paneles #kp-right2.kp-grande .kp2-val .c6 { display: flex; gap: 11px; }
html.prex-paneles #kp-right2.kp-grande #kp2-vctx { display: block !important; font-size: 20px; }
/* Tap a marked zone or a finding: Guardian's explanation in place of the list. */
#kp-right2 [data-inc] { cursor: pointer; }
#kp-right2 .p4d-t { margin-bottom: 8px; }
#kp-right2 .p4d-l { font: 15px/1.3 Arial, sans-serif; color: #e8e8e0; margin: 6px 0; }
#kp-right2 .p4d-l b { color: var(--g); }
#kp-right2 .p4d-volver { margin-top: 8px; font: bold 15px Arial, sans-serif; background: #111; color: var(--g); border: 1px solid var(--g); padding: 4px 12px; }
html.prex-paneles #kp-right2.kp-grande .p4d-l { font-size: 26px; }
html.prex-paneles #kp-right2.kp-grande .p4d-volver { font-size: 22px; padding: 8px 18px; }
html.prex-paneles #kp-right2.kp-grande .vista { cursor: zoom-out; }
html.prex-paneles #kp-right2.kp-grande .kp-lab { font-size: 22px; }
html.prex-paneles #kp-right2.kp-grande .p4-tabs button { font-size: 22px; padding: 8px 16px; }
html.prex-paneles #kp-right2.kp-grande .incid { font-size: 28px; padding-top: 10px; }
#kp-right2 .p4-cerrar { display: none; }
html.prex-paneles #kp-right2.kp-grande .p4-cerrar { display: block; align-self: center; margin-top: 12px;
    font: bold 24px Arial, sans-serif; color: #000; background: var(--g); border: 0; border-radius: 4px; padding: 10px 28px; }
/* ---- Móvil («los mismos paneles… desplazando horizontalmente entre pantallas. Voicebox por defecto»).
   html.prex-carrusel (cargador.js, ?paneles=carrusel, solo la app en el móvil): el voicebox no se toca y es la pantalla
   del centro; a cada lado, una pantalla con dos paneles, deslizando. En el Tesla nada de esto aplica. */
html.prex-carrusel #kp-carrusel { position: fixed; inset: 0; z-index: 50; overflow: hidden; pointer-events: none; }
html.prex-carrusel #kp-pista { display: flex; height: 100%; transition: transform .3s ease;
    transform: translateX(calc(-100vw * var(--kp-i, 0))); }
html.prex-carrusel .kp-pagina { flex: 0 0 100vw; height: 100%; box-sizing: border-box; padding: 48px 10px 64px;
    display: flex; flex-direction: column; gap: 14px; align-items: center; justify-content: center; overflow: hidden; }
html.prex-carrusel .kp-pagina:not(.kp-vb) { background: #000; pointer-events: auto; }
html.prex-carrusel .kp-pagina .kp-panel { zoom: var(--kp-mz, .5); width: var(--kp-mw, 620px); flex: none; }   /* ancho de diseño del coche, escalado entero */
html.prex-carrusel #kp-puntos { position: fixed; z-index: 51; left: 0; right: 0; top: 28px; display: flex;
    justify-content: center; gap: 10px; pointer-events: none; }
html.prex-carrusel #kp-puntos i { width: 9px; height: 9px; border-radius: 50%; background: #444; }
html.prex-carrusel #kp-puntos i.on { background: #ff2a2a; box-shadow: 0 0 6px #ff2a2a; }
html.prex-carrusel[data-theme="karr"] #kp-puntos i.on { background: #ffb020; box-shadow: 0 0 6px #ffb020; }
/* Guardián ampliado: ya ocupa la pantalla; dentro del carrusel crece en su sitio (fixed no sirve bajo un transform). */
html.prex-carrusel #kp-right2.kp-grande { position: relative; left: auto; top: auto; transform: none; width: auto;
    max-height: 100%; box-shadow: none; zoom: var(--kp-mz, .8); }
/* The small labels (ENERGY, NET, MODULE °C, CARGANDO…) read through the video too. */
html.prex-paneles .kp-lab { font-size: 14px; }
html.prex-paneles #kp2-ctx { font: bold 16px Arial, sans-serif; color: #f5b98a; }
/* kW and STEER each on its own line across the panel, bigger. */
html.prex-paneles div:has(> div > #kp-tun) { flex-direction: column; gap: 8px !important; margin-top: 8px !important; }
html.prex-paneles div:has(> #kp-tun) .kp-lab, html.prex-paneles div:has(> #kp-sig) .kp-lab { font-size: 15px; }
html.prex-paneles #kp-sig i, html.prex-paneles #kp-tun i { height: 16px; }
html.prex-paneles #kp-auto { font-size: 14px; padding: 2px 10px; }
html.prex-paneles #kp-nap { font-size: 20px; padding: 4px 8px; }
html.prex-paneles #kp-acc { font-size: 18px; padding: 0 8px; }   /* piloto del adaptativo junto a CRUISE SET */   /* «sigue a NAP», readable through the video */
""" + "\n".join(keep) + "\n"
    css = "/* Built by prototipos/salpicadero/construir.py; edit the prototype. */\n" + css
    # The in-car adjustments (sizes, legible labels, equal panels, inlined fonts...), see ajustes_coche.py.
    import sys
    sys.path.insert(0, str(HERE))
    import ajustes_coche
    css, _ = ajustes_coche.aplicar(css, OUT / "fonts")
    (OUT / "salpicadero.css").write_text(css)

    # JS: the panels' code + the extra panels' script from the prototype page. No demo, no replay.
    js = (SRC / "kitt-paneles.js").read_text()
    extra = re.search(r"<script>\n// The two extra panels;.*?\n(\(function \(\) \{.*?\n\}\)\(\);)\n</script>", page, re.S).group(1)
    js += "\n" + extra + "\n" + """
// ---- On the real page. /api/salpicadero gives every field already merged by the server: the CAN (panda),
// Scan My Tesla's OBDLink and Tessie, any subset; for each field the fastest source with a fresh value. A field that
// is missing or too old is not sent, and here it goes to dashes: never an old value shown as current.
// Polled every second while a live source (CAN or OBDLink) is sending, every 30 s with only Tessie.
// The song comes from PREX's own music player; date and time from the car's clock (CAN) or this screen's.
(function () {
  const $ = id => document.getElementById(id);
  const two = n => String(n).padStart(2, "0");
  const fmt = d => `${two(d.getDate())}-${two(d.getMonth() + 1)}-${d.getFullYear()} ${two(d.getHours())}:${two(d.getMinutes())}`;
  const dashes = () => {
    ["kp-spd", "kp-rpm", "kp-set"].forEach(id => { const e = $(id); if (e) e.textContent = "---"; });
    // also what comes with them: the last temperatures and power stayed on screen as if current.
    window.kpUpdate({ torque: null, power: null, gear: null, motorTemp: null, invTemp: null, battTemp: null });
  };
  dashes();
  window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", batt: null, cell: null, time: fmt(new Date()), km: null, odo: null, range: null, kwh: null, kwhLeft: null, counter: 2 });   // RANGE: no trip yet
  let carClock = null, kwhStart = null, live = false, timer = null, busy = false, lastOk = Date.now(), lastFast = 0;
  setInterval(() => window.kpUpdate({ time: carClock || fmt(new Date()) }), 15000);

  // One status line, most important first (as the prototype's replay). [text, important, level].
  const pilotoVivo = () => !!(local.motorFuente && local.motorFuente.v === "panda" && Date.now() - local.motorFuente.t < 3000) || !!(F.can && F.can.ok);
  function status(g, fast) {
    if (g("low12v")) return ["BATERIA 12V BAJA", true, "crit"];
    if (g("door") && g("speed") > 3) return ["PUERTA ABIERTA", true, "crit"];
    if (g("visionFrozen")) return ["CAMARA CONGELADA", true, g("steerAuto") ? "crit" : "warn"];
    if (g("calStatus") === 1 && g("calPct") >= 100 && g("planValid") === false) return ["PREXPILOT SIN PLAN", true, g("steerAuto") ? "crit" : "warn"];
    if (g("tpmsMin") != null && g("tpmsMin") < 2.6) return ["PRESION DE RUEDA BAJA", true, "warn"];
    if (g("calStatus") != null && (g("calStatus") !== 1 || g("calPct") < 100)) return ["PREXPILOT CALIBRANDO " + Math.round(g("calPct") || 0) + "%", true, "info"];
    if (g("steerAuto")) return ["MODO AUTO ACTIVADO", true, "info"];
    if (g("cruise")) return ["CRUCERO A " + g("cruiseSet"), false, "info"];
    if (!fast) return null;
    // nobody sends calStatus from the P30 any more. The panda's frames come from PrexPilot itself, so they mean it is on.
    if (g("calStatus") == null) return pilotoVivo() ? ["PREXPILOT ENCENDIDO - DOBLE PALANCA PARA ACTIVAR", false, "info"] : ["PREXPILOT APAGADO", false, "info"];
    if (!(g("speed") >= 29)) return ["PREXPILOT ACTIVABLE DESDE 29 KM/H", false, "info"];
    return ["PREXPILOT DISPONIBLE - DOBLE PALANCA PARA ACTIVAR", false, "info"];
  }

  // Bad coverage in the car: one request at a time with a 4 s limit, so they never pile up and an old
  // answer never overwrites a newer one; while there is no answer the panels say so instead of showing old numbers.
  function noLink() {
    const s = Math.round((Date.now() - lastOk) / 1000);
    if (!live || s < 3) return;   // only Tessie: nothing fast to lose
    if (localFresh()) { render(); return; }   // the app's OBD still feeds the panels
    if (s >= 10) dashes();
    window.kpUpdate({ msg: `SIN CONEXION CON ${(window.PREX_NOMBRE || "PREX").toUpperCase()} - HACE ${s} S`, important: true, level: "warn" });
  }

  async function poll() {
    if (busy) return;
    busy = true;
    let r = null;
    const ctl = new AbortController(), limit = setTimeout(() => ctl.abort(), 4000);
    try {
      const res = await fetch("/api/salpicadero?ligero=1", { cache: "no-store", credentials: "same-origin", signal: ctl.signal });
      if (res.ok) r = await res.json();
    } catch (_) { r = null; } finally { clearTimeout(limit); busy = false; }
    if (!r) { noLink(); return; }
    lastOk = Date.now();
    C = r.campos || {}; F = r.fuentes || {}; R = r;
    render();
  }

  // The app sends local CAN/OBD updates up to 20 times a second. Update the driving
  // instruments on the next animation frame and keep the full dashboard at 5 Hz.
  const viajeInfo = () => { const v = Array.isArray(R.viaje) ? R.viaje : [], k = Math.floor(Date.now() / 5000) % 4; return k < v.length ? v[k] : null; };
  let local = {}, C = {}, F = {}, R = {}, lastRender = 0, pending = null, drivingFrame = null, napTimer = null;
  const localFresh = () => Object.keys(local).some(k => Date.now() - local[k].t < 3000);
  const fastKeys = ["speedShown", "speed", "rpm", "gear", "power", "cruiseSet", "napPedido", "accEstado", "accPedida", "accDist"];
  // PrexPilot's adaptive cruise (accEstado…, every 0.5 s from the P30); hidden if older than 2 s.
  const accOf = now => {
    if (!local.accEstado || now - local.accEstado.t > 2000) return null;
    const v = k => local[k] ? local[k].v : null;
    return { estado: v("accEstado"), actua: !!v("accActua"), bloqueado: !!v("accBloqueado"), marcada: v("accMarcada"),
             pedida: v("accPedida"), dist: v("accDist"), delante: v("accDelante"), distancia: v("accDistancia") };
  };
  // «Sigue a NAP»: NAP in shadow on the P30 (PrexPilot NapSombra → PandaMotorReceiver → LocalCarData). Shown only
  // while fresh (0.5 s), at 30 km/h or more and with no indicator on, as NAP would only steer then.
  const napOf = now => {
    const ok = k => local[k] && now - local[k].t < 500;
    if (!ok("napPedido") || !ok("napVolante") || local.napBlink?.v) return null;
    const v = (local.speed && now - local.speed.t < 1000) ? local.speed.v : null;
    if (v == null || v < 30) return null;
    return { pedido: local.napPedido.v, volante: local.napVolante.v, tope: !!local.napTope?.v };
  };

  function renderDriving() {
    drivingFrame = null;
    const now = Date.now();
    const fresh = k => local[k] && now - local[k].t < 3000;
    const data = {};
    const speed = (fresh("speedShown") ? local.speedShown.v : null) ?? (fresh("speed") ? local.speed.v : null);
    if (speed != null) {
      data.speed = speed;
      data.cruiseSet = fresh("cruiseSet") ? local.cruiseSet.v : C.cruiseSet?.v;
    }
    for (const k of ["rpm", "gear", "power"]) if (fresh(k)) data[k] = local[k].v;
    if (local.napPedido) {
      data.steer = fresh("steer") ? local.steer.v : C.steer?.v; data.nap = napOf(now);
      // if the P30 stops sending, nothing else would redraw: hide NAP's request once it goes stale.
      clearTimeout(napTimer);
      if (data.nap) napTimer = setTimeout(() => { if (drivingFrame === null) drivingFrame = requestAnimationFrame(renderDriving); }, 520);
    }
    if (local.accEstado) data.acc = accOf(now);
    if (Object.keys(data).length) window.kpUpdate(data);
  }

  window.prexLocalPanels = f => {
    if (!f) return;
    const t = Date.now();
    const changed = fastKeys.some(k => Object.prototype.hasOwnProperty.call(f, k) &&
      (!local[k] || local[k].v !== f[k] || t - local[k].t >= 3000));
    for (const k in f) if (k[0] !== "_") local[k] = { v: f[k], t };
    if (changed && drivingFrame === null) drivingFrame = requestAnimationFrame(renderDriving);
    if (pending === null) pending = setTimeout(() => { pending = null; render(); }, Math.max(0, 200 - (t - lastRender)));
  };

  const SLOW = { motorTemp: 120000, invTemp: 120000, modMin: 120000, modMax: 120000, cells: 120000, cellVMin: 120000, cellVMax: 120000,
    cellsV: 120000, batt: 120000, range: 120000, odo: 600000, packV: 10000, gear: 8000 };

  // TRIP: the app counts km since it started and never went back to zero. Here the trip's own: it starts again
  // after 15 min without data (as the server's trip) and survives a page reload; the server's figure if it is larger.
  let viaje = null;
  try { viaje = JSON.parse(localStorage.getItem("prexViaje")); } catch (_) {}
  function kmViaje(fresco) {
    const t = Date.now();
    if (fresco) {
      const x = local.km.v;
      if (!viaje || !(t - viaje.t < 900000) || !(viaje.km >= 0)) { viaje = { km: 0, x, t }; kwhStart = null; }
      const d = x - viaje.x;
      if (d > 0 && d < 300) viaje.km += d; else if (d < 0 && x < 5) viaje.km += x;   // the app started again: its count is from zero
      const guarda = !viaje.g || t - viaje.g > 10000;
      viaje.x = x; viaje.t = t;
      if (guarda) { viaje.g = t; try { localStorage.setItem("prexViaje", JSON.stringify(viaje)); } catch (_) {} }
    }
    const s = C.km && t - lastOk < 10000 ? C.km.v : null, m = viaje && t - viaje.t < 900000 ? viaje.km : null;
    return s == null ? m : m == null ? s : Math.max(s, m);
  }

  // panel AVERIAS. [text, "ok" | "warn" | "crit"]. Limits are ours and provisional, except the modules' (the ones of the
  // cells view). Cells are only judged at rest: under load or charge the difference is normal, so it is shown without colour.
  function diagnostico(g) {
    const n = (v, a, r) => v >= r ? "crit" : v >= a ? "warn" : "ok", hay = v => v != null && Number.isFinite(Number(v));
    const c = (v, a, r) => hay(v) ? [`${Math.round(v)}°C`, n(v, a, r)] : [null, "ok"];
    const ts = (Array.isArray(g("cells")) ? g("cells") : []).filter(hay);
    const lo = ts.length ? Math.min(...ts) : g("modMin"), hi = ts.length ? Math.max(...ts) : g("modMax");
    const dm = hay(lo) && hay(hi) ? hi - lo : null, dv = hay(g("cellVMin")) && hay(g("cellVMax")) ? Math.round((g("cellVMax") - g("cellVMin")) * 1000) : null;
    const enUso = !!g("charging") || Math.abs(g("power") || 0) > 1 || (g("speed") ?? g("speedShown") ?? 0) > 1;
    const floja = g("batt") != null && g("batt") < 25;   // Guardian's limits (cells.py): twice as wide on a low battery
    const v12 = g("v12"), baja = g("low12v");
    return { motor: c(g("motorTemp"), 110, 130), inversor: c(g("invTemp"), 75, 90), bateria: c(hi, 50, 55),
      dmod: dm == null ? [null, "ok"] : [`${dm.toFixed(1)}°C`, n(dm, 2.5, 4)],
      dcel: dv == null ? [null, "ok"] : [`${dv} mV`, enUso ? "uso" : n(dv, floja ? 60 : 30, floja ? 100 : 50)],
      v12: baja ? ["BAJA", "crit"] : hay(v12) ? [`${Number(v12).toFixed(1)} V`, "ok"] : baja === false ? ["OK", "ok"] : [null, "ok"] };
  }

  function render() {
    lastRender = Date.now();
    // the app's own OBD values (window.prexLocal) win while fresh: no round trip to the server for them.
    const fresh = k => local[k] && Date.now() - local[k].t < 3000;
    // the OBD comes round every ~7 s, so without the server
    // these went to dashes after 3 s. Slow values keep for as long as in the server's merge (CADUCIDAD_CAMPO).
    const slow = k => SLOW[k] && local[k] && Date.now() - local[k].t < SLOW[k];
    const g = k => (fresh(k) ? local[k].v : C[k] ? C[k].v : slow(k) ? local[k].v : null), has = k => fresh(k) || !!C[k];
    const mine = localFresh();
    const fast = mine || !!((F.can && F.can.ok) || (F.smt && F.smt.ok));
    if (fast) lastFast = Date.now();
    // Keep asking every second for 5 min after the last live data, so a sender back from a coverage gap shows at once.
    const want = Date.now() - lastFast < 300000;
    if (want !== live) { live = want; clearInterval(timer); timer = setInterval(poll, live ? 1000 : 30000); }
    if (!Object.keys(C).length && !mine) { dashes(); window.kpUpdate({ msg: "SIN DATOS DEL COCHE", important: false, level: "info", lights: {} }); return; }
    if (!has("speed") && !has("speedShown")) $("kp-spd").textContent = "---";
    if (!has("rpm") && !(window.prexV8 && Date.now() - window.prexV8.t < 500)) $("kp-rpm").textContent = "---";   // the V8's tachometer keeps its digits
    kmViaje(fresh("km"));   // first: a new trip also starts its kWh
    // Trip energy: pack energy (Tessie) when the panels first saw it, minus now.
    if (g("kwhLeft") != null && kwhStart == null) kwhStart = g("kwhLeft");
    carClock = g("clock") ? fmt(new Date(g("clock") * 1000)) : null;
    const d = {
      speed: (fresh("speedShown") ? local.speedShown.v : null) ??
             (fresh("speed") ? local.speed.v : null) ?? g("speedShown") ?? g("speed"), rpm: g("rpm"), torque: g("torque"), power: g("power"),
      gear: g("gear"), steer: g("steer"), steerAuto: !!g("steerAuto"), steerPlan: g("steerPlan"), cruiseSet: g("cruiseSet"),
      nap: napOf(Date.now()), acc: accOf(Date.now()),
      lights: { lo: !!g("lo"), hi: !!g("hi"), left: !!g("left"), right: !!g("right"), brake: !!g("brake"), regen: !!g("regen") || g("power") < -2, cruise: !!g("cruise") },
      cell: g("bars"), motorTemp: g("motorTemp"), invTemp: g("invTemp"), cabin: g("cabin"), outside: g("outside"),
      batt: g("batt"), range: g("range"), odo: g("odo"), km: kmViaje(fresh("km")), autoKm: g("autoKm"),
      kwh: kwhStart != null && g("kwhLeft") != null ? Math.max(0, kwhStart - g("kwhLeft")) : null,
      // The fuel gauge: energy left and the full pack it implies (Tessie gives both kWh left and %).
      kwhLeft: g("kwhLeft"), kwhFull: g("kwhLeft") != null && g("batt") > 5 ? g("kwhLeft") / (g("batt") / 100) : null,
      battTemp: g("modMax"), cells: Array.isArray(g("cells")) ? g("cells") : [], modMin: g("modMin"), modMax: g("modMax"),
      // Cell voltages (OBD): the spread is only meaningful at rest, not charging or driving.
      cellVMin: g("cellVMin"), cellVMax: g("cellVMax"), cellsV: Array.isArray(g("cellsV")) ? g("cellsV") : [], vEnUso: !!g("charging") || Math.abs(g("power") || 0) > 1 || (g("speed") ?? g("speedShown") ?? 0) > 1,
      // Charging: the window alternates, 6 s the charge and 4 s the date and time .
      // without charging, the last PrexPilot trip takes 10 s of every 20 (viajeInfo).
      info: g("charging") ? (Math.floor(Date.now() / 1000) % 10 < 6 ? `CARGA ${Math.round(g("chargeKw") || 0)}KW BAT ${Math.round(g("batt") || 0)}` : null) : viajeInfo(),
      status: { locked: !!g("locked"), sentry: !!g("sentry"), charging: !!g("charging"), door: !!g("door"),
                low12v: !!g("low12v"), tpms: g("tpmsMin") != null && g("tpmsMin") < 2.6 },
      time: carClock || fmt(new Date()),
      ctx: g("charging") ? "CARGANDO" : g("precond") ? "PREPARANDO" : null,
      // Panel 4: Guardian's findings drawn on the car, and the thermal view's figures that some source gives.
      guardian: Array.isArray(R.guardian) ? R.guardian : [],
      averias: R.averias,
      termico: diagnostico(g),
    };
    // The voicebox turbine follows the motor: script.js reads this while FUEL is on.
    if (!fresh("rpm")) window.prexMotor = { rpm: g("rpm"), power: g("power"), pedal: g("pedal"), gear: g("gear"), t: Date.now() };   // the app's own: script.js
    // TRIP once the CAN measures the trip; only the first time, so a tap (KM, RANGE, AUTO) stays (it went back every second).
    if (has("km") && !window.kpTripPuesto) { d.counter = 1; window.kpTripPuesto = true; }
    const st = mine && live && Date.now() - lastOk > 4000 ? [`SIN CONEXION CON ${(window.PREX_NOMBRE || "PREX").toUpperCase()} - DATOS DEL OBD`, false, "warn"] : status(g, fast);
    if (st) Object.assign(d, { msg: st[0], important: st[1], level: st[2] });
    else {   // only Tessie: say how old its data is, as before
      const at = C.batt ? new Date((R.now - C.batt.age) * 1000) : null, when = at ? ` DE LAS ${two(at.getHours())}:${two(at.getMinutes())}` : "";
      Object.assign(d, { msg: (g("online") === false ? "COCHE DORMIDO - " : "") + "DATOS DE TESSIE" + when, important: false, level: "info" });
    }
    // where the motor's rpm
    // come from (the app's LocalCarData: PrexPilot's panda over Wi-Fi, or the OBD) and how many a second, 4 s of
    // every 12, over the song; never over a warning.
    const mf = fresh("motorFuente") ? local.motorFuente.v : null, mhz = fresh("motorHz") ? local.motorHz.v : null;
    if (mf && !(st && st[1]) && Math.floor(Date.now() / 1000) % 12 < 4) {
      const rate = mhz == null ? "" : mhz < 0.5 ? " MENOS DE 1 POR SEG" : ` ${Math.round(mhz)} POR SEG`;   // no «/» or «.»: the 14-segment font may lack them
      Object.assign(d, { msg: (mf === "panda" ? "MOTOR: PANDA" : "MOTOR: OBD") + rate, important: true, level: "info" });
    }
    window.kpUpdate(d);
  }
  poll();
  timer = setInterval(poll, 30000);

  // The last trip's two texts (server: prex_ultimo_viaje, ≤ 36 h old), 5 s each, then 10 s of date and time. Parked, the
  // poll is every 30 s, so this keeps them turning; charging keeps its own message.
  setInterval(() => { if (!(C.charging && C.charging.v)) window.kpUpdate({ info: viajeInfo() }); }, 5000);

  let lastSong;
  setInterval(() => {
    let song = null;
    try { const now = window.PrexMusic?.nowPlaying?.(); song = now && now.playing ? now.title : null; } catch (_) {}
    if (song !== lastSong) { lastSong = song; window.kpUpdate({ song }); }
  }, 2000);
})();
"""
    (OUT / "salpicadero.js").write_text("// Built by prototipos/salpicadero/construir.py; edit the prototype.\n" + js)
    print("escrito en", OUT)


if __name__ == "__main__":
    main()
