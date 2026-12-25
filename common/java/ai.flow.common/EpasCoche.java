package ai.flow.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

/**
 * Qué coche hay al otro lado del cable, solo escuchando (versión pública). El coche dice su bastidor en el mensaje
 * 0x718 del bus 0, en tres trozos, uno por minuto: hacen falta unos tres minutos. De paso se comprueba que el cable no
 * tiene cortes, que es lo que no puede pasar mientras se escribe la EPAS.
 * El bastidor no se guarda ni se enseña: solo su huella, que no sale del teléfono.
 * */
public final class EpasCoche {
    public static final long ID = 0x718;
    public static final double ESPERA_S = 210, HUECO_MAX_S = 2;
    private static final int[] PESOS = {8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2};
    private static final String LETRAS = "ABCDEFGHJKLMNPRSTUVWXYZ", VALORES = "12345678123457923456789";

    private final byte[][] trozos = new byte[3][];

    /** Una trama del coche. Para si el bastidor cambia a media escucha. */
    public void trama(int bus, long id, byte[] d) throws EpasGuard.Stop {
        if (bus != 0 || id != ID || d.length != 8 || d[0] < 0 || d[0] > 2) return;
        if (trozos[d[0]] != null && !Arrays.equals(trozos[d[0]], d)) throw new EpasGuard.Stop("el coche ha dado dos bastidores distintos");
        trozos[d[0]] = d.clone();
    }

    public boolean completo() { return trozos[0] != null && trozos[1] != null && trozos[2] != null; }

    String bastidor() {
        StringBuilder s = new StringBuilder();
        for (byte[] t : trozos) s.append(new String(t, 1, 7, StandardCharsets.ISO_8859_1));
        return s.substring(0, 17);
    }

    /** El año si es un Model S que puede llevar esta EPAS; si no, para. Que sea la versión exacta lo decide la lectura. */
    static int comprobar(String v) throws EpasGuard.Stop {
        if (!v.matches("[A-HJ-NPR-Z0-9]{17}")) throw new EpasGuard.Stop("el bastidor que da el coche no se entiende");
        int r = 0;
        for (int i = 0; i < 17; i++) {
            char c = v.charAt(i);
            r += (Character.isDigit(c) ? c - '0' : VALORES.charAt(LETRAS.indexOf(c)) - '0') * PESOS[i];
        }
        r %= 11;
        if (v.charAt(8) != (r == 10 ? 'X' : (char) ('0' + r))) throw new EpasGuard.Stop("el bastidor que da el coche no cuadra con su cifra de control");
        if (!v.startsWith("5YJS")) throw new EpasGuard.Stop("no es un Model S");
        int ano = "CDE".indexOf(v.charAt(9));
        if (ano < 0) throw new EpasGuard.Stop("no es un Model S de 2012 a 2014");
        return 2012 + ano;
    }

    public int ano() throws EpasGuard.Stop { return comprobar(bastidor()); }

    public String huella() throws Exception {
        return EpasFlasher.hex(MessageDigest.getInstance("SHA-256").digest(("knightos-epas:" + bastidor()).getBytes(StandardCharsets.US_ASCII)));
    }

    public interface Reloj { double ahora(); }

    /**
     * Escucha hasta tener el bastidor entero. No abre el canal de envío al coche: a la panda solo le pide no dormirse,
     * vaciar su cola y le da el latido, lo mismo que hace el grabador de PrexPilot. Devuelve null si no llega a tiempo.
     */
    public static EpasCoche escuchar(EpasPanda.Usb usb, Reloj reloj, double espera, java.util.function.Consumer<String> di) throws Exception {
        EpasCoche c = new EpasCoche();
        byte[] resto = new byte[0];
        usb.controlWrite(0xe7, 0, 0, new byte[0]);      // sin ahorro de energía
        usb.controlWrite(0xc0, 0, 0, new byte[0]);      // cola vacía
        double t0 = reloj.ahora(), latido = t0 - 1, ultima = t0;
        int minuto = 0;
        while (reloj.ahora() - t0 < espera) {
            double t = reloj.ahora();
            if (t - latido >= .5) { usb.controlWrite(0xf3, 0, 0, new byte[0]); latido = t; }
            byte[] d = usb.bulkRead(1, 16384, EpasPanda.READ_TIMEOUT_MS);
            if (d != null && d.length > 0) {
                byte[] todo = Arrays.copyOf(resto, resto.length + d.length);
                System.arraycopy(d, 0, todo, resto.length, d.length);
                java.util.List<EpasPanda.Frame> f = new java.util.ArrayList<>();
                try { resto = EpasPanda.unpack(todo, f); }
                catch (IllegalStateException e) { throw new EpasGuard.Stop("el cable del coche da datos rotos (" + e.getMessage() + ")"); }
                if (!f.isEmpty()) ultima = reloj.ahora();
                for (EpasPanda.Frame x : f) {
                    if (x.bus >= 128) throw new EpasGuard.Stop("la panda ha intentado mandar algo mientras escuchaba");
                    c.trama(x.bus, x.address, x.data);
                }
                if (c.completo()) return c;
            }
            if (reloj.ahora() - ultima > HUECO_MAX_S)
                throw new EpasGuard.Stop(String.format(Locale.ROOT, "el coche ha estado callado más de %.0f s: cable flojo o coche dormido", HUECO_MAX_S));
            int m = (int) ((reloj.ahora() - t0) / 60);
            if (m > minuto) { minuto = m; di.accept("  escuchando el coche… " + m + " min"); }
        }
        return null;
    }
}
