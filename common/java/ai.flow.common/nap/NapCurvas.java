package ai.flow.common.nap;

import java.io.File;
import java.io.FileWriter;
import java.util.Locale;

/** Límite de velocidad por curvas, EN SOMBRA. Con la trayectoria del modelo (33 puntos, 10 s) calcula a qué velocidad
 *  habría que ir AHORA para no pasar de A_LAT en ninguna curva de los próximos ~6 s, frenando como mucho DECEL hasta
 *  llegar. Solo registra (curvas.csv): no toca el crucero. Validado con el plan grabado (curvas de 23–31 km/h a 2 m/s²;
 *  el conductor iba a 33–45 con 3,5–5,8 m/s²). */
public final class NapCurvas {
    static final File FLAG = new File("/sdcard/flowpilot/curvas-sombra");
    static final double A_LAT = 2.0, DECEL = 1.5;
    static final int W = 15, PUNTOS = 26;   // T = 10·(i/32)²: i = 25 ≈ 6 s
    private static volatile boolean on = FLAG.exists();
    public static boolean activo() { return on; }
    public static void activar(boolean si) {
        on = si;
        try { if (si) FLAG.createNewFile(); else FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL curvas: " + e); }
    }

    /** km/h máximos ahora por las curvas que vienen (999 si no hay curva). plan = 33×15 medias (x 0, v 3, giro 14). */
    public static double limiteKmh(float[] plan) {
        double best = 999 / 3.6;
        for (int i = 1; i < PUNTOS; i++) {
            double v = Math.max(plan[i * W + 3], 5), k = Math.abs(plan[i * W + 14]) / v;
            if (k < 1e-4 || Double.isNaN(k)) continue;
            double vl = Math.sqrt(A_LAT / k), x = Math.max(plan[i * W], 0);
            best = Math.min(best, Math.sqrt(vl * vl + 2 * DECEL * x));
        }
        return best * 3.6;
    }

    private final StringBuilder log = new StringBuilder();
    private long ultimoMs, guardadoMs;

    /** Hilo de NapLoop, con cada plan nuevo (como mucho 5 filas/s). */
    void plan(float[] plan, double vEgo, double fijadaKmh, boolean crucero, File dir) {
        if (!on) return;
        long ms = System.currentTimeMillis();
        if (ms - ultimoMs < 200) return;
        ultimoMs = ms;
        log.append(String.format(Locale.ROOT, "%d,%.1f,%.0f,%.1f,%.0f,%d\n", ms, vEgo * 3.6, limiteKmh(plan),
                Math.abs(vEgo * plan[14]), fijadaKmh, crucero ? 1 : 0));
        if (ms - guardadoMs < 10_000) return;
        guardadoMs = ms;
        final String s = log.toString(); log.setLength(0);
        new Thread(() -> {
            try {
                dir.mkdirs(); File f = new File(dir, "curvas.csv"); boolean head = !f.exists();
                try (FileWriter fw = new FileWriter(f, true)) { if (head) fw.write("ms,v_kmh,limite_curva_kmh,lat_ahora,fijada,crucero\n"); fw.write(s); }
            } catch (Exception e) { System.out.println("PREXNAPCONTROL curvas sin guardar: " + e); }
        }, "nap-curvas-io").start();
    }
}
