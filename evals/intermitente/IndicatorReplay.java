import ai.flow.common.CanStatus;
import java.io.*;

/** Feeds a phone CAN recording (PandaRecorder CSV) through CanStatus exactly as PandaRecorder does (0x155 speed,
 *  0x318 indicator) and asks takeIndicatorOnset like CajaNegra.tick (every second, 6 s). Prints each window
 *  request with its CSV time. Usage: java IndicatorReplay <can.csv> */
public class IndicatorReplay {
    public static void main(String[] a) throws IOException {
        BufferedReader r = new BufferedReader(new FileReader(a[0]));
        String l; long nextTick = 0; int n = 0;
        while ((l = r.readLine()) != null) {
            if (l.startsWith("#") || l.startsWith("t")) continue;
            String[] p = l.split(",");
            long now = (long) (Double.parseDouble(p[0]) * 1e9) + 1_000_000_000_000L;
            int bus = Integer.parseInt(p[1]), id = Integer.parseInt(p[2], 16);
            byte[] d = new byte[p[3].length() / 2];
            for (int i = 0; i < d.length; i++) d[i] = (byte) Integer.parseInt(p[3].substring(2 * i, 2 * i + 2), 16);
            if (bus == 0 && id == 0x155 && d.length >= 8) { double kmh = (((d[5] & 255) << 8) | (d[6] & 255)) * .01; if (kmh < 300) CanStatus.carSpeed((float) (kmh / 3.6), now); }
            if (bus == 0 && id == 0x318 && d.length >= 8) CanStatus.indicator((d[7] >> 2) & 3, (d[7] >> 4) & 3, now);
            if (now >= nextTick) {
                nextTick = now + 1_000_000_000L;
                char s = CanStatus.peekIndicatorOnset(6_000_000_000L, now); if (s != 0) CanStatus.clearIndicatorOnset();
                if (s != 0) { n++; System.out.printf("%s %.1f%n", s, Double.parseDouble(p[0]) - 6); }
            }
        }
        System.out.println("ventanas " + n);
    }
}
