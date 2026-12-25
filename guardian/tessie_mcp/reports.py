from __future__ import annotations

import io
import time
from xml.sax.saxutils import escape
from datetime import datetime
from statistics import median
from typing import Any

from reportlab.graphics.shapes import Circle, Drawing, Line, Path, Rect, String as _String
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER, TA_LEFT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.platypus import (
    BaseDocTemplate,
    Frame,
    KeepTogether,
    PageTemplate,
    Paragraph as _Paragraph,
    Spacer,
    Table,
    TableStyle,
)

from .alerts import short_text
from .idioma import ingles, traduce
from .trends import real_range


INK = colors.HexColor("#122019")
MUTED = colors.HexColor("#63746B")
FAINT = colors.HexColor("#87958E")
GREEN = colors.HexColor("#38A865")
GREEN_SOFT = colors.HexColor("#EAF7EE")
AMBER = colors.HexColor("#D9982E")
AMBER_SOFT = colors.HexColor("#FFF5DF")
RED = colors.HexColor("#CF554F")
RED_SOFT = colors.HexColor("#FDEDEC")
BLUE = colors.HexColor("#4C87BD")
LINE = colors.HexColor("#DDE6E0")
PANEL = colors.HexColor("#F7FAF8")


def Paragraph(text: str, style: ParagraphStyle) -> _Paragraph:
    return _Paragraph(traduce(text), style)


def String(x: float, y: float, text: str, **kw: Any) -> _String:
    return _String(x, y, traduce(text), **kw)


def _text(value: Any, fallback: str = "No disponible") -> str:
    value = str(value or "").strip()
    return escape(value) if value else fallback


def _number(value: Any, digits: int = 0) -> str:
    try:
        number = float(value)
    except (TypeError, ValueError):
        return "No disponible"
    if ingles():
        return f"{number:,.{digits}f}"
    rendered = f"{number:,.{digits}f}".replace(",", "X").replace(".", ",").replace("X", ".")
    return rendered


def _odometer_km_text(state: dict[str, Any]) -> str:
    """Render the odometer in kilometres only when the source unit is known.

    Tessie's current-state endpoint exposes the vehicle GUI unit rather than a
    distance-format option. A raw odometer can therefore be miles even for a
    report written in Spanish.
    """
    vehicle = state.get("vehicle_state") or {}
    gui = state.get("gui_settings") or {}
    try:
        odometer = float(vehicle.get("odometer"))
    except (TypeError, ValueError):
        return "No disponible"
    # The vehicle state API always gives miles; gui_distance_units is only what the screen shows (the
    # reference car: 181,568.78 here, 292,205.9 km from Tessie's km drives = ×1.609344).
    return f"{_number(odometer * 1.609344, 0)} km"


def _current_range_km_text(state: dict[str, Any]) -> str:
    """Render current range using the GUI distance unit returned with state."""
    charge = state.get("charge_state") or {}
    gui = state.get("gui_settings") or {}
    try:
        battery_range = float(charge.get("battery_range"))
    except (TypeError, ValueError):
        return "No disponible"
    return f"{_number(battery_range * 1.609344, 1)} km"   # always miles in the state API (see above)


def _date(timestamp: Any, with_time: bool = False) -> str:
    try:
        value = float(timestamp)
    except (TypeError, ValueError):
        return "No disponible"
    if value > 100_000_000_000:
        value /= 1000
    return datetime.fromtimestamp(value).strftime("%d/%m/%Y %H:%M" if with_time else "%d/%m/%Y")


def _tone(level: str) -> tuple[colors.Color, colors.Color]:
    if level == "rojo":
        return RED, RED_SOFT
    if level in {"ámbar", "amber"}:
        return AMBER, AMBER_SOFT
    if level == "verde":
        return GREEN, GREEN_SOFT
    return MUTED, PANEL


