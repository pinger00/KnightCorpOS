package ai.flow.common.nap;

/** Cámara y modelo dormidos hasta que el conductor los pide. El CAN se sigue leyendo y pasando a PREX siempre.
 *
 *  DORMIDO ──doble tirón──▶ DESPERTANDO ──5 s seguidos con planes sanos──▶ LISTO ──2 min sin enganchar──▶ DORMIDO
 *                               └──30 s sin llegar a sano──▶ DORMIDO (aviso de fallo)
 *
 *  El tirón que despierta NO engancha: con el modelo apagado NAP ve «sin plan» (NO_ENTRY) y lo rechaza, y además deja
 *  su estado de crucero cogido (haría falta empujar y volver a tirar). Por eso al pasar a LISTO el lazo arranca un NAP
 *  nuevo, como si NAP se encendiera en ese momento, y el siguiente doble tirón engancha igual que en NAP.
 *  Los 5 s: al reanudar, el modelo reinicia su historia (24 imágenes a 0,2 s = 4,8 s); antes, el plan sale con huecos.
 *  Sano = plan de hace < 0,5 s y ≥ 16 planes en el último segundo (lo mismo que NAP exige para dejar enganchar). Con
 *  la sombra activada (/sdcard/flowpilot/nap-control) no duerme nunca y no se reinicia: el registro es continuo. Pura
 *  y sin Android, para probarla en el PC (evals/nap-control/NapWakeTest). */
public final class NapWake {
    public static final int DORMIDO = 0, DESPERTANDO = 1, LISTO = 2;
    public static final int EV_NINGUNO = 0, EV_DESPIERTA = 1, EV_LISTO = 2, EV_NO_LISTO = 3, EV_DUERME = 4;
    public static final long READY_NS = 5_000_000_000L, WAKE_TIMEOUT_NS = 30_000_000_000L,
            IDLE_SLEEP_NS = Long.getLong("prex.nap.dormir.s", 120L) * 1_000_000_000L;   // la propiedad, solo para pruebas en el PC
    static final String[] NAMES = {"dormido", "despertando", "listo"};

    boolean always;
    int state;
    long since, healthySince = -1, idleSince;
    int lastPulls;

    public NapWake(boolean always) { this.always = always; state = always ? LISTO : DORMIDO; }

    /** Botón SOMBRA en marcha: al activarla, despierto ya; al quitarla, sigue listo y se duerme a los 2 min si no se
     *  engancha (como al soltar). */
    public void setAlways(boolean on, long nowNs) {
        if (on == always) return;
        always = on;
        state = LISTO;
        idleSince = nowNs;
    }

    public int state() { return state; }
    public String name() { return NAMES[state]; }
    public boolean modelWanted() { return state != DORMIDO; }

    /** Cada ciclo de 10 ms. doublePulls: contador de dobles tirones de NapControl (aunque NAP los rechace). */
    public int tick(long nowNs, int doublePulls, boolean plansHealthy, boolean napEnabled) {
        boolean pulled = doublePulls != lastPulls;
        lastPulls = doublePulls;
        if (always) return EV_NINGUNO;
        switch (state) {
            case DORMIDO:
                if (pulled) { state = DESPERTANDO; since = nowNs; healthySince = -1; return EV_DESPIERTA; }
                return EV_NINGUNO;
            case DESPERTANDO:
                if (!plansHealthy) healthySince = -1;
                else if (healthySince < 0) healthySince = nowNs;
                if (healthySince >= 0 && nowNs - healthySince >= READY_NS) { state = LISTO; idleSince = nowNs; return EV_LISTO; }
                if (nowNs - since >= WAKE_TIMEOUT_NS) { state = DORMIDO; return EV_NO_LISTO; }
                return EV_NINGUNO;
            default:   // LISTO
                if (napEnabled || pulled) idleSince = nowNs;
                else if (nowNs - idleSince >= IDLE_SLEEP_NS) { state = DORMIDO; return EV_DUERME; }
                return EV_NINGUNO;
        }
    }
}
