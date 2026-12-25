import ai.flow.common.nap.NapCrucero;
import java.util.Locale;

/** 2.18: nos acercamos a un camión con el NapCrucero de verdad. Coche: la velocidad sigue a la fijada (bajar hasta la
 *  retención medida, 0,5 m/s² a 90+; subir 0,5 m/s²). Toques ±1 km/h: normal 1/s los 10 primeros y luego 2/s; rápido 2/s
 *  desde el primero. Mide dónde empieza a bajar, la distancia mínima, el tiempo con «frena tú» y la velocidad al llegar.
 *  Uso: SimCamion [v_nosotros v_camion distancia_inicial] */
public class SimCamion {
    static final double VISTA = Double.parseDouble(System.getProperty("vista", "100"));
    /** Deceleración del coche con la fijada por debajo (m/s²) por velocidad: medida en decel.txt. */
    static double ret(double kph) { return kph < 70 ? RET[0] : kph < 90 ? RET[1] : kph < 110 ? RET[2] : RET[3]; }
    static double[] RET = {0.5, 0.5, 0.5, 0.5};   // decel.txt (CAN): 0,35–0,65 m/s² a cualquier velocidad con la fijada por debajo
    public static void main(String[] a) {
        if (a.length > 0 && a[0].equals("test")) {   // prueba automática: el rápido deja más hueco y no pide frenar
            // Con lo medido (cámara ~100 m, coche 0,5 m/s²): hasta ~25 km/h de diferencia el rápido llega al hueco sin
            // «frena tú»; 120→90 llega sin chocar ni avisar (29 m); más diferencia es física: frena el conductor.
            double[][] c = {{110, 85, 250}, {100, 80, 150}, {90, 80, 100}};
            boolean ok = true;
            for (double[] x : c) { double[] n = correr(false, x[0], x[1], x[2], false), r = correr(true, x[0], x[1], x[2], false);
                ok &= r[0] >= n[0] && r[0] >= 40 && r[1] == 0; }
            { double[] n = correr(false, 120, 90, 120, false), r = correr(true, 120, 90, 120, false); ok &= r[0] > n[0] && r[0] >= 20 && r[1] == 0; }
            NapCrucero.rapido(false);
            System.out.println(ok ? "SimCamion OK" : "SimCamion FALLA"); if (!ok) System.exit(1); return;
        }
        double v0 = a.length > 0 ? Double.parseDouble(a[0]) : 110, vc = a.length > 1 ? Double.parseDouble(a[1]) : 85, x0 = a.length > 2 ? Double.parseDouble(a[2]) : 250;
        for (boolean rap : new boolean[]{false, true}) correr(rap, v0, vc, x0, true);
        NapCrucero.rapido(false);
    }

    /** {distancia mínima, segundos con «frena tú»} */
    static double[] correr(boolean rap, double v0, double vc, double x0, boolean ver) {
        {
            NapCrucero.rapido(rap);
            NapCrucero k = new NapCrucero(); k.activar(true);
            double v = v0 / 3.6, set = v0, x = x0, dt = 0.01, primero = -1, xmin = 1e9, frena = 0, ultimo = -9; int toques = 0;
            long ns = 0;
            for (int i = 0; i < 9000; i++) {
                ns += 10_000_000L; double t = i * dt;
                if (i % 5 == 0 && x <= VISTA) k.lead(ns, 0.95, x, vc / 3.6, v);   // La cámara ve hasta ~100 m (crucero.csv)
                k.tick(ns, true, set, v, 0, true);
                int tq = k.toque(set);
                double cada = (toques >= 10 || (rap && tq < 0)) && k.falta(set) >= 3 ? 0.5 : 1.0;
                if (tq != 0 && t - ultimo >= cada) { set += tq; toques++; ultimo = t; if (primero < 0) primero = x; }
                double obj = set / 3.6, kph = v * 3.6;
                double ret = ret(kph);
                v = v > obj ? Math.max(obj, v - ret * dt) : Math.min(obj, v + 0.5 * dt);
                x += (vc / 3.6 - v) * dt;
                xmin = Math.min(xmin, x);
                if (k.estado == NapCrucero.FRENA) frena += dt;
            }
            if (ver) System.out.printf(Locale.ROOT, "%-7s %3.0f→%2.0f km/h desde %3.0f m: empieza a bajar a %5.1f m, distancia mínima %5.1f m (hueco pedido %4.1f m), «frena tú» %4.1f s, al final %5.1f km/h, %d toques%n",
                    rap ? "rápido" : "normal", v0, vc, x0, primero, xmin, 4 + 2 * vc / 3.6, frena, v * 3.6, toques);
            return new double[]{xmin, frena};
        }
    }
}