def _styles() -> dict[str, ParagraphStyle]:
    base = getSampleStyleSheet()
    make = lambda name, size, lead, color=INK, bold=False, **kw: ParagraphStyle(
        name, parent=base["Normal"], fontName="Helvetica-Bold" if bold else "Helvetica", fontSize=size, leading=lead, textColor=color, **kw)
    return {
        "title": make("GTitle", 24, 28, bold=True, alignment=TA_LEFT, spaceAfter=4),
        "subtitle": make("GSubtitle", 9.5, 14, MUTED),
        "h1": make("GH1", 15, 19, bold=True, spaceBefore=12, spaceAfter=5, keepWithNext=1),
        "h2": make("GH2", 10.5, 14, bold=True, spaceAfter=2, keepWithNext=1),
        "body": make("GBody", 9, 13, MUTED),
        "fact": make("GFact", 9, 13),
        "small": make("GSmall", 7.6, 10.5, MUTED),
        "verdict": make("GVerdict", 17, 21, bold=True, spaceAfter=3),
        "metric": make("GMetric", 15, 18, bold=True, alignment=TA_CENTER),
        "metric_label": make("GMetricLabel", 7.6, 10, MUTED, alignment=TA_CENTER),
        "head": make("GHead", 7.6, 10, MUTED, bold=True),
        "cell": make("GCell", 8.2, 11),
    }


def _page(canvas, doc) -> None:
    width, height = A4
    canvas.saveState()
    canvas.setFillColor(GREEN)
    canvas.roundRect(18 * mm, height - 16 * mm, 5 * mm, 5 * mm, 1.6 * mm, fill=1, stroke=0)
    canvas.setFillColor(INK)
    canvas.setFont("Helvetica-Bold", 9)
    canvas.drawString(26 * mm, height - 14.6 * mm, traduce("Guardián"))
    canvas.setFillColor(MUTED)
    canvas.setFont("Helvetica", 7.6)
    canvas.drawRightString(width - 18 * mm, height - 14.6 * mm, traduce("Informe de diagnóstico"))
    canvas.setStrokeColor(LINE)
    canvas.line(18 * mm, 13 * mm, width - 18 * mm, 13 * mm)
    canvas.drawString(18 * mm, 8.5 * mm, traduce("Diagnóstico a distancia. No sustituye una revisión en el taller."))
    canvas.drawRightString(width - 18 * mm, 8.5 * mm, traduce(f"Página {doc.page}"))
    canvas.restoreState()


WIDTH = 174 * mm


def _table(rows: list[list[Any]], widths: list[float], *extra: tuple, header: bool = True) -> Table:
    table = Table(rows, colWidths=[w * mm for w in widths], repeatRows=1 if header else 0)
    table.setStyle(TableStyle([
        *([("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#EAF2ED"))] if header else []),
        ("BOX", (0, 0), (-1, -1), 0.5, LINE), ("LINEBELOW", (0, 0), (-1, -2), 0.4, LINE),
        ("VALIGN", (0, 0), (-1, -1), "TOP"), ("LEFTPADDING", (0, 0), (-1, -1), 6), ("RIGHTPADDING", (0, 0), (-1, -1), 6),
        ("TOPPADDING", (0, 0), (-1, -1), 4), ("BOTTOMPADDING", (0, 0), (-1, -1), 5), *extra,
    ]))
    return table


def _grid(items: list[tuple[str, str]], styles: dict[str, ParagraphStyle]) -> Table:
    cells = [[Paragraph(value, styles["metric"]), Paragraph(label, styles["metric_label"])] for label, value in items]
    return _table([cells], [174 / len(cells)] * len(cells), ("BACKGROUND", (0, 0), (-1, -1), PANEL), ("INNERGRID", (0, 0), (-1, -1), 0.5, LINE),
                  ("TOPPADDING", (0, 0), (-1, -1), 8), ("BOTTOMPADDING", (0, 0), (-1, -1), 8), header=False)


