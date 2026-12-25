import ai.flow.common.CanStatus;
import ai.flow.common.NapSombra;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** The shadow end to end on the golden trip: CAN speed and wheel angle in, sombra_grabada-format JSONL out. */
public final class NapSombraTest {
    public static void main(String[] a) throws Exception {
        List<String> rows = Files.readAllLines(Paths.get(a[0]));
        float[] out = new float[1000];
        long capture = 1_000_000_000L; int n = 0;
        for (String row : rows) {
            String[] s = row.split(" ");
            if (n++ >= 1500) break;              // below the 2000-line queue: nothing dropped
            long now = System.nanoTime();   // CAN freshness is checked on the real clock
            CanStatus.carSpeed((float) Double.parseDouble(s[1]), now);
            double wheel = Double.parseDouble(s[38]);                 // NAP's own request as the "driver": error ~0
            int raw = (int) Math.round((wheel + 819.200012) / .1);
            CanStatus.steering(new byte[]{0, 0, 0, 0, (byte) ((raw >> 8) & 63), (byte) raw, 0, 0}, now);
            out[14] = (float) Double.parseDouble(s[3]);
            for (int i = 0; i < 33; i++) out[i * 15 + 11] = (float) Double.parseDouble(s[4 + i]);
            capture += s[0].equals("1") ? 2_000_000_000L : Integer.parseInt(s[2]) * 10_000_000L;
            NapSombra.plan(capture, capture, out);             // synthetic arrival = capture, as in golden.py
        }
        // The record MotorShare sends to the PREX app: NAP 13.3 and the EPAS angle in 0.1°, big-endian, id 0xFFFE.
        String[] last = rows.get(1499).split(" ");
        byte[] r = NapSombra.shareRecord(capture + 1_000_000L, Long.MIN_VALUE);
        if (r == null || r.length != 9 || (r[0] & 255) != 0xFF || (r[1] & 255) != 0xFE || r[2] != 6)
            throw new AssertionError("registro para PREX mal formado");
        double pedido = (short) (((r[3] & 255) << 8) | (r[4] & 255)) / 10.0;
        if (Math.abs(pedido - Double.parseDouble(last[39])) > 0.051) throw new AssertionError("pedido " + pedido + " vs " + last[39]);
        if (NapSombra.shareRecord(capture + 1_000_000L, NapSombra.shareAtNs()) != null) throw new AssertionError("reenvía el mismo");
        if (NapSombra.shareRecord(capture + 400_000_000L, Long.MIN_VALUE) != null) throw new AssertionError("envía uno viejo");
        System.out.println("registro para PREX: NAP " + pedido + "° (esperado " + last[39] + ")");
        Thread.sleep(2500);
        System.out.println(NapSombra.text());
    }
}
