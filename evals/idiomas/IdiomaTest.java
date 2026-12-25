package ai.flow.common;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Que nadie se quede sin entender un aviso. Saca del código los textos que ve quien conduce, los rellena como en marcha y
 * comprueba que cada uno sale traducido.
 *   javac -d /tmp/i common/java/ai.flow.common/Idioma.java evals/idiomas/IdiomaTest.java && java -cp /tmp/i ai.flow.common.IdiomaTest
 */
public class IdiomaTest {
    static int mal = 0, bien = 0;
    static void mira(String s) {
        if (s.endsWith(" ") && !s.startsWith(" ") || s.startsWith("Disengage")) return;   // trozos sueltos y opciones apagadas
        for (String idioma : new String[]{"en"}) {
            String r = Idioma.traducir(s, idioma);
            boolean igualVale = s.equals("Crucero") || s.matches("[A-Z0-9 .%:()/°+,\\-\\n]*");
            if ((r.equals(s) && !igualVale) || r.contains("{}") || Pattern.compile("[¿¡ñ]|\\b(hacia|conduce|coche|móvil|movil|volante demasiado|del|está)\\b").matcher(r).find()) { mal++; System.out.println("MAL " + idioma + ": «" + s + "» -> «" + r + "»"); }
            else bien++;
        }
    }
    static String lee(String f) throws Exception { return new String(Files.readAllBytes(Paths.get(f)), StandardCharsets.UTF_8); }
    static String rellena(String s) { return s.replace("\\u00b7", "·").replace("\\u2713", "✓").replace("\\u00b0", "°").replaceAll("%[+.0-9]*f", "12").replaceAll("%[ds]", "3").replace("%%", "%").replace("\\n", "\n"); }
    static void literales(String trozo, String re) {
        Matcher m = Pattern.compile(re).matcher(trozo);
        while (m.find()) for (int g = 1; g <= m.groupCount(); g++) if (m.group(g) != null && m.group(g).matches("(?s).*[a-záéíóúñA-Z]{3}.*")) mira(rellena(m.group(g)));
    }
    static String entre(String t, String a, String b) { int i = t.indexOf(a), j = t.indexOf(b, i + 1); if (i < 0 || j < 0) throw new IllegalStateException("no encuentro " + a); return t.substring(i, j); }

