package ai.flow.common.nap;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;
import java.util.Locale;

/** Centrado en el carril, SOLO GRABA. Con las líneas que ve el modelo (las dos de nuestro carril, a X_M metros) guarda
 * en centrado.csv dónde está el centro del carril respecto al coche, 2 veces por segundo. Tras un reset o una
 * calibración junta CHECK_S segundos de recta en marcha (NAP conduciendo, > 70 km/h, volante < 1°, las dos líneas
 * claras) y apunta en eventos.txt la mediana: así se sabe si el coche quedó centrado sin esperar a revisar el viaje.
 * No toca la dirección. Interruptor: /sdcard/flowpilot/centrado-graba. Signo: el del modelo (y del carril, positivo =
 * lo que el modelo llama derecha); «centro» > 0 = el centro del carril está a ese lado, es decir, el coche va
 * desplazado al otro. */
public final class NapCentrado {
    static final File FLAG = new File("/sdcard/flowpilot/centrado-graba");
    static final double X_M = 10, V_MIN_KMH = 70, VOLANTE_MAX = 1.0, PROB_MIN = 0.7, BIEN_M = 0.15;
    static final int CHECK_S = 60;
    /** El coche puede descentrarse después de una comprobación buena: al acabar una, sigue midiendo todo el viaje en
     * ventanas de MARCHA_S de recta, con muestras de CADUCA_MS como mucho. Solo cuenta como REVISAR más de MAL_M, o más de
     * BIEN_M dos ventanas seguidas al mismo lado. */
    static final String MARCHA = "en marcha";
    static final int MARCHA_S = 30;
    static final double MAL_M = 0.20, VOLANTE_MARCHA = 2.0;   // Con 1° el tramo malo no juntaba ni una ventana
    static final long CADUCA_MS = 5 * 60_000L;
    static final File AUTO_FLAG = new File("/sdcard/flowpilot/centrado-auto");
    private static volatile boolean on = FLAG.exists(), auto = AUTO_FLAG.exists();
    /** Si una comprobación sale REVISAR, lanza «calibra» (GPS + CAN, no depende del modelo y solo aplica al soltar NAP);
     * ver decide(). Necesita la grabación encendida. */
    public static boolean auto() { return auto; }
    public static void activarAuto(boolean si) {
        auto = si;
        try { if (si) AUTO_FLAG.createNewFile(); else AUTO_FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL centrado auto: " + e); }
    }
    /** 2.28: el automático necesita las medidas, así que las enciende él solo (ya no hay botón aparte para grabar). */
    public static boolean activo() { return on || auto; }
    public static void activar(boolean si) {
        on = si;
        try { if (si) FLAG.createNewFile(); else FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL centrado: " + e); }
    }

    // Estado del coche, puesto por el hilo de NapLoop en cada ciclo y leído por el del modelo.
    private static volatile double vKmh, volanteDeg, desvioDeg;
    private static volatile boolean nap;
    static void estado(double vEgo, boolean napConduce, double volante, double desvio) {
        vKmh = vEgo * 3.6; nap = napConduce; volanteDeg = volante; desvioDeg = desvio;
    }

    private static final NapCentrado INST = new NapCentrado();
    /** Tras «reset» o «calibra»: empieza una comprobación nueva (la anterior, si no acabó, se descarta). */
    static void tras(String que) { synchronized (INST) { INST.motivo = que; INST.n = 0; } }

    /** Hilo del modelo, con cada salida: posiciones laterales (m) de la línea izquierda y derecha de nuestro carril a X_M
     *  y sus probabilidades. Al acabar una comprobación la apunta en eventos.txt. */
    public static void muestra(long ms, float yIzq, float yDer, float pIzq, float pDer) {
        if (!activo()) return;
        String r = INST.add(ms, yIzq, yDer, pIzq, pDer, vKmh, nap, volanteDeg, desvioDeg, NapLoop.DIR);
        if (r == null) return;
        NapLoop.note(r);
        String d = INST.decide(r, auto, NapLoop.calibracionVolante != null, ms);
        if ("calibra".equals(d)) {
            NapLoop.note("centrado: REVISAR → calibración automática del volante (" + INST.seguidas + "ª seguida)");
            NapLoop.calibrarVolante("centrado automático"); NapLoop.evento(NapLoop.EV_DESCENTRADO_AUTO);
        } else if ("para".equals(d)) {
            NapLoop.note("centrado: sigue en REVISAR tras calibrar: no es el volante (¿el modelo prefiere ir desplazado?); no calibra más hasta un BIEN o 6 h");
            NapLoop.evento(NapLoop.EV_DESCENTRADO);
        } else if (!auto && r.endsWith("REVISAR")) NapLoop.evento(NapLoop.EV_DESCENTRADO);   // 2.27: avisa y sugiere reset/calibra
    }

    private final StringBuilder log = new StringBuilder();
    private long ultimoMs, guardadoMs;
    String motivo = "inicio";   // 2.25: también se comprueba al empezar (arranque y cada vez que el modelo despierta)
    int seguidas; long ultimaMs = Long.MIN_VALUE;
    static final int MAX_SEGUIDAS = 2;   // dos calibraciones que no arreglan el centrado: no es el volante, sino el modelo
    static final long OLVIDO_MS = 6 * 3600_000L;

    /** Al despertar el modelo (NapWake listo): una comprobación nueva, salvo que ya haya otra pendiente. */
    static void despierta() { synchronized (INST) { if (INST.motivo == null || INST.motivo == MARCHA) { INST.motivo = "inicio"; INST.n = 0; } } }

    /** Calibra cada vez que sale REVISAR, salvo con una calibración en marcha. Si tras MAX_SEGUIDAS calibraciones sigue en
     *  REVISAR, para (lo apunta): repetir no lo arreglaría. Un BIEN, o 6 h sin calibrar, vuelven a empezar la cuenta. Devuelve
     *  null (nada), "calibra" o "para". */
    synchronized String decide(String resultado, boolean conAuto, boolean calibrando, long ms) {
        if (ultimaMs != Long.MIN_VALUE && ms - ultimaMs > OLVIDO_MS) seguidas = 0;
        if (resultado.contains(MARCHA)) {   // 2.30: en marcha calibra una vez; si vuelve a salir, avisa una vez y calla (6 h)
            if (ultimaMarchaMs != Long.MIN_VALUE && ms - ultimaMarchaMs > OLVIDO_MS) marchas = 0;
            if (!resultado.endsWith("REVISAR") || !conAuto || calibrando || marchas > 1) return null;
            ultimaMarchaMs = ms;
            return marchas++ == 0 ? "calibra" : "para";
        }
        if (resultado.endsWith("BIEN")) { seguidas = 0; return null; }
        if (!conAuto || calibrando) return null;
        if (seguidas >= MAX_SEGUIDAS) { if (seguidas++ == MAX_SEGUIDAS) return "para"; return null; }
        seguidas++; ultimaMs = ms; return "calibra";
    }
    final double[] cola = new double[CHECK_S * 2];
    final long[] colaMs = new long[CHECK_S * 2];
    int n, marchas; long ultimaMarchaMs = Long.MIN_VALUE;
    double anterior;   // mediana de la ventana en marcha anterior (0 si no hay)

    synchronized String add(long ms, float yI, float yD, float pI, float pD, double v, boolean napOn, double vol, double desv, File dir) {
        if (ms - ultimoMs < 500) return null;
        ultimoMs = ms;
        double centro = (yI + yD) / 2.0, ancho = yD - yI;
        log.append(String.format(Locale.ROOT, "%d,%.1f,%d,%.2f,%.3f,%.3f,%.3f,%.2f,%.2f,%.3f,%.2f\n",
                ms, v, napOn ? 1 : 0, vol, desv, yI, yD, pI, pD, centro, ancho));
        if (dir != null && ms - guardadoMs >= 10_000) { guardadoMs = ms; guardar(dir); }
        if (motivo == null || !(napOn && v > V_MIN_KMH && Math.abs(vol) < (motivo == MARCHA ? VOLANTE_MARCHA : VOLANTE_MAX) && Math.min(pI, pD) > PROB_MIN
                && ancho > 2.5 && ancho < 4.5)) return null;
        final boolean marcha = motivo == MARCHA;
        if (marcha) {
            int viejas = 0;
            while (viejas < n && ms - colaMs[viejas] > CADUCA_MS) viejas++;
            if (viejas > 0) { n -= viejas; System.arraycopy(cola, viejas, cola, 0, n); System.arraycopy(colaMs, viejas, colaMs, 0, n); }
        }
        colaMs[n] = ms; cola[n++] = centro;
        if (n < (marcha ? MARCHA_S * 2 : cola.length)) return null;
        double[] c = Arrays.copyOf(cola, n); Arrays.sort(c);
        double med = c[n / 2], p10 = c[n / 10], p90 = c[n * 9 / 10];
        boolean bien = Math.abs(med) <= BIEN_M;
        if (marcha) {
            boolean repite = !bien && Math.abs(anterior) > BIEN_M && anterior * med > 0;
            bien = Math.abs(med) <= MAL_M && !repite;
        }
        String txt = String.format(Locale.ROOT, "centrado %s: centro del carril %+.0f cm (p10 %+.0f, p90 %+.0f) en %d s de recta, desvío %+.2f° → %s",
                marcha ? MARCHA : "tras " + motivo, med * 100, p10 * 100, p90 * 100, n / 2, desv, bien ? "BIEN" : "REVISAR");
        anterior = marcha ? med : 0;
        motivo = MARCHA; n = 0;
        return txt;
    }

    private void guardar(File dir) {
        final String s = log.toString(); log.setLength(0);
        new Thread(() -> {
            try {
                dir.mkdirs(); File f = new File(dir, "centrado.csv"); boolean head = !f.exists();
                try (FileWriter fw = new FileWriter(f, true)) {
                    if (head) fw.write("ms,v_kmh,nap,volante,desvio,y_izq,y_der,p_izq,p_der,centro,ancho\n");
                    fw.write(s);
                }
            } catch (Exception e) { System.out.println("PREXNAPCONTROL centrado sin guardar: " + e); }
        }, "nap-centrado-io").start();
    }
}
