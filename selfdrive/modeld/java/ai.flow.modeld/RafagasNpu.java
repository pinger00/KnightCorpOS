package ai.flow.modeld;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Ráfagas para comparar la visión en GPU y en NPU con tramas reales de carretera. Solo graba; no cambia nada de lo que hace el modelo.
 *
 * Con el coche a más de MIN_KMH, cada INTERVALO_S graba TRAMAS tramas seguidas (6 s a 10 fps: el contexto de la política son 4,8 s): entradas de visión (img y big_img en
 * uint8, NCHW), la salida de la GPU (1576) y las entradas de la política en ese momento (features 25×512, desire 25×8,
 * traffic 2). Así, en casa, se pasa cada trama por la NPU y se cambian en el búfer de la política las filas que son
 * de tramas grabadas (se reconocen por igualdad exacta con la salida de la GPU).
 *
 * La copia se hace en el hilo de la visión (~3 ms por trama, solo durante la ráfaga); la escritura, en otro hilo.
 * Tope MAX_BYTES por arranque de la app. Se apaga creando /sdcard/flowpilot/sin-rafagas.
 * Formato por trama (little endian): "RAF1", int frameId, long tNs, float vEgo, float noEntero (máx |x - round(x)| de la
 * entrada), int nImg, nImg bytes img, nImg bytes big_img, int nOut, floats, int nFeat, floats, int nDes, floats,
 * int nTraf, floats.
 * */
public final class RafagasNpu {
    static final float MIN_KMH = 50f;
    static final long INTERVALO_S = 60, MAX_BYTES = 3_000_000_000L;
    static final int TRAMAS = 60, C = 12, H = 128, W = 256, HW = H * W;

    private final File dir;
    /** /sdcard/flowpilot/rafagas-prueba: graba aunque el coche esté parado (para comprobarlo en la mesa). Se lee al abrir. */
    final boolean prueba = new File("/sdcard/flowpilot/rafagas-prueba").exists();
    private final ArrayBlockingQueue<byte[]> cola = new ArrayBlockingQueue<>(8);
    private long proximaNs = 0, escritos = 0;
    private int quedan = 0;
    private ByteBuffer pendiente;
    private Thread escritor;
    private OutputStream out;

    RafagasNpu(File dir) { this.dir = dir; }

    static final File APAGADO = new File("/sdcard/flowpilot/sin-rafagas");
    /** Lo que leyó el modelo al arrancar (null = aún no ha arrancado). 1.66: el interruptor de Opciones avisa si difiere. */
    public static volatile Boolean alArrancar = null;
    static boolean activo() { boolean a = !APAGADO.exists(); alArrancar = a; return a; }
    /** Interruptor en Opciones; vale al reabrir la app. */
    public static boolean pedido() { return !APAGADO.exists(); }
    public static void pedir(boolean on) {
        try { if (on) APAGADO.delete(); else APAGADO.createNewFile(); }
        catch (Exception e) { System.out.println("PREXPILOT: no se pudo cambiar las ráfagas NPU: " + e); }
    }

    /** Tras la visión, antes de devolver los búferes de entrada. Devuelve true si esta trama se graba. */
    boolean entrada(long nowNs, int frameId, long tNs, float vEgo, FloatBuffer[] c4, float[][] nchw, float[] visionOut) {
        if (escritos >= MAX_BYTES) return false;
        if (quedan == 0) {
            if ((!prueba && vEgo * 3.6f < MIN_KMH) || nowNs < proximaNs) return false;
            quedan = TRAMAS; proximaNs = nowNs + INTERVALO_S * 1_000_000_000L;
        }
        if (c4 == null && nchw == null) { quedan = 0; return false; }
        int nImg = C * HW;
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + 8 + 4 + 4 + 4 + 2 * nImg + 4 + 4 * visionOut.length + 3 * 4
                + 4 * (25 * 512 + 25 * 8 + 2)).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R', 'A', 'F', '1'}).putInt(frameId).putLong(tNs).putFloat(vEgo);
        int posNoEntero = b.position(); b.putFloat(0f).putInt(nImg);
        float peor = 0f;
        for (int k = 0; k < 2; k++) {
            for (int c = 0; c < C; c++) for (int p = 0; p < HW; p++) {
                float x = c4 != null ? c4[k].get((c / 4) * HW * 4 + p * 4 + (c % 4)) : nchw[k][c * HW + p];
                float r = Math.round(x); peor = Math.max(peor, Math.abs(x - r));
                b.put((byte) Math.max(0, Math.min(255, (int) r)));
            }
        }
        b.putFloat(posNoEntero, peor);
        b.putInt(visionOut.length); for (float x : visionOut) b.putFloat(x);
        pendiente = b;
        return true;
    }

    /** Tras actualizar los búferes de la política para esa misma trama. */
    void politica(float[] feat, float[] desire, float[] traffic) {
        ByteBuffer b = pendiente; pendiente = null;
        if (b == null) return;
        b.putInt(feat.length); for (float x : feat) b.putFloat(x);
        b.putInt(desire.length); for (float x : desire) b.putFloat(x);
        b.putInt(traffic.length); for (float x : traffic) b.putFloat(x);
        byte[] a = java.util.Arrays.copyOf(b.array(), b.position());
        quedan--;
        if (!cola.offer(a)) { System.out.println("PREX_RAFAGAS cola llena, trama perdida"); return; }
        escritos += a.length;
        if (escritor == null) { escritor = new Thread(this::escribir, "prex-rafagas-npu"); escritor.setDaemon(true); escritor.start(); }
    }

    private void escribir() {
        // Un archivo por arranque; las ráfagas se separan en casa por el salto de frameId.
        try {
            dir.mkdirs();
            File f = new File(dir, new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.ROOT).format(new java.util.Date()) + ".raf");
            out = new BufferedOutputStream(new FileOutputStream(f), 1 << 20);
            System.out.println("PREX_RAFAGAS grabando en " + f);
            while (true) {
                byte[] a = cola.take();
                out.write(a);
                if (cola.isEmpty()) out.flush();
            }
        } catch (Exception e) { System.out.println("PREX_RAFAGAS se para: " + e); }
    }
}