    public static void main(String[] x) throws Exception {
        String N = "common/java/ai.flow.common/", U = "selfdrive/ui/java/ai.flow.app/", L = "\"((?:[^\"\\\\]|\\\\.)*)\"";
        // filas completas y con los mismos huecos
        Set<String> vistas = new HashSet<>();
        for (String[] f : Idioma.TABLA) {
            if (f.length != 2 || !vistas.add(f[0])) { mal++; System.out.println("MAL fila " + f[0]); }
            for (String s : f) if (s.isEmpty() || s.split("\\{\\}", -1).length != f[0].split("\\{\\}", -1).length) { mal++; System.out.println("MAL huecos " + s); }
        }
        String loop = lee(N + "nap/NapLoop.java");
        String causa = entre(loop, "String[] causa(NapControl c) {", "String[] alertFor(");
        literales(causa, "new String\\[\\]\\{" + L + ",");                                       // la segunda es el nombre de la frase hablada
        String avisos = entre(loop, "String[] alertFor(", "        return null;");
        literales(avisos, L);
        Matcher r = Pattern.compile("rechazo\\(now, " + L + ", " + L).matcher(loop); while (r.find()) { mira(r.group(1)); mira(rellena(r.group(2))); }
        String ctl = lee(N + "nap/NapControl.java"); for (Matcher m = Pattern.compile("(?s)ccAvisar\\(([^;]*);").matcher(ctl); m.find(); ) literales(m.group(1), L);
        for (String s : new String[]{"CRUCERO", "CRUCERO solo mira"}) for (String q : new String[]{"sin cámara", "marca tu velocidad", "88", "FRENA TÚ · 70 de 88"}) mira(s + " · " + q);
        String cru = entre(lee(N + "nap/NapCrucero.java"), "public String texto()", "public String nombre()"); literales(cru, "\"(CRUCERO[^\"]*de[^\"]*|CRUCERO[^\"]*\\([^\"]*)\"");
        literales(entre(lee(N + "nap/NapArming.java"), "static", "\n}"), "return " + L + ";"); mira("No conduce: EPAS sin parche verificado");
        literales(lee(N + "CameraBlockage.java"), "new String\\[\\]\\{" + L + ", " + L); literales(lee(N + "PauseStatusText.java"), "return " + L); literales(lee(N + "AppControl.java"), "return " + L);
        literales(entre(lee("selfdrive/modeld/java/ai.flow.modeld/JavaCalibrator.java"), "if (status == 2) { motivo", "NapLoop.calibracion("), "motivo = " + L + ";"); mira("Calibrando la cámara 42 %: conduce recto a más de 25 km/h");
        literales(lee(N + "PreflightChecks.java"), "detail=" + L + ";"); literales(lee(N + "PreflightChecks.java"), "new View\\(\"\\w+\"," + L);
        // la pantalla: todo lo que se dibuja con un texto fijo
        String on = lee(U + "OnRoadScreen.java"); literales(on, "drawFit\\(" + L); literales(on, "(?:calText|aim|mountText) = " + L + ";"); literales(on, "Idioma\\.t\\(" + L);
        String se = lee(U + "SettingsScreen.java"); literales(se, "currentSettingTable, ?\"([^\"]*[a-z] [a-z(+][^\"]*)\""); literales(se, "getPaddedButton\\(\"([^\"]*(?:app|ABRIR|BORRAR|CALIBRAR|Opciones)[^\"]*)\"");
        for (String s : new String[]{"Calibracion no valida: el movil mira demasiado hacia la derecha\nEn parado, empuja el lado izquierdo del movil 12 mm hacia el cristal",
                "Calibracion no valida: el movil mira demasiado hacia abajo\nEn parado, inclina la parte de arriba 5 mm hacia el cristal", "Bien colocado, pero justo en el limite: si puedes, empuja el lado derecho 3 mm hacia el cristal",
                "Al reves: llevas 2.0° hacia la derecha. Gira el movil hacia la izquierda", "Te has pasado: llevas 5.0° y basta con 3.0°. Vuelve un poco hacia la derecha", "Giro hecho: 3.1° hacia la izquierda ✓  Se comprobara al conducir",
                "Gira el movil hacia la izquierda: llevas 1.0° de 3.0°", "Nivel: lado izquierdo 1.4° mas alto", "Nivel: recto ✓", "Calibrando 42 % · conduce recto a mas de 25 km/h", "SOMBRA\nESPERA", "CALIB\nNO VALIDA", "Modelo\nreinicia",
                "[ SOMBRA: ESPERA ]  toca para cambiar", "SOMBRA · grabando\nCRUCERO · siguiendo a 70 de 88", " cambio pendiente: reinicia app ", "1. Estado del teléfono y opciones · En curso", "Prueba 2 guardada. Pulsa Continuar para la siguiente."}) mira(s);
        // y lo que no hay que tocar
        for (String s : new String[]{"", "  ", "19.8 fps | 41 ms", "TEMP\nGOOD", "CAN\nOK"}) if (!Idioma.traducir(s, "en").equals(s)) { mal++; System.out.println("MAL toca " + s); }
        if (!Idioma.traducir("TOMA EL CONTROL", "es").equals("TOMA EL CONTROL") || !Idioma.elegir("ca").equals("es") || !Idioma.elegir("fr").equals("en") || !Idioma.elegir("it").equals("en")) { mal++; System.out.println("MAL elegir"); }
        // los títulos largos echan los interruptores de la pantalla de Opciones
        for (String[] f : Idioma.TABLA) if (se.contains("\"" + f[0] + "\"") && se.contains("Table, \"" + f[0])) for (String s : f) if (s.length() > 36) { mal++; System.out.println("MAL largo " + s); }
        System.out.println(bien + " bien, " + mal + " mal"); System.exit(mal == 0 ? 0 : 1);
    }
}
