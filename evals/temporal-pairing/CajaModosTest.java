package ai.flow.modeld;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/** 1.37: plan-continuo writes every plan in order; caja-negra-continua writes back-to-back windows. */
public class CajaModosTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] a) throws Exception {
        File base = Files.createTempDirectory(new File(a[0]).toPath(), "caja-modos").toFile();   // on disk: the 20 GB floor applies
        File root = new File(base, "caja-negra");
        long[] clock = {1_000_000_000L};
        CajaNegra box = new CajaNegra(root, 4, () -> clock[0]);
        box.planStream = true; box.continuous = true;
        float[] des = new float[200], feat = new float[12800];
        for (int i = 0; i < 25; i++) {
            float[] plan = new float[1000]; plan[0] = i; plan[999] = -i;
            box.pipeline(0, 5_000L + i, 1, 900_000L + i, 0, 0, 0, 0, 0, i);
            box.policy(5_000L + i, 1, i, i, true, true, des, feat, plan);
            if (i == 12) box.tick(null);   // two batches appended to the same files
        }
        box.tick(null);
        File[] dirs = new File(base, "plan-continuo").listFiles();
        check(dirs != null && dirs.length == 1, "una carpeta de plan continuo");
        byte[] raw = Files.readAllBytes(new File(dirs[0], "plan.bin").toPath());
        check(raw.length == 25 * 1000 * 4, "25 planes completos: " + raw.length);
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 25; i++) { check(bb.getFloat(i * 4000) == i && bb.getFloat(i * 4000 + 999 * 4) == -i, "orden del plan " + i); }
        long lines = Files.lines(new File(dirs[0], "plan.jsonl").toPath()).count();
        check(lines == 25, "25 líneas: " + lines);
        check(Files.readAllLines(new File(dirs[0], "plan.jsonl").toPath()).get(3).contains("\"observed_ns\":900003"), "observed_ns del plan 3");
        // continuous: one window per ~11 s, each written AFTER_NS after its request
        int windows = 0;
        for (int s = 0; s < 40; s++) { clock[0] += 1_000_000_000L; box.tick(null); }
        String[] w = root.list((d, n) -> n.contains("continua") && !n.startsWith(".partial"));
        windows = w == null ? 0 : w.length;
        check(windows >= 3, "ventanas continuas en 40 s: " + windows);
        System.out.println("CajaModosTest PASS (25 planes, " + windows + " ventanas continuas en 40 s)");
    }
}
