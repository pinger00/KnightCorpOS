import ai.flow.common.nap.NapLoop;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** NapLoop tal como corre en la app, en el PC y a velocidad real: un hilo mete el CAN de un viaje (entradas.csv del
 *  oráculo, con los tirones sintéticos) y otro los planes grabados del P30 (plan.bin, alineados por hora de reloj).
 *  Después, comparar_registro.py compara el registro con NAP.
 *  Uso: NapLoopSim <entradas.csv> <plan.bin> <plan.jsonl> <wall_ms en t=0 del CSV> <desde s> <duración s> */
public final class NapLoopSim {
    /** -Dsim.despertar.ms=N: modo sin sombra; los planes solo llegan con el modelo despierto, N ms después de despertar. */
    static final long WAKE_MS = Long.getLong("sim.despertar.ms", -1L);
    static long awakeSince = -1;
    public static void main(String[] a) throws Exception {
        String ent = a[0], bin = a[1], jsonl = a[2];
        long wall0 = Long.parseLong(a[3]); double from = Double.parseDouble(a[4]), dur = Double.parseDouble(a[5]);
        NapLoop.get();
        long start = System.nanoTime();
        Thread plans = new Thread(() -> {
            try (BufferedReader j = new BufferedReader(new FileReader(jsonl)); DataInputStream d = new DataInputStream(new FileInputStream(bin))) {
                byte[] raw = new byte[4000]; float[] p = new float[1000]; String l;
                while ((l = j.readLine()) != null) {
                    d.readFully(raw);
                    int i = l.indexOf("\"wall_ms\":"); long w = Long.parseLong(l.substring(i + 10).replaceAll("[^0-9].*", ""));
                    if (!l.contains("\"published\":true")) continue;
                    double ts = (w - wall0) / 1000.0;
                    if (ts < from) continue;
                    if (ts > from + dur) break;
                    long due = start + (long) ((ts - from) * 1e9);
                    while (System.nanoTime() < due) Thread.sleep(1);
                    if (WAKE_MS >= 0) {   // emular el despertar: sin imágenes mientras duerme, y la cámara tarda WAKE_MS
                        boolean want = NapLoop.modelWanted();
                        if (!want) { awakeSince = -1; continue; }
                        if (awakeSince < 0) awakeSince = System.nanoTime();
                        if (System.nanoTime() - awakeSince < WAKE_MS * 1_000_000L) continue;
                    }
                    ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(p);
                    NapLoop.plan(System.nanoTime(), p);
                }
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        plans.start();
        // -Dsim.sombra.s=N: el botón SOMBRA, pulsado N s después de empezar (la sombra empieza apagada).
        long sombraS = Long.getLong("sim.sombra.s", -1L);
        if (sombraS >= 0) {
            Thread b = new Thread(() -> { try { Thread.sleep(sombraS * 1000); } catch (InterruptedException e) { return; } NapLoop.setShadow(true); });
            b.setDaemon(true); b.start();
        }
        try (BufferedReader r = new BufferedReader(new FileReader(ent))) {
            String l;
            while ((l = r.readLine()) != null) {
                if (l.startsWith("A,") || l.startsWith("C,")) continue;
                String[] f = l.split(",");
                double ts = Long.parseLong(f[0]) / 1e9;
                if (ts < from) continue;
                if (ts > from + dur) break;
                long due = start + (long) ((ts - from) * 1e9);
                while (System.nanoTime() < due) Thread.sleep(0, 200_000);
                byte[] b = new byte[f[3].length() / 2];
                for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(f[3].substring(2 * i, 2 * i + 2), 16);
                NapLoop.frame(Integer.parseInt(f[1]), Integer.parseInt(f[2], 16), b);
            }
        }
        plans.join();
        Thread.sleep(3000);       // que el escritor vacíe la cola
        System.out.println(NapLoop.text());
    }
}
