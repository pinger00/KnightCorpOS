package ai.flow.common.nap;

import java.io.DataOutputStream;
import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** «Mirada». Cuando NAP se suelta sin que el conductor lo pida, el hilo del modelo guarda la foto exacta que vio y el
 *  estado, y se manda a la app KnightCorp OS del móvil del conductor (punto de acceso, TCP 47110), que la sube a PREX:
 *  Gemma dice la causa en una frase. Solo palabras. Apagado salvo /sdcard/flowpilot/mirada. Como mucho una cada 30 s. */
public final class NapMirada {
    static final File FLAG = new File("/sdcard/flowpilot/mirada");
    /** Botón de Opciones: vale al momento. */
    private static volatile boolean ENABLED = FLAG.exists() || Boolean.getBoolean("prex.mirada");
    public static boolean activo() { return ENABLED; }
    public static void activar(boolean si) {
        ENABLED = si;
        try { if (si) FLAG.createNewFile(); else FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL mirada: " + e); }
    }
    public static final int PORT = 47110;
    static final long CADA_MS = 30_000;
    /** La pone la parte Android: dirección del punto de acceso (el móvil del conductor). */
    public static volatile java.util.function.Supplier<InetAddress> gateway;
    private static volatile String pedida;
    private static long ultimaMs = Long.MIN_VALUE / 2;
    private static boolean ultimaPalanca;

    private NapMirada() { }

    /** NapLoop: estado en JSON (objeto, sin la llave de cierre se completa luego). */
    public static synchronized boolean pedir(String estadoJson, long nowMs, boolean palanca) {
        // Una suelta inesperada pasa aunque hiciera poco de un fin normal con la palanca.
        if (!ENABLED || nowMs - ultimaMs < CADA_MS && (palanca || !ultimaPalanca)) return false;
        ultimaMs = nowMs; ultimaPalanca = palanca; pedida = estadoJson; return true;
    }

    /** Hilo del modelo, cada imagen: la petición pendiente o null. */
    public static String tomar() { String p = pedida; if (p != null) pedida = null; return p; }

    /** Hilo de E/S: foto ya escrita + estado completo → la app del móvil. */
    public static void enviar(File jpg, String estado) {
        Thread t = new Thread(() -> enviarYa(jpg, estado), "prex-mirada-envia");   // no bloquea las capturas de eventos
        t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
    }

    static void enviarYa(File jpg, String estado) {
        java.util.function.Supplier<InetAddress> g = gateway;
        InetAddress to = g == null ? null : g.get();
        if (to == null) { System.out.println("PREXNAPCONTROL mirada: sin punto de acceso, solo guardada"); return; }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(to, PORT), 2000);
            s.setSoTimeout(5000);
            byte[] e = estado.getBytes(StandardCharsets.UTF_8), f = Files.readAllBytes(jpg.toPath());
            DataOutputStream o = new DataOutputStream(s.getOutputStream());
            o.write("PXM1".getBytes(StandardCharsets.US_ASCII));
            o.writeInt(e.length); o.write(e); o.writeInt(f.length); o.write(f); o.flush();
            System.out.println("PREXNAPCONTROL mirada mandada al móvil (" + f.length / 1024 + " KB)");
        } catch (Exception ex) { System.out.println("PREXNAPCONTROL mirada sin mandar: " + ex); }
    }
}
