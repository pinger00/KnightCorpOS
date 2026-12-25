package ai.flow.common;

import java.io.File;

/** Qué modelo de conducción usa la app: openpilot 0.11.1, el de siempre, o Scarab (openpilot 1.0). Se elige en Ajustes >
 *  Opciones y vale al reabrir la app: cambiar de red en marcha mezclaría las memorias de los dos. Desde la 1.89 («desde
 *  parado») Scarab conduce igual que 0.11.1: mismo enganche, misma velocidad, mismo dormir. Ojo: en sombra pisó la línea
 *  central en dos curvas cerradas a menos de 55 km/h. Sin sus ficheros completos se usa 0.11.1. */
public final class ModeloElegido {
    static final File FLAG = new File("/sdcard/flowpilot/modelo-scarab");
    public static final String DIR = "/sdcard/flowpilot/selfdrive/assets/models/scarab/";
    /** Lo que vale en esta sesión. */
    public static final boolean SCARAB = FLAG.isFile() && disponible();
    /** Retraso lateral + trama + medio intervalo, como modeld de openpilot 1.0: lateral 0,1 + 0,2 + 0,075; longitudinal
     *  0,15 + 0,3 + 0,075 (esa orden no se usa). Sin sumar la edad del plan, igual que LAT_ACTION_T con 0.11.1. */
    public static final float[] ACTION_T = {0.375f, 0.525f};
    /** Posición de la orden lateral (m/s²) en la salida de la política de Scarab (evals/scarab-app/adaptar.py). */
    public static final int ACCION = 1147;

    public static boolean disponible() {
        return new File(DIR + "vision.mnn").length() > 40_000_000L && new File(DIR + "policy.mnn").length() > 90_000_000L;
    }
    public static boolean pedido() { return FLAG.isFile(); }
    public static void pedir(boolean scarab) {
        try { if (scarab) FLAG.createNewFile(); else FLAG.delete(); }
        catch (Exception e) { System.out.println("PREXPILOT: no se pudo guardar el modelo elegido: " + e); }
    }
    public static String nombre() { return SCARAB ? "Scarab" : "0.11.1"; }
    /** Título de la fila de Opciones: avisa si falta reabrir la app o si faltan los ficheros de Scarab. */
    public static String etiqueta() {
        if (pedido() && !disponible()) return "Modelo\nfalta";
        return pedido() == SCARAB ? "Modelo" : "Modelo\nreinicia";
    }
    private ModeloElegido() {}
}
