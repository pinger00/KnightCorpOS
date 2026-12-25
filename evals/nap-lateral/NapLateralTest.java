import ai.flow.common.NapLateral;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** NapLateral against NAP's Python on a recorded trip (golden.py). Exact doubles are expected; the tolerance only
 *  absorbs last-bit differences between numpy and java.lang.Math. */
public final class NapLateralTest {
    public static void main(String[] a) throws Exception {
        List<String> rows = Files.readAllLines(Paths.get(a[0]));
        NapLateral n15 = new NapLateral(15.0), n133 = new NapLateral(13.3);
        double worstC = 0, worstA = 0; int exact = 0;
        float[] means = new float[33 * 15];
        for (String row : rows) {
            String[] s = row.split(" ");
            if (s[0].equals("1")) { n15.reset(); n133.reset(); }
            double v = Double.parseDouble(s[1]); int steps = Integer.parseInt(s[2]);
            means[14] = (float) Double.parseDouble(s[3]);
            for (int i = 0; i < 33; i++) means[i * 15 + 11] = (float) Double.parseDouble(s[4 + i]);
            n15.hold(v, steps - 1); n133.hold(v, steps - 1);
            double d = n15.plan(means, 0, v); n133.plan(means, 0, v);
            double a15 = n15.step(v, 1), a133 = n133.step(v, 1);
            double ed = Double.parseDouble(s[37]), e15 = Double.parseDouble(s[38]), e133 = Double.parseDouble(s[39]),
                   ec = Double.parseDouble(s[40]);
            worstC = Math.max(worstC, Math.max(Math.abs(d - ed), Math.abs(n15.curvature() - ec)));
            worstA = Math.max(worstA, Math.max(Math.abs(a15 - e15), Math.abs(a133 - e133)));
            if (d == ed && a15 == e15 && a133 == e133 && n15.curvature() == ec) exact++;
        }
        System.out.printf("%d planes; idénticos bit a bit %d; peor curvatura %.3g 1/m; peor ángulo %.3g°%n",
                rows.size(), exact, worstC, worstA);
        if (worstC > 1e-12 || worstA > 1e-9) throw new AssertionError("NapLateral difiere de NAP");
    }
}
