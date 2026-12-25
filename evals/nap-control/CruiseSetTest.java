import ai.flow.common.nap.NapControl;
import java.io.*;

/** cruiseSetKph = velocidad fijada que enseña el coche. Tramas 0x368 del viaje (97 km/h, y 98 tras un toque arriba). */
public final class CruiseSetTest {
    public static void main(String[] a) throws Exception {
        NapControl c = new NapControl();
        BufferedReader r = new BufferedReader(new FileReader(a[0]));
        int n = 0; String l;
        while ((l = r.readLine()) != null) {
            String[] p = l.split(",");
            byte[] d = new byte[p[0].length() / 2];
            for (int i = 0; i < d.length; i++) d[i] = (byte) Integer.parseInt(p[0].substring(2 * i, 2 * i + 2), 16);
            c.step(10_000_000L * (n + 1), new int[]{0x368}, new byte[][]{d}, new int[]{0}, 1, 10L * (n + 1), 0);
            if (Math.abs(c.cruiseSetKph - Double.parseDouble(p[1])) > 0.01) throw new AssertionError(p[0] + " → " + c.cruiseSetKph + ", esperado " + p[1]);
            n++;
        }
        System.out.println("ok  velocidad fijada: " + n + " tramas reales");
    }
}
