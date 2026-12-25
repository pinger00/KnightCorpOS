package ai.flow.modeld;

import java.io.File;

/** El rodar del P30 en el soporte (giro sobre el eje de la cámara) cambia de un viaje a otro (−0,3…+5,3°) y la
 * calibración no lo ve: como la de openpilot, saca cabeceo y giro del movimiento y el rodar se queda fijo (0,28°). Con
 * el modelo 0.11.1, 1° de rodar mueve 2,5–3 cm la posición en el carril (evals/rodar). La gravedad de Android lo mide:
 * aquí se promedia en rectas y se resta del rodar de calibración.
 *
 * Signo (comprobado con la misma geometría que Preprocess.getWrapMatrix, evals/rodar/signo.py): con el lado derecho
 * del móvil δ más bajo, el rodar de calibración correcto es −δ. Referencia REF_DEG: el rodar de gravedad con el que
 * la cámara ve el coche centrado de media en 19 viajes (incluye la pendiente lateral de la calzada). Apagado
 * salvo con /sdcard/flowpilot/rodar-gravedad (Opciones). */
public final class RodarGravedad {
    public static final File FLAG = new File("/sdcard/flowpilot/rodar-gravedad");
    private static volatile boolean on = FLAG.exists() || Boolean.getBoolean("prex.rodar");
    public static boolean activo() { return on; }
    public static void activar(boolean si) {
        on = si;
        try { if (si) FLAG.createNewFile(); else FLAG.delete(); } catch (Exception e) { System.out.println("PREXPILOT rodar: " + e); }
    }

    public static final double REF_DEG = 1.5, MAX_CORR_DEG = 6.0;
    /** 100 muestras válidas (no tienen por qué ser seguidas: solo cuentan las de recta) antes de corregir. Hasta VENTANA es
     *  la media de todas; después, filtro exponencial de constante 1/VENTANA (~30 s de recta; 95 % de un cambio en ~90 s),
     *  no una ventana deslizante. */
    static final int MIN_MUESTRAS = 100, VENTANA = 300;
    private double media = Double.NaN;
    private int n;

    /** Rodar del móvil en grados (+ = lado derecho más bajo) con la gravedad de Android (apunta hacia arriba) en ejes del
     *  móvil, apaisado con la cámara trasera mirando adelante. NaN si no es fiable (no apaisado, aceleración rara). */
    public static double rodarDeg(float gx, float gy, float gz) {
        double norm = Math.sqrt((double) gx * gx + (double) gy * gy + (double) gz * gz);
        if (!(norm > 9.0 && norm < 10.6)) return Double.NaN;
        double r = Math.toDegrees(Math.atan2(gy, gx));
        if (r > 90) r -= 180; else if (r < -90) r += 180;   // apaisado al revés: x hacia abajo y la derecha es +y
        return Math.abs(r) <= 20 ? r : Double.NaN;
    }

    void muestra(double rodar) {
        if (Double.isNaN(rodar)) return;
        n++;
        media = Double.isNaN(media) ? rodar : media + (rodar - media) / Math.min(n, VENTANA);
    }
    public double mediaDeg() { return media; }
    public int muestras() { return n; }

    /** Lo que se suma al rodar de calibración (rad): 0 apagado o con menos de MIN_MUESTRAS. */
    public double correccionRad() {
        if (!on || n < MIN_MUESTRAS || Double.isNaN(media)) return 0;
        return -Math.toRadians(Math.max(-MAX_CORR_DEG, Math.min(MAX_CORR_DEG, media - REF_DEG)));
    }
}
