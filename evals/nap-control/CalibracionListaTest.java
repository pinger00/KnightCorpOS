import ai.flow.modeld.JavaCalibrator;
import ai.flow.common.nap.NapLoop;
import java.io.File;
import java.nio.file.Files;

/** NAP no engancha hasta que la calibración de la cámara de esta sesión confirma el montaje. */
public class CalibracionListaTest {
    static int fallos;
    static void ok(boolean c, String que) { System.out.println((c ? "ok  " : "MAL ") + que); if (!c) fallos++; }
    static File guardada(double yawDeg) throws Exception {
        File f = File.createTempFile("cal", ".txt");
        StringBuilder sb = new StringBuilder("50 0\n");
        for (int i = 0; i < 50; i++) sb.append("0 0 ").append(Math.toRadians(yawDeg)).append('\n');
        Files.write(f.toPath(), sb.toString().getBytes());
        return f;
    }
    /** Imágenes rectas a 54 km/h vistas con el montaje girado yawDeg respecto a la calibración que se aplica. */
    static int conducir(JavaCalibrator c, double yawDeg, int max) {
        for (int i = 1; i <= max; i++) {
            float v = 15f;
            c.update(new float[]{v, (float) (v * Math.tan(Math.toRadians(yawDeg))), 0}, new float[]{0, 0, 0}, new float[]{0.01f, 0.01f, 0.01f}, v);
            if (NapLoop.calibracionMotivo() == null) return i;
        }
        return -1;
    }
    public static void main(String[] a) throws Exception {
        JavaCalibrator c = JavaCalibrator.load(guardada(0.3).getPath());
        ok(NapLoop.calibracionMotivo() != null && NapLoop.calibracionMotivo().startsWith("Calibrando"), "al abrir la app: calibrando, NAP no engancha (" + NapLoop.calibracionMotivo() + ")");
        int n = conducir(c, 0.0, 2000);
        ok(n == 100, "mismo montaje: lista con el primer bloque (" + n + " imágenes)");

        c = JavaCalibrator.load(guardada(0.3).getPath());
        n = conducir(c, 1.5, 2000);
        ok(n > 100, "montaje girado 1,5°: no basta el primer bloque (" + n + " imágenes)");
        ok(n > 0 && n <= 500, "montaje girado 1,5°: lista con la calibración completa nueva (" + n + ")");

        c = JavaCalibrator.load(new File("/nonexistent/cal.txt").getPath());
        n = conducir(c, 0.0, 2000);
        ok(n == 500, "sin calibración guardada: hacen falta 5 bloques (" + n + ")");

        c = JavaCalibrator.load(guardada(0.3).getPath());
        n = conducir(c, 9.0, 1500);
        ok(n == -1 && NapLoop.calibracionMotivo() != null && NapLoop.calibracionMotivo().startsWith("Cámara mal"), "girado 9°: no válida, nunca engancha (" + NapLoop.calibracionMotivo() + ")");
        System.out.println(fallos == 0 ? "CalibracionListaTest OK" : "CalibracionListaTest FALLA");
        if (fallos > 0) System.exit(1);
    }
}
