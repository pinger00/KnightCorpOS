package ai.flow.common.nap;

/** Calor y planes con NAP (punto 3). NAP exige ≥ 16 planes/s; la política térmica de prueba (TrialThermalPolicy)
 *  bajaba el modelo a 12/10/7 fps desde 40 °C, y eso con NAP enganchado es una caída a ciegas. Con NAP despierto
 *  (despertando, listo o enganchado) no hay degradación: el modelo va a tope. A cambio:
 *   - AVISO_C (43 °C de batería): aviso al conductor (una vez; se rearma por debajo de AVISO_FIN_C);
 *   - SOLTAR_C (44 °C, la pausa de siempre) o Android en estado ≥ 3 (severo): evento de sistema como el «overheat» de
 *     NAP (NO_ENTRY + SOFT_DISABLE): avisa 3 s y suelta limpio; después ya se puede pausar el modelo. Se quita por
 *     debajo de SOLTAR_FIN_C (41 °C, la salida de la pausa) y Android < 3.
 *   - planes/s ≤ planesAviso durante 2 s seguidos estando enganchado: aviso antes de que NAP suelte (< 16).
 *  Una temperatura ilegible cuenta como caliente (lo mismo hace la política: pausa). */
public final class NapThermal {
    public static final double AVISO_C = 43, AVISO_FIN_C = 42, SOLTAR_C = 44, SOLTAR_FIN_C = 41;
    public static final int ANDROID_SOLTAR = 3;
    /** Aviso de ritmo: un plan/s por encima del mínimo de NapLoop (17 con el 16 de NAP). */
    public final int planesAviso;
    public NapThermal() { this(17); }
    public NapThermal(int planesAviso) { this.planesAviso = planesAviso; }
    static final long PLANES_AVISO_NS = 2_000_000_000L;
    /** Eventos para el aviso (mismo canal que NapWake; números aparte). */
    public static final int EV_AVISO_CALOR = 10, EV_SOLTAR_CALOR = 11, EV_AVISO_PLANES = 12;

    public boolean hot, warm;
    boolean warmWarned, hotWarned, seen;
    public boolean plansWarned;
    long lowSince = -1;

    /** Cada lectura de temperatura (batería °C, PowerManager.getCurrentThermalStatus). */
    public void temperature(double c, int android) {
        boolean valid = Double.isFinite(c) && c >= -20 && c <= 80;
        seen = true;
        if (!valid || c >= SOLTAR_C || android >= ANDROID_SOLTAR) hot = true;
        else if (c < SOLTAR_FIN_C && android < ANDROID_SOLTAR) hot = false;
        if (valid && c >= AVISO_C) warm = true;
        else if (!valid || c < AVISO_FIN_C) warm = !valid;
        if (!warm) warmWarned = false;
        if (!hot) hotWarned = false;
    }

    /** Eventos de sistema para NapControl (0 o SYS_FAULT). Sin ninguna lectura aún: nada (el arranque no espera). */
    public int sys() { return seen && hot ? NapControl.SYS_FAULT : 0; }

    /** Cada ciclo: el aviso que toca dar ahora (o 0). */
    public int tick(long nowNs, boolean enabled, int plansPerS) {
        if (!enabled) { lowSince = -1; plansWarned = false; return 0; }
        if (seen && hot && !hotWarned) { hotWarned = true; warmWarned = true; return EV_SOLTAR_CALOR; }
        if (seen && warm && !warmWarned) { warmWarned = true; return EV_AVISO_CALOR; }
        if (plansPerS <= planesAviso) {
            if (lowSince < 0) lowSince = nowNs;
            if (!plansWarned && nowNs - lowSince >= PLANES_AVISO_NS) { plansWarned = true; return EV_AVISO_PLANES; }
        } else { lowSince = -1; plansWarned = false; }
        return 0;
    }
}
