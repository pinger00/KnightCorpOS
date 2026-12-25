package ai.flow.modeld;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;

/** Prueba de RafagasNpu: umbral de velocidad, 60 tramas por ráfaga, intervalo, formato y paso de NC4HW4 a NCHW. */
public class RafagasNpuTest {
    static void ok(boolean c, String m) { if (!c) throw new AssertionError(m); }
    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("raf").toFile();
        RafagasNpu r = new RafagasNpu(dir);
        int HW = RafagasNpu.HW;
        FloatBuffer[] c4 = {FloatBuffer.allocate(12 * HW), FloatBuffer.allocate(12 * HW)};
        for (int k = 0; k < 2; k++) for (int c = 0; c < 12; c++) for (int p = 0; p < HW; p++)
            c4[k].put((c / 4) * HW * 4 + p * 4 + c % 4, (k * 100 + c * 7 + p) % 256);
        float[] out = new float[1576]; out[5] = 3.5f;
        float[] feat = new float[25 * 512], des = new float[200], tr = {1f, 0f}; feat[511] = 2f;
        long s = 1_000_000_000L;
        ok(!r.entrada(0, 1, 0, 10f, c4, null, out), "a 36 km/h no graba");
        int grabadas = 0;
        for (int i = 0; i < 70; i++) { if (r.entrada(s + i * 100_000_000L, i, i, 20f, c4, null, out)) grabadas++; r.politica(feat, des, tr); }
        ok(grabadas == 60, "una ráfaga son 60 tramas, no " + grabadas);
        ok(!r.entrada(s + 30 * s, 100, 0, 20f, c4, null, out), "antes de 60 s no empieza otra");
        ok(r.entrada(s + 61 * s, 101, 0, 20f, c4, null, out), "a los 60 s sí"); r.politica(feat, des, tr);
        Thread.sleep(1500);
        File[] fs = dir.listFiles(); ok(fs != null && fs.length == 1, "un archivo");
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(fs[0].toPath())).order(ByteOrder.LITTLE_ENDIAN);
        int n = 0;
        while (b.hasRemaining()) {
            ok(b.get() == 'R' && b.get() == 'A' && b.get() == 'F' && b.get() == '1', "cabecera");
            int id = b.getInt(); b.getLong(); ok(b.getFloat() == 20f, "velocidad"); ok(b.getFloat() == 0f, "entrada entera");
            int nImg = b.getInt(); ok(nImg == 12 * HW, "tamaño");
            for (int k = 0; k < 2; k++) for (int c = 0; c < 12; c++) for (int p = 0; p < HW; p++)
                ok((b.get() & 255) == (k * 100 + c * 7 + p) % 256, "NCHW k=" + k + " c=" + c + " p=" + p);
            ok(b.getInt() == 1576, "salida"); for (int i = 0; i < 1576; i++) { float x = b.getFloat(); if (i == 5) ok(x == 3.5f, "valor salida"); }
            ok(b.getInt() == 12800, "feat"); for (int i = 0; i < 12800; i++) { float x = b.getFloat(); if (i == 511) ok(x == 2f, "valor feat"); }
            ok(b.getInt() == 200, "desire"); for (int i = 0; i < 200; i++) b.getFloat();
            ok(b.getInt() == 2 && b.getFloat() == 1f && b.getFloat() == 0f, "traffic");
            n++;
        }
        ok(n == 61, "61 tramas escritas, no " + n);
        System.out.println("RafagasNpuTest OK (" + n + " tramas, " + fs[0].length() / 1_000_000 + " MB)");
    }
}
