"""Ajustes de la página real hechos en el coche (tamaños, letras legibles, paneles iguales, fuentes dentro del CSS, sin
desenfoque, botones del ancho del voicebox). Se hicieron a mano sobre app/static/salpicadero/salpicadero.css y una
reconstrucción los borró; aquí se repiten, en el mismo orden, para que construir.py los conserve. Cada paso exige que
su texto de partida exista una sola vez: si el prototipo cambia, falla en vez de romper el diseño.
"""
import base64
import pathlib


def _rep(s, a, b):
    assert s.count(a) == 1, a[:70]
    return s.replace(a, b)


def aplicar(s, fonts_dir):
    # 1. Panel 4 cabe (17:11 UTC)
    a = "html.prex-paneles .kp-panel { width: calc(min(42vw, 470px) / var(--kp-zoom)); }\n"
    s = _rep(s, a, a + """/* its 16 numbered modules with temperature and
   mean voltage (15 px) need ~420 px; at 300 the last rows and the cell-voltage line went below the panel. The bottom
   pair grows to fit it (panel 3 just gets more room) and cargador.js shrinks everything to the screen. */
html.prex-paneles .kp-panel.kp-extra { height: 420px; }
""")
    # 1b. paneles más grandes
    s = _rep(s, "html.prex-paneles .kp-panel { width: calc(min(42vw, 470px) / var(--kp-zoom)); }",
             "html.prex-paneles .kp-panel { width: calc(min(47vw, 560px) / var(--kp-zoom)); }   /* panels bigger */")
    # 2.
    s = _rep(s, "html.prex-paneles .kp-panel.kp-extra { height: 420px; }",
             "html.prex-paneles .kp-panel.kp-extra { height: 450px; }   /* 440 measured at zoom .78, a little margin */")
    # 3. «hazlo más grande»
    s += """/* panel 3 grew to 450 px with panel 4 and its content looked sparse. Bigger digits,
   taller ENERGY/NET bars, bigger date window and lamps, so it fills the panel. Only on the real page. */
html.prex-paneles #kp-left2 .kp-d7 { font-size: 36px !important; }
html.prex-paneles #kp-left2 .kp-lab { font-size: 15px; }
html.prex-paneles #kp-left2 #kp2-fuel i, html.prex-paneles #kp-left2 #kp2-sig i { height: 24px; }
html.prex-paneles #kp-left2 .kp-d14t { font-size: 26px !important; }
html.prex-paneles #kp-left2 #kp2-lamps span { font-size: 20px; padding: 12px 2px; }
"""
    legible = s
    # 4. letras legibles
    s += """/* Readable letters whatever the profile. The panels were
   translucent over a busy photo and their labels 9-11 px in light grey: darker, more opaque panels, and bigger,
   brighter labels with a dark edge. Same for KITT, KARR and PREX (only the digit colours change with the profile). */
html.prex-paneles .kp-panel { background: linear-gradient(180deg, rgba(12, 14, 20, 0.82) 0%, rgba(5, 5, 9, 0.88) 100%);
    -webkit-backdrop-filter: blur(4px); backdrop-filter: blur(4px); border-color: rgba(220, 220, 235, 0.22); }
html.prex-paneles .kp-lab { font-size: 15px; color: #f4f4ee; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
html.prex-paneles .kp-dim { color: #c4c4bc; }
html.prex-paneles #kp-right2 .kp2-val { color: #f0f0e8; }
"""
    # 5.
    s = _rep(s, "html.prex-paneles .kp-lab { font-size: 15px; color: #f4f4ee; text-shadow: 0 1px 2px #000, 0 0 3px #000; }",
             """html.prex-paneles .kp-lab { font-size: 19px; color: #f4f4ee; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
html.prex-paneles #kp-left2 .kp-lab { font-size: 19px; }
html.prex-paneles #kp-right2 .kp2-val { font-size: 17px; }
html.prex-paneles #kp2-cells .kp-lab { font-size: 13px !important; width: 18px !important; }
html.prex-paneles #kp-right2 .p4-tabs button { font-size: 16px; }""")
    s = s.replace("html.prex-paneles #kp-left2 .kp-lab { font-size: 15px; }\n", "")
    # 6.
    s = _rep(s, """html.prex-paneles .kp-lab { font-size: 19px; color: #f4f4ee; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
html.prex-paneles #kp-left2 .kp-lab { font-size: 19px; }""",
             """html.prex-paneles .kp-panel .kp-lab { font-size: 19px !important; color: #f4f4ee; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
html.prex-paneles #kp-right2.kp-grande .kp-lab { font-size: 22px !important; }
html.prex-paneles .kp-panel .kp-num { font-size: 19px !important; color: #f6f2de !important; }
html.prex-paneles #kp-gear span { font-size: 18px; color: #d0d0c8; }
html.prex-paneles #kp-sel span { font-size: 18px !important; color: #e6e6de !important; }
html.prex-paneles .kp-unit { font-size: 18px; }""")
    # 7.
    s = _rep(s, "html.prex-paneles .kp-panel.kp-extra { height: 450px; }   /* 440 measured at zoom .78, a little margin */",
             "html.prex-paneles .kp-panel { height: 320px; }   /* bigger labels (19 px) */\n"
             "html.prex-paneles .kp-panel.kp-extra { height: 490px; }   /* panel 4 measured 484 with 19 px labels and 17 px values */")
    iguales = s          # (el ensayo «ancho» de 18:33 se deshizo a las 18:34)
    # 8. paneles iguales (18:40)
    for a, b in (('url(fonts/DSEG7Classic-Bold.woff2)', 'url(fonts/DSEG7Classic-Bold.woff2?v=20261118)'),
                 ('url(fonts/DSEG14Classic-Bold.woff2)', 'url(fonts/DSEG14Classic-Bold.woff2?v=20261118)'),
                 ('html.prex-paneles .kp-panel { height: 320px; }   /* bigger labels (19 px) */\nhtml.prex-paneles .kp-panel.kp-extra { height: 490px; }   /* panel 4 measured 484 with 19 px labels and 17 px values */',
                  '/* the four the same height; panel 4 packs its rows tighter. */\nhtml.prex-paneles .kp-panel, html.prex-paneles .kp-panel.kp-extra { height: 400px; }\nhtml.prex-paneles #kp2-cells { gap: 1px !important; margin: 3px 0 !important; }')):
        s = _rep(s, a, b)
    s = _rep(s, "html.prex-paneles #kp-right2 .kp2-val { font-size: 17px; }", "html.prex-paneles #kp-right2 .kp2-val { font-size: 15px; }")
    s += """/* with the four panels the same height, panels 1 and 2 spread their rows over the whole panel. */
html.prex-paneles #kp-left, html.prex-paneles #kp-right { justify-content: space-between; }
"""
    # 9. fuentes dentro del CSS (18:53)
    for fam, f in (("KpD7", "DSEG7Classic-Bold.woff2"), ("KpD14", "DSEG14Classic-Bold.woff2")):
        a = f'@font-face {{ font-family: {fam}; src: url(fonts/{f}?v=20261118) format("woff2"); }}'
        b64 = base64.b64encode((pathlib.Path(fonts_dir) / f).read_bytes()).decode()
        s = _rep(s, a, f'@font-face {{ font-family: {fam}; src: url(data:font/woff2;base64,{b64}) format("woff2"); }}')
    s = s.replace('/* Status line (8/11', '/* the fonts go inside this file (DSEG, OFL, fonts/DSEG-LICENSE.txt): in the light cast the Tesla loads them from\n   another origin and a separate font file needs CORS and can be stuck in a cache; inlined, nothing can fail. */\n/* Status line (8/11', 1)
    fuentes = s
    # 10. sin desenfoque (19:03)
    s += """/* the car's browser (MCU2) redraws the light-cast copy on every voicebox
   animation; a 4 px backdrop blur under four big panels and double text shadows are expensive there. The panels are
   82-88 % opaque, so the blur added nothing: no blur, one light shadow. */
html.prex-paneles .kp-panel { -webkit-backdrop-filter: none; backdrop-filter: none; box-shadow: none; }
html.prex-paneles .kp-panel .kp-lab { text-shadow: 0 1px 1px #000; }
"""
    # 11. botones del ancho del voicebox (19:50)
    s += """/* NORMAL CRUISE, AUTO CRUISE and PURSUIT as wide as the LED voicebox above them (192 px, at least). */
html.prex-paneles .panel.center .button { width: 192px; }
html.prex-paneles[data-modebtn="partido"] .panel.center .button { --w: 192px; }
"""
    return s, dict(legible=legible, iguales=iguales, fuentes=fuentes)
