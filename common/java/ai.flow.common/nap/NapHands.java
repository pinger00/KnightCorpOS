package ai.flow.common.nap;

/** Manos en el volante sin monitor de conductor.
 * Con la dirección de NAP activa (latActive), «sin manos» = |par en la barra de torsión| < 0,3 Nm durante 5 s seguidos. El tiempo cuenta desde
 * la última vez que hubo ≥ 0,3 Nm: 30 s → aviso en pantalla y pitido suave; 45 s → aviso sonoro con voz; 60 s → bajar el crucero SIN soltar la
 * dirección: una pulsación de la palanca hacia abajo (DN_1ST, 0x45) cada 2 s mientras el crucero esté por encima de 40 km/h.
 * Por debajo de 5 km/h no cuenta (parado en el semáforo no tiene sentido); al arrancar empieza de cero. «Bajando el crucero» solo se anuncia si
 * se puede bajar (crucero activo y > 40 km/h); si no, a los 60 s repite el de voz. Cualquier ≥ 0,3 Nm lo reinicia todo. No es de NAP: va aparte
 * de NapControl para no tocar la paridad.
 * Umbral sin medir con NAP girando (la barra de torsión mide sobre todo al conductor). */
public final class NapHands {
    public static final double HANDS_NM = 0.3, MIN_CRUISE_KPH = 40, MIN_KPH = 5;
    static final long S = 1_000_000_000L;
    public static final long OFF_NS = 5 * S, SCREEN_NS = 30 * S, VOICE_NS = 45 * S, SLOW_NS = 60 * S, SLOW_EVERY_NS = 2 * S;
    public static final int EV_MANOS_PANTALLA = 20, EV_MANOS_VOZ = 21, EV_MANOS_BAJA = 22, EV_MANOS_OK = 23;
    public static final int NADA = 0, SIN_MANOS = 1, PANTALLA = 2, VOZ = 3, BAJANDO = 4;

    public int level = NADA;
    long lastHandsNs = Long.MIN_VALUE, lastPressNs = Long.MIN_VALUE;
    /** Toca pulsar la palanca hacia abajo (NapLoop la manda en su hueco y llama a pressed). */
    public boolean downDue;
    public int presses;
    /** Anunciado en este episodio que baja el crucero. */
    public boolean lowering;

    public int tick(long nowNs, boolean latActive, double torqueNm, boolean cruiseEnabled, double cruiseSetKph, double vKph) {
        downDue = false;
        if (!latActive || vKph < MIN_KPH) { boolean was = level >= PANTALLA; reset(nowNs); return was ? EV_MANOS_OK : 0; }
        if (lastHandsNs == Long.MIN_VALUE || Math.abs(torqueNm) >= HANDS_NM) {
            boolean was = level >= PANTALLA; reset(nowNs); return was ? EV_MANOS_OK : 0;
        }
        long off = nowNs - lastHandsNs;
        int ev = 0;
        boolean canLower = cruiseEnabled && cruiseSetKph > MIN_CRUISE_KPH;
        int l = off >= SLOW_NS ? BAJANDO : off >= VOICE_NS ? VOZ : off >= SCREEN_NS ? PANTALLA : off >= OFF_NS ? SIN_MANOS : NADA;
        if (l > level) {
            ev = l == BAJANDO ? EV_MANOS_VOZ : l == VOZ ? EV_MANOS_VOZ : l == PANTALLA ? EV_MANOS_PANTALLA : 0;
            level = l;
        }
        if (level == BAJANDO && canLower && !lowering) { lowering = true; ev = EV_MANOS_BAJA; }
        if (level == BAJANDO && canLower
                && (lastPressNs == Long.MIN_VALUE || nowNs - lastPressNs >= SLOW_EVERY_NS)) downDue = true;
        return ev;
    }

    public void pressed(long nowNs) { lastPressNs = nowNs; presses++; downDue = false; }

    void reset(long nowNs) { lastHandsNs = nowNs; level = NADA; lastPressNs = Long.MIN_VALUE; downDue = false; lowering = false; }

    /** Segundos sin manos (0 si las hay). */
    public double offSeconds(long nowNs) { return level == NADA || lastHandsNs == Long.MIN_VALUE ? 0 : (nowNs - lastHandsNs) / 1e9; }
}
