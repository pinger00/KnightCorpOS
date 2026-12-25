import ai.flow.common.nap.NapDesire;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** NapDesire (Java) = DesireHelper + pulso de deseo de NAP (Python sin tocar), paso a paso a 20 Hz sobre secuencias
 *  aleatorias de control-app/referencia/desire_ref.py: estado, dirección, deseo, lane_change_ll_prob y las 25x8
 *  casillas de desire_pulse que recibe la política. Uso: NapDesireTest <desire.csv> [...] */
public final class NapDesireTest {
    public static void main(String[] a) throws Exception {
        for (String f : a) {
            List<String> l = Files.readAllLines(Paths.get(f));
            NapDesire d = new NapDesire();
            float[] buf = new float[25 * 8];
            int changes = 0, pulses = 0;
            for (int i = 0; i < l.size(); i++) {
                String[] c = l.get(i).split(",");
                long t = i * 50_000_000L;
                int prevDesire = Integer.parseInt(c[7]);
                if (prevDesire != d.desire) throw new AssertionError(f + " paso " + i + ": deseo previo " + d.desire + " (NAP " + prevDesire + ")");
                d.push(d.desire, t);
                d.fill(buf, t);
                StringBuilder sb = new StringBuilder();
                for (float x : buf) sb.append(x > 0 ? '1' : '0');
                if (!sb.toString().equals(c[12])) throw new AssertionError(f + " paso " + i + ": desire_pulse distinto\n  NAP:  " + c[12] + "\n  Java: " + sb);
                for (float x : buf) if (x > 0) { pulses++; break; }
                d.update(c[0].equals("1"), c[1].equals("1"), c[2].equals("1"), Double.parseDouble(c[3]), Double.parseDouble(c[4]),
                        false, false, c[5].equals("1"), Double.parseDouble(c[6]), 0.05);
                int st = Integer.parseInt(c[8]), dir = Integer.parseInt(c[9]), des = Integer.parseInt(c[10]);
                double ll = Double.parseDouble(c[11]);
                if (st != d.laneChangeState || dir != d.laneChangeDirection || des != d.desire || ll != d.laneChangeLlProb)
                    throw new AssertionError(f + " paso " + i + ": Java estado " + d.laneChangeState + " dir " + d.laneChangeDirection + " deseo " + d.desire
                            + " ll " + d.laneChangeLlProb + " / NAP " + st + " " + dir + " " + des + " " + ll);
                if (des != prevDesire) changes++;
            }
            System.out.printf("ok  %s: %d pasos idénticos a NAP (%d cambios de deseo, %d pasos con pulso)%n", Paths.get(f).getFileName(), l.size(), changes, pulses);
        }
        // softmax: probabilidad de cambio
        float[] p = new float[1000];
        for (int i = 0; i < 8; i++) p[990 + i] = i;
        double e = 0, s = 0; for (int i = 0; i < 8; i++) { s += Math.exp(i); } e = (Math.exp(3) + Math.exp(4)) / s;
        if (Math.abs(NapDesire.laneChangeProb(p, 990) - e) > 1e-12) throw new AssertionError("softmax");
        System.out.println("ok  laneChangeProb (softmax de desire_state)");
    }
}