def _finding_card(item: dict[str, Any], styles: dict[str, ParagraphStyle]) -> Table:
    foreground, background = _tone(str(item.get("nivel") or "neutral"))
    label = "Atención" if item.get("nivel") == "rojo" else "Vigilar"
    sure = {"alta": "Fiabilidad alta", "media": "Fiabilidad media", "baja": "Fiabilidad baja: es una sola lectura o muy pocas"}.get(item.get("confianza"), "")
    fact = _text(item.get("hecho_observado"))
    return _table([[
        Paragraph(f"<font color='{foreground.hexval().replace('0x', '#')}'><b>{label}</b></font>", styles["fact"]),
        [Paragraph(fact[:1].upper() + fact[1:], styles["h2"]), Paragraph(_text(item.get("inferencia")), styles["body"]),
         Paragraph(f"<b>Qué hacer:</b> {_text(item.get('acción_recomendada'))}", styles["fact"]), Paragraph(sure, styles["small"])],
    ]], [24, 150], ("BACKGROUND", (0, 0), (0, 0), background), header=False)


CHECK_STYLE = {"atención": ("Atención", RED), "vigilar": ("Vigilar", AMBER), "anotado": ("Anotado", BLUE), "correcto": ("Correcto", GREEN), "sin datos": ("Sin datos", FAINT)}


def _checks_table(checks: list[dict[str, Any]], styles: dict[str, ParagraphStyle]) -> Table:
    rows: list[list[Any]] = [[Paragraph(x, styles["head"]) for x in ("Comprobación", "Resultado", "Lectura")]]
    for item in checks:
        label, color = CHECK_STYLE.get(str(item.get("estado")), ("Sin datos", FAINT))
        detail = f"<br/><font color='#63746B' size='7.6'>{_text(item.get('detalle'))}</font>" if item.get("detalle") else ""
        when = f"<br/><font color='#63746B' size='7.6'>Medido el {_date(item['fecha'], True)}</font>" if item.get("fecha") else ""
        rows.append([Paragraph(_text(item.get("nombre")), styles["cell"]),
                     Paragraph(f"<font color='{color.hexval().replace('0x', '#')}'><b>{label}</b></font>", styles["cell"]),
                     Paragraph(f"{_text(item.get('resultado'))}{detail}{when}", styles["cell"])])
    return _table(rows, [52, 24, 98])


def _chart(rows: list[dict[str, Any]], key: str, *, title: str, unit: str, digits: int = 0, secondary: str | None = None) -> Drawing:
    """One measured line, and the outside temperature behind it when it helps to read it."""
    width, height = WIDTH, 50 * mm
    drawing = Drawing(width, height)
    drawing.add(Rect(0, 0, width, height, rx=6, ry=6, fillColor=PANEL, strokeColor=LINE, strokeWidth=0.5))
    drawing.add(String(10, height - 15, title, fontName="Helvetica-Bold", fontSize=9, fillColor=INK))
    rows = [row for row in rows if isinstance(row.get(key), (int, float)) and row.get("timestamp")]
    if len(rows) < 2:
        drawing.add(String(width / 2, height / 2, "Todavía no hay datos suficientes", textAnchor="middle", fontName="Helvetica", fontSize=9, fillColor=MUTED))
        return drawing
    left, right, bottom, top = 48, width - (34 if secondary else 14), 24, height - 28
    first, last = float(rows[0]["timestamp"]), float(rows[-1]["timestamp"])
    x = lambda row: left + (float(row["timestamp"]) - first) / max(last - first, 1) * (right - left)

    def line(points: list[tuple[float, float]], color: colors.Color, weight: float) -> tuple[float, float]:
        values = [v for _, v in points]
        pad = max((max(values) - min(values)) * 0.12, 0.5)
        low, high = min(values) - pad, max(values) + pad
        path = Path()
        for i, (px, v) in enumerate(points):
            (path.lineTo if i else path.moveTo)(px, bottom + (v - low) / (high - low) * (top - bottom))
        path.strokeColor, path.strokeWidth, path.fillColor = color, weight, None
        drawing.add(path)
        return low, high

    for ratio in (0, 0.5, 1):
        y = bottom + ratio * (top - bottom)
        drawing.add(Line(left, y, right, y, strokeColor=LINE, strokeWidth=0.5))
    warm = [(x(row), float(row[secondary])) for row in rows if secondary and isinstance(row.get(secondary), (int, float))]
    if len(warm) > 1:
        t_low, t_high = line(warm, colors.HexColor("#E8C48A"), 1)
        for value, y in ((t_high, top), (t_low, bottom)):
            drawing.add(String(right + 4, y - 2, f"{value:.0f} °C", fontName="Helvetica", fontSize=7, fillColor=AMBER))
        drawing.add(String(width - 12, height - 15, "temperatura exterior", textAnchor="end", fontName="Helvetica", fontSize=7, fillColor=AMBER))
    points = [(x(row), float(row[key])) for row in rows]
    low, high = line(points, GREEN, 1.6)
    for ratio in (0, 0.5, 1):
        drawing.add(String(left - 5, bottom + ratio * (top - bottom) - 2, f"{_number(low + ratio * (high - low), digits)}{unit}", textAnchor="end", fontName="Helvetica", fontSize=7, fillColor=MUTED))
    drawing.add(Circle(points[-1][0], bottom + (points[-1][1] - low) / (high - low) * (top - bottom), 2.2, fillColor=GREEN, strokeColor=colors.white, strokeWidth=0.5))
    for row, anchor in ((rows[0], "start"), (rows[-1], "end")):
        drawing.add(String(x(row), 9, _date(row["timestamp"]), textAnchor=anchor, fontName="Helvetica", fontSize=7, fillColor=MUTED))
    return drawing


