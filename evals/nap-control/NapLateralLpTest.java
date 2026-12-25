import ai.flow.common.NapLateral;
import java.io.BufferedReader;
import java.io.FileReader;

/** NapLateral.controlsTick con liveParameters (relación, rigidez, offset, roll) = controlsd + latcontrol_angle de NAP
 *  (control-app/paramsd/lateral_lp_ref.py). */
public class NapLateralLpTest {
    public static void main(String[] a) throws Exception {
        NapLateral lat = new NapLateral(13.3);
        int n = 0, bad = 0; double worst = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(a[0]))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] f = l.split(",");
                lat.setLiveParameters(Double.parseDouble(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]));
                lat.setDesired(Double.parseDouble(f[4]));
                double got = lat.controlsTick(f[7].equals("1"), Float.parseFloat(f[5]), Float.parseFloat(f[6]));
                double want = Double.parseDouble(f[8]);
                double e = Math.abs(got - want); worst = Math.max(worst, e); n++;
                if (e > 1e-4 && bad++ < 5) System.out.println("MAL línea " + n + ": java " + got + " NAP " + want);
            }
        }
        System.out.printf("%s  controlsd con liveParameters: %d ciclos, %d distintos, peor diferencia %.2e°%n", bad == 0 ? "ok" : "FALLO", n, bad, worst);
        if (bad > 0) System.exit(1);
    }
}
