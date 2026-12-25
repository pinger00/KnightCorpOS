import ai.flow.common.nap.NapParams;

import java.io.BufferedReader;
import java.io.FileReader;

/** NapParams (Java) = NAP's paramsd VehicleParamsLearner (Python, untouched), message by message trip
 *  (control-app/paramsd/referencia.py writes the inputs and the oracle's liveParameters + filter state). */
public class NapParamsTest {
    public static void main(String[] a) throws Exception {
        NapParams p = new NapParams(13.3, 13.3, 1.0, 0.0);
        int n = 0, bad = 0; double worst = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(a[0]))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] f = l.split(",");
                if (f[0].equals("C")) { p.carState(Double.parseDouble(f[1]), Float.parseFloat(f[2]), Float.parseFloat(f[3])); continue; }
                double t = Double.parseDouble(f[1]);
                p.livePose(t, Double.parseDouble(f[2]), Double.parseDouble(f[3]), true, Double.parseDouble(f[4]), Double.parseDouble(f[5]), true, true);
                p.publish();
                n++;
                double[] want = {Double.parseDouble(f[6]), Double.parseDouble(f[7]), Double.parseDouble(f[8]), Double.parseDouble(f[9]), Double.parseDouble(f[10])};
                double[] got = {p.steerRatio, p.stiffnessFactor, p.angleOffsetDeg, p.angleOffsetAverageDeg, p.rollRad};
                boolean ok = p.valid == f[11].equals("1") && p.sensorValid == f[12].equals("1");
                for (int i = 0; i < 5; i++) {
                    double e = Math.abs(got[i] - want[i]) / Math.max(1e-6, Math.abs(want[i]));
                    worst = Math.max(worst, e);
                    if (e > 1e-5) ok = false;
                }
                if (!ok && bad++ < 5)
                    System.out.printf("MAL t=%.3f java sr %.6f sf %.6f off %.6f avg %.6f roll %.6f v%b s%b | NAP %s %s %s %s %s v%s s%s%n", t,
                            got[0], got[1], got[2], got[3], got[4], p.valid, p.sensorValid, f[6], f[7], f[8], f[9], f[10], f[11], f[12]);
            }
        }
        System.out.printf("%s  paramsd: %d liveParameters, %d distintos, peor error relativo %.2e%n", bad == 0 ? "ok" : "FALLO", n, bad, worst);
        if (bad > 0) System.exit(1);
    }
}