def _daily(series: list[dict[str, Any]], key: str) -> list[dict[str, Any]]:
    """Median of each day: several samples of one day drew a saw that looked like a fault."""
    days: dict[str, list[dict[str, Any]]] = {}
    for row in series:
        if isinstance(row.get(key), (int, float)) and row.get("timestamp"):
            days.setdefault(_date(row["timestamp"]), []).append(row)
    middle = lambda rows, k: (lambda v: median(v) if v else None)([float(r[k]) for r in rows if isinstance(r.get(k), (int, float))])
    return [{"timestamp": rows[-1]["timestamp"], key: middle(rows, key), "outside_temp_c": middle(rows, "outside_temp_c")} for rows in days.values()]


def _alert_name(group: dict[str, Any]) -> str:
    return _text(short_text(group))


def _ago(days: Any) -> str:
    return "sin fecha" if days is None else "hoy" if days == 0 else "ayer" if days == 1 else f"hace {days} días"


MONTHS = ("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")


def _episodes(groups: list[dict[str, Any]]) -> list[tuple[str, str, int]]:
    """Serious alerts of the past, by month and system: a workshop reads «August 2025, battery, 28 codes» at a glance."""
    found: dict[tuple[int, int, str], set[str]] = {}
    for g in groups:
        if g.get("serious") and g.get("last_seen") and (g.get("days_since_last") or 0) > 90:
            at = datetime.fromtimestamp(g["last_seen"])
            found.setdefault((at.year, at.month, (g.get("subsystem") or {}).get("label") or "Otros"), set()).add(str(g.get("code")))
    return [(f"{MONTHS[month - 1].capitalize()} de {year}", label, len(codes)) for (year, month, label), codes in sorted(found.items(), reverse=True)]


VERDICT = {
    "rojo": ("Hay algo que requiere atención", "Lee los puntos en rojo antes de hacer un viaje largo."),
    "ámbar": ("Hay algo que vigilar", "No hay ningún punto en rojo, pero conviene revisar lo que aparece abajo."),
    "verde": ("No he encontrado nada que vigilar", "Lo que se ha podido medir está dentro de lo normal en este coche. Lo que no se puede medir a distancia aparece como «Sin datos»."),
}


