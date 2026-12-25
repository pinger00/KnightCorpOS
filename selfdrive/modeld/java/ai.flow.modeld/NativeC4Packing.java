package ai.flow.modeld;

import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicLong;

/** Experimental native reorder only. History selection and ownership remain in ModelExecutorF2. */
final class NativeC4Packing {
    private static final boolean ENABLED = new java.io.File("/sdcard/flowpilot/c4-native-prueba").isFile();
    private static final boolean VERIFY = new java.io.File("/sdcard/flowpilot/c4-native-verifica").isFile();
    private static volatile boolean disabled;
    private static final AtomicLong calls = new AtomicLong(), failures = new AtomicLong(), mismatches = new AtomicLong();
    private static final ThreadLocal<float[]> reference = ThreadLocal.withInitial(() -> new float[12 * 128 * 256]);

    static boolean pack(float[] old, float[] current, FloatBuffer dst, int hw) {
        if (!ENABLED || disabled) return false;
        if (!MnnModel.nativePackC4(old, current, dst, hw)) { failures.incrementAndGet(); return false; }
        dst.clear(); dst.limit(12 * hw);
        calls.incrementAndGet();
        if (VERIFY) {
            float[] expected = reference.get();
            if (expected.length != 12 * hw) { expected = new float[12 * hw]; reference.set(expected); }
            C4Packing.tiled(old, current, expected, hw);
            for (int i = 0; i < expected.length; i++) {
                if (Float.floatToRawIntBits(expected[i]) != Float.floatToRawIntBits(dst.get(i))) {
                    mismatches.incrementAndGet(); disabled = true;
                    dst.clear(); dst.put(expected); dst.flip();
                    System.out.println("PREXPILOT C4 nativo: discrepancia, restaurado original y candidata desactivada");
                    break;
                }
            }
        }
        return true;
    }
    static String report() { return "enabled=" + ENABLED + " verify=" + VERIFY + " disabled=" + disabled + " calls=" + calls.get() + " failures=" + failures.get() + " mismatches=" + mismatches.get(); }
}
