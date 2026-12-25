import ai.flow.common.nap.VolanteRecto;
import java.nio.file.*;
import java.util.*;

/** «PREX, calibra»: VolanteRecto con viajes grabados (volante por CAN de paramsd.csv y fijos GPS de salidas.jsonl,
 * volante-recto/generar.py) da el volante para ir recto que sale en el PC con el rumbo GPS (cero_gps.py), sin
 * giróscopo, aunque el giro del móvil tenga sesgo (−0,5 °/s en uno de ellos). */
public class VolanteRectoTest {
    static int fallos;
    static void ok(boolean c, String que) { System.out.println((c ? "ok  " : "MAL ") + que); if (!c) fallos++; }
    static VolanteRecto viaje(String f) throws Exception {
        VolanteRecto r = new VolanteRecto();
        for (String l : Files.readAllLines(Paths.get(f))) {
            String[] c = l.split(",");
            double t = Long.parseLong(c[1]) / 1000.0;
            if (c[0].equals("F")) r.fijo(t, Double.parseDouble(c[2]), Double.parseDouble(c[3]), Double.parseDouble(c[4]));
            else r.volante(t, Double.parseDouble(c[2]), Double.parseDouble(c[3]));
        }
        return r;
    }
    public static void main(String[] a) throws Exception {
        String dir = a.length > 0 ? a[0] : "evals/nap-control/volante-recto/";
        Object[][] casos = {{"viaje-1", -0.29, -0.37}, {"viaje-2", 0.06, -1.22}, {"viaje-3", 0.38, 1.53}, {"viaje-4", -0.23, 0.0}};
        for (Object[] c : casos) {
            VolanteRecto r = viaje(dir + c[0] + ".csv");
            double esperado = (Double) c[1];
            ok(r.listo() && Math.abs(r.desvioDeg() - esperado) < 0.12, String.format(Locale.ROOT,
                    "%s: volante recto %+.2f° ±%.2f (PC con GPS %+.2f°; paramsd aplicó %+.2f°), %d ventanas, pendiente %.0f",
                    c[0], r.desvioDeg(), r.errorTipicoDeg(), esperado, (Double) c[2], r.ventanas(), r.pendiente()));
        }
        // Sin rectas rápidas no da nada, y pasado el plazo se rinde.
        VolanteRecto lento = new VolanteRecto();
        for (int i = 0; i < 3000; i++) { lento.volante(i, 0.3, 8); lento.fijo(i + 0.5, 90, 4, 8); }
        ok(!lento.listo() && lento.agotado(3000), "a 29 km/h no mide y a los 40 min se rinde");
        // Un volante sintético: recto con +0,40° y curvas suaves a b = −2256: lo encuentra.
        VolanteRecto s = new VolanteRecto(); Random rnd = new Random(1); double rumbo = 0;
        for (int i = 0; i < 1500; i++) {
            double k = (rnd.nextDouble() - 0.5) * 0.003, v = 22;
            for (int j = 0; j < 10; j++) s.volante(i + j / 10.0, 0.40 - 2256 * k + rnd.nextGaussian() * 0.3, v);
            rumbo += Math.toDegrees(k * v); s.fijo(i + 1, rumbo, 3, v);   // el rumbo del fijo ya lleva lo girado en ese segundo
        }
        ok(s.listo() && Math.abs(s.desvioDeg() - 0.40) < 0.05, String.format(Locale.ROOT, "sintético +0,40°: %+.3f°", s.desvioDeg()));
        if (fallos > 0) { System.out.println(fallos + " fallos"); System.exit(1); }
    }
}