def build_vehicle_report(overview: dict[str, Any], trends: dict[str, Any], *, generated_at: int | None = None) -> bytes:
    """Conclusion first, what was checked (and what could not be), then the data behind it."""
    styles = _styles()
    generated_at = int(generated_at or time.time())
    state = overview.get("state") or {}
    charge, climate = state.get("charge_state") or {}, state.get("climate_state") or {}
    profile, diagnostic = overview.get("capability_profile") or {}, overview.get("diagnostic") or {}
    alerts, health = overview.get("alert_analysis") or {}, overview.get("battery_health") or {}
    latest, groups = health.get("latest") or {}, alerts.get("groups") or []
    name = _text(state.get("display_name"), "Tesla")
    model = {"models": "Model S", "modelx": "Model X", "model3": "Model 3", "modely": "Model Y"}.get(str(profile.get("car_type")), profile.get("car_type"))
    details = " · ".join(str(x) for x in (model, profile.get("model_year"), profile.get("trim")) if x)
    vin = str(state.get("vin") or "")
    level = str(diagnostic.get("nivel_global") or "verde")
    checks = diagnostic.get("comprobaciones") or []
    findings = [f for f in diagnostic.get("hallazgos") or [] if f.get("nivel") in {"rojo", "ámbar"}]
    demo = (overview.get("connection") or {}).get("mode") == "demo"

    stream = io.BytesIO()
    doc = BaseDocTemplate(stream, pagesize=A4, leftMargin=18 * mm, rightMargin=18 * mm, topMargin=22 * mm, bottomMargin=18 * mm,
                          title=traduce(f"Informe de Guardián - {name}"), author="Guardián", subject=traduce("Diagnóstico a distancia"))
    doc.addPageTemplates([PageTemplate(id="Guardian", frames=[Frame(18 * mm, 18 * mm, WIDTH, A4[1] - 40 * mm, 0, 0, 0, 0, id="normal")], onPageEnd=_page)])
    P = lambda text, style="body": Paragraph(text, styles[style])
    gap = lambda n=3: Spacer(1, n * mm)

    # Only the end of the VIN: enough for a workshop to tell the car, and the PDF gets shared.
    story: list[Any] = [
        P(name, "title"),
        P(f"{_text(details, 'Vehículo Tesla')}{' · bastidor acabado en ' + escape(vin[-6:]) if len(vin) >= 6 else ''}{' · DATOS DE DEMOSTRACIÓN' if demo else ''}<br/>{_date(generated_at, True)}", "subtitle"),
        gap(5),
    ]
    foreground, background = _tone(level)
    title, copy = VERDICT.get(level, VERDICT["verde"])
    measured = [c for c in checks if c.get("estado") != "sin datos"]
    if level == "verde" and not measured:
        title, copy, (foreground, background) = "No hay datos para dar un diagnóstico", "Guardián no ha recibido ninguna medida. Eso no significa que el coche esté bien.", _tone("neutral")
    reasons = (overview.get("safe_to_drive") or {}).get("motivos") or []
    door = next((r for r in reasons if "puerta o maletero" in r), "")
    real = real_range((trends.get("efficiency") or {}).get("series") or [], charge.get("battery_level"))
    story += [
        _table([[[P(title, "verdict"), P(copy + (f" {_text(door)}" if door else "")),
                  P(f"{len(measured)} de {len(checks)} comprobaciones con datos.", "small")]]], [174],
               ("BACKGROUND", (0, 0), (-1, -1), background), ("BOX", (0, 0), (-1, -1), 0.9, foreground),
               *((side, (0, 0), (-1, -1), 11) for side in ("LEFTPADDING", "RIGHTPADDING", "TOPPADDING", "BOTTOMPADDING")), header=False),
        gap(4),
        _grid([("Batería", f"{_number(charge.get('battery_level'))} %"), ("Autonomía según tus viajes", f"{_number(real['now_km'])} km") if real.get("now_km") is not None else ("Autonomía según el coche", _current_range_km_text(state)),
               ("Kilómetros", _odometer_km_text(state)), ("Temperatura exterior", f"{_number(climate.get('outside_temp'), 1)} °C")], styles),
    ]
    if real.get("now_km") is not None:
        story += [gap(1), P(f"Con tus últimos {real['trips']} viajes de 10 km o más ({_number(real['km'])} km), el 100 % da para unos {_number(real['at_full_km'])} km. "
                            f"El coche calcula {_current_range_km_text(state)} ahora mismo porque usa un consumo de homologación.", "small")]
    if findings:
        story.append(P("Qué conviene mirar", "h1"))
        for item in findings:
            story += [KeepTogether(_finding_card(item, styles)), gap(2)]
    if checks:
        story += [P("Qué se ha comprobado", "h1"), _checks_table(checks, styles), gap(2),
                  P("«Anotado» es algo visto una vez, o que la situación explica; pasa a «Vigilar» si se repite. «Sin datos» no quiere decir que esté bien.", "small")]

    story.append(P("Batería", "h1"))
    metrics = [(label, f"{_number(latest.get(key), 1)}{unit}") for label, key, unit in
               (("Salud según Tessie", "health_percent", " %"), ("Capacidad estimada", "capacity", " kWh"), ("Capacidad de nueva", "original_capacity", " kWh"),
                ("Al 100 %, según el coche", "max_range", " km")) if latest.get(key) is not None]
    if metrics:
        story += [_grid(metrics, styles), gap(3)]
    changes = (health.get("trend") or {}).get("changes") or {}
    capacity, span = changes.get("capacity") or {}, (health.get("trend") or {}).get("span_days")
    if capacity.get("delta") is not None and span:
        story += [P(f"En {span} días la capacidad estimada ha pasado de {_number(capacity.get('first'), 1)} a {_number(capacity.get('latest'), 1)} kWh "
                    f"({_number(capacity.get('relative_percent'), 1)} %). Es un cálculo del coche que también se mueve con el frío y la calibración; "
                    "Guardián avisa si baja un 4 % o más comparando solo lecturas con la batería templada.", "body"), gap(3)]
    ranges = _daily((trends.get("range") or {}).get("series") or [], "range_at_full_km")
    story += [KeepTogether(_chart(_daily((health.get("trend") or {}).get("series") or [], "capacity"), "capacity", title="Capacidad estimada", unit=" kWh", digits=1)), gap(3),
              KeepTogether(_chart(ranges, "range_at_full_km", title="Autonomía al 100 % según el coche", unit=" km", secondary="outside_temp_c")), gap(1)]

    trips = [t for t in (trends.get("efficiency") or {}).get("series") or [] if (t.get("distance_km") or 0) >= 10 and (t.get("wh_per_km") or 0) > 0]
    story.append(P("Consumo en marcha", "h1"))
    if len(trips) >= 2:
        rate = lambda rows: sum(t["wh_per_km"] * t["distance_km"] for t in rows) / sum(t["distance_km"] for t in rows)
        recent, before = trips[-15:], trips[:-15]
        text = f"Últimos {len(recent)} viajes de 10 km o más: {_number(rate(recent))} Wh/km de media"
        text += f"; en los {len(before)} anteriores, {_number(rate(before))}." if len(before) >= 5 else "."
        story += [P(text + " El frío y la velocidad lo cambian mucho."), gap(3), KeepTogether(_chart(trips, "wh_per_km", title="Consumo por viaje", unit=" Wh/km", secondary="outside_temp_c"))]
    else:
        story.append(P("Todavía no hay viajes suficientes."))

    charging = trends.get("charging") or overview.get("charge_analysis") or {}
    sessions = [c for c in charging.get("series") or [] if (c.get("energy_added_kwh") or 0) >= 3][-8:]
    if sessions:
        rows = [[P(x, "head") for x in ("Carga", "Tipo", "Batería", "Energía", "Potencia media", "Rendimiento")]]
        for c in reversed(sessions):
            rows.append([P(x, "cell") for x in (
                _date(c.get("started_at"), True), "Supercharger" if c.get("is_supercharger") else "Otro punto", f"{_number(c.get('start_soc'))} a {_number(c.get('end_soc'))} %",
                f"{_number(c.get('energy_added_kwh'), 1)} kWh", f"{_number(c.get('average_input_kw'))} kW",
                f"{_number(c.get('transfer_efficiency_percent'))} %{' (bajo)' if c.get('outlier') else ''}")])
        story += [P("Últimas cargas", "h1"), _table(rows, [38, 30, 28, 24, 28, 26])]

    standby = trends.get("standby") or overview.get("standby") or {}
    nights = [n for n in standby.get("series") or [] if n.get("comparable")][-6:]
    if nights:
        rows = [[P(x, "head") for x in ("Aparcado desde", "Duración", "Batería perdida", "Equivale al día")]]
        for n in reversed(nights):
            rows.append([P(x, "cell") for x in (_date(n.get("started_at"), True), f"{_number(n.get('duration_hours'), 1)} h", f"{_number(n.get('battery_drop_percent'), 1)} %",
                                                f"{_number(n.get('drop_percent_per_day'), 1)} %{' (alto)' if n.get('outlier') else ''}")])
        story += [P("Consumo aparcado", "h1"), P("Solo paradas de seis horas o más, sin climatización ni modo centinela. En paradas cortas el cálculo por día no significa nada."), gap(2),
                  _table(rows, [50, 36, 44, 44])]

    technical = [g for g in groups if not g.get("driver_notice") and (g.get("days_since_last") is not None and g["days_since_last"] <= 365)]
    technical.sort(key=lambda g: (bool((g.get("resolution") or {}).get("confirmed")), g["days_since_last"]))
    story.append(P("Avisos del coche en el último año", "h1"))
    if technical:
        rows = [[P(x, "head") for x in ("Aviso", "Última vez", "Veces", "Situación")]]
        for g in technical[:14]:
            resolution = g.get("resolution") or {}
            status = "Marcado como resuelto" if resolution.get("confirmed") else "<b>Ha vuelto a salir</b>" if resolution.get("reappeared") else "Sin atender"
            rows.append([P(f"{_alert_name(g)}<br/><font color='#63746B' size='7'>{_text(g.get('code'))}</font>", "cell"), P(f"{_date(g.get('last_seen'))}<br/><font color='#63746B' size='7'>{_ago(g.get('days_since_last'))}</font>", "cell"),
                         P(str(g.get("occurrences", 0)), "cell"), P(status, "cell")])
        story.append(_table(rows, [88, 32, 16, 38]))
        if len(technical) > 14:
            story += [gap(1), P(f"Y {len(technical) - 14} avisos más, en la página de Guardián.", "small")]
    else:
        story.append(P("Ningún aviso técnico en el último año." if alerts.get("records") else "No hay historial de avisos disponible."))
    notices = [g for g in groups if g.get("driver_notice") and g.get("last_30_days")]
    if notices:
        story += [gap(2), P(f"Además hubo {sum(g['last_30_days'] for g in notices)} avisos normales al conductor en 30 días (puertas, cinturones, pisar el freno para cambiar de marcha). No son averías y no cuentan.")]
    past = _episodes(groups)
    if past:
        story += [KeepTogether([P("Averías serias del pasado", "h1"), P("Avisos con más de tres meses en los que el coche pidió taller o parar. No indican una avería actual; sirven de antecedente para el taller."), gap(2),
                                _table([[P(x, "head") for x in ("Última vez", "Sistema", "Avisos distintos")]] + [[P(when, "cell"), P(_text(label), "cell"), P(str(n), "cell")] for when, label, n in past[:8]], [54, 86, 34])])]
    story += [KeepTogether([P("Cómo se hace este informe", "h1"),
              P("Lo monta un programa con reglas fijas; no lo escribe una inteligencia artificial. Los datos vienen de Tessie, de los avisos del propio coche y, si hay lector OBD, "
                "de la tensión de cada celda. Cada medida se compara con lo que este coche ha dado antes en la misma situación. No puede ver el desgaste de frenos y neumáticos, "
                "holguras, fugas ni ruidos, y no certifica que el coche sea seguro.")])]
    doc.build(story)
    return stream.getvalue()
