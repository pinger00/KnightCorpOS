package ai.flow.common.nap;

import java.net.InetAddress;

/** El mensaje de «prepara auto» que manda la app de PREX (PandaMotorReceiver.prepare) y quién puede mandarlo: solo el
 *  punto de acceso Wi-Fi (el móvil del conductor, donde corre PREX). Puro, para probarlo en el PC. */
public final class NapPrepare {
    public static final byte[] MSG = "PXW1prepara".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /** Crucero adaptativo por voz, por el mismo camino. */
    public static final byte[] CRUCERO_ON = "PXW1crucero1".getBytes(java.nio.charset.StandardCharsets.US_ASCII), CRUCERO_OFF = "PXW1crucero0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /** El volante vuelve al valor bueno (NapLoop.VOLANTE_BUENO_*). */
    public static final byte[] VOLANTE_RESET = "PXW1volante0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /** 2.14 («PREX, calibra»): medir el volante para ir recto (VolanteRecto). */
    public static final byte[] VOLANTE_CALIBRA = "PXW1volante1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    /** 2.23 («PREX, distancia corta / media / larga»): «PXW1distancia1..3». Devuelve 1–3 o 0 si no es eso. */
    public static int distancia(byte[] d, int n, InetAddress from, InetAddress gateway) {
        for (int i = 1; i <= 3; i++)
            if (accept(("PXW1distancia" + i).getBytes(java.nio.charset.StandardCharsets.US_ASCII), d, n, from, gateway)) return i;
        return 0;
    }
    private NapPrepare() { }

    public static boolean accept(byte[] d, int n, InetAddress from, InetAddress gateway) { return accept(MSG, d, n, from, gateway); }

    /** «PXW1perfil<prex|kitt|karr>» de la app de PREX (mismo origen que «prepara»): la voz sigue al perfil. */
    public static String perfil(byte[] d, int n, InetAddress from, InetAddress gateway) {
        for (String p : new String[]{"prex", "kitt", "karr"})
            if (accept(("PXW1perfil" + p).getBytes(java.nio.charset.StandardCharsets.US_ASCII), d, n, from, gateway)) return p;
        return null;
    }

    public static boolean accept(byte[] MSG, byte[] d, int n, InetAddress from, InetAddress gateway) {
        if (gateway == null || from == null || !gateway.equals(from) || n != MSG.length) return false;
        for (int i = 0; i < n; i++) if (d[i] != MSG[i]) return false;
        return true;
    }
}
