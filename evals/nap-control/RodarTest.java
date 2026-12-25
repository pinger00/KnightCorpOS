import ai.flow.common.PhoneImu;
import ai.flow.modeld.JavaCalibrator;
import ai.flow.modeld.RodarGravedad;
import java.io.File;
import java.nio.file.Files;

/** El rodar del móvil por la gravedad corrige el rodar de calibración publicado. */
public class RodarTest {
    static int fallos;
    static void ok(boolean c, String que) { System.out.println((c ? "ok  " : "MAL ") + que); if (!c) fallos++; }
    static final double BASE = 0.00495;   // el rodar de la calibración del P30 (0,28°)
    static File guardada() throws Exception {
        File f = File.createTempFile("cal", ".txt");
        StringBuilder sb = new StringBuilder("50 0\n");
        for (int i = 0; i < 50; i++) sb.append(BASE).append(" -0.005 -0.02\n");
        Files.write(f.toPath(), sb.toString().getBytes());
        return f;
    }
    static void gravedad(double rodarDeg) {
        double r = Math.toRadians(rodarDeg);
        PhoneImu.gravity((float) (9.72 * Math.cos(r)), (float) (9.72 * Math.sin(r)), -1.18f, System.nanoTime());
    }
    static void recto(JavaCalibrator c, double rodarDeg, int n, float v) {
        for (int i = 0; i < n; i++) {
            gravedad(rodarDeg);
            c.update(new float[]{v, 0, 0}, new float[]{0, 0, 0}, new float[]{0.01f, 0.01f, 0.01f}, v);
        }
    }
    static double rollDeg(JavaCalibrator c) { return Math.toDegrees(c.estimate().copyRpy()[0]); }
    public static void main(String[] a) throws Exception {
        ok(Math.abs(RodarGravedad.rodarDeg(9.72f, 0.47f, -1.18f) - 2.77) < 0.02, "gravedad de un viaje real: +2,77° (" + RodarGravedad.rodarDeg(9.72f, 0.47f, -1.18f) + ")");
        ok(Math.abs(RodarGravedad.rodarDeg(-9.72f, -0.47f, -1.18f) - 2.77) < 0.02, "móvil apaisado al revés: mismo rodar");
        ok(Double.isNaN(RodarGravedad.rodarDeg(0.3f, 9.7f, 1f)), "en vertical: no se usa");
        ok(Double.isNaN(RodarGravedad.rodarDeg(12f, 0.5f, 0f)), "aceleración rara (|g| 12): no se usa");

        JavaCalibrator c = JavaCalibrator.load(guardada().getPath());
        double base = rollDeg(c);
        recto(c, 4.5, 50, 9f); recto(c, 4.5, 119, 15f);
        ok(!RodarGravedad.activo() && Math.abs(rollDeg(c) - base) < 0.06, "apagado: el rodar publicado no cambia (" + rollDeg(c) + "°)");
        double yawOff = c.estimate().copyRpy()[2], pitchOff = c.estimate().copyRpy()[1];

        c = JavaCalibrator.load(guardada().getPath());
        RodarGravedad.activar(true);
        recto(c, 4.5, 50, 9f);
        ok(Math.abs(rollDeg(c) - base) < 0.06, "a 32 km/h no mide: sin corrección");
        recto(c, 4.5, 99, 15f);
        ok(Math.abs(rollDeg(c) - base) < 0.06, "menos de 10 s de recta: sin corrección todavía");
        int v0 = c.version();
        recto(c, 4.5, 20, 15f);
        double esperado = base - (4.5 - RodarGravedad.REF_DEG);
        ok(Math.abs(rollDeg(c) - esperado) < 0.06, String.format("encendido, móvil a +4,5°: rodar publicado %.2f° (esperado %.2f°)", rollDeg(c), esperado));
        ok(c.version() > v0, "la versión sube para volver a enderezar la imagen");
        double[] r = c.estimate().copyRpy();
        ok(Math.abs(r[2] - yawOff) < 1e-4 && Math.abs(r[1] - pitchOff) < 1e-4, "giro y cabeceo, iguales que sin corrección");
        // en curva no mide: 200 imágenes girando con el móvil a +10° (centrífuga) no mueven la media
        for (int i = 0; i < 200; i++) { gravedad(10); c.update(new float[]{15, 0, 0}, new float[]{0, 0, 0.2f}, new float[]{0.01f, 0.01f, 0.01f}, 15f); }
        recto(c, 4.5, 1, 15f);
        ok(Math.abs(rollDeg(c) - esperado) < 0.06, "las curvas no cuentan (" + rollDeg(c) + "°)");
        // el móvil se recoloca a −0,3°: va siguiendo, sin saltos de más de un paso por imagen
        double antes = rollDeg(c), maxPaso = 0;
        for (int i = 0; i < 1500; i++) { recto(c, -0.3, 1, 15f); maxPaso = Math.max(maxPaso, Math.abs(rollDeg(c) - antes)); antes = rollDeg(c); }
        double esperado2 = base - (-0.3 - RodarGravedad.REF_DEG);
        // 0,1°: lo publicado solo cambia a pasos de ≥ 0,05° y la media guarda un resto (e^−5) del montaje anterior
        ok(Math.abs(rollDeg(c) - esperado2) < 0.1, String.format("recolocado a −0,3° (2,5 min de recta): %.2f° (esperado %.2f°)", rollDeg(c), esperado2));
        ok(maxPaso < 0.1, String.format("cambio suave: paso máximo %.3f° por imagen", maxPaso));
        recto(c, 15, 3000, 15f);
        ok(Math.abs(rollDeg(c) - (base - RodarGravedad.MAX_CORR_DEG)) < 0.06, "tope de 6° de corrección (" + rollDeg(c) + "°)");
        RodarGravedad.activar(false);
        recto(c, 15, 1, 15f);
        ok(Math.abs(rollDeg(c) - base) < 0.06, "apagado desde Opciones: vuelve al rodar de antes (" + rollDeg(c) + "°)");
        if (fallos > 0) { System.out.println(fallos + " fallos"); System.exit(1); }
    }
}
