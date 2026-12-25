package ai.flow.common;

/** «El móvil no carga». El USB-C puede pasar datos mientras el P30 da corriente a la panda en vez de recibirla. Con
 * CAN y sin carga durante AVISO_MS, aviso en pantalla mientras dure y una frase por episodio, nunca con NAP
 * enganchado (espera a que suelte). El episodio acaba cuando vuelve a cargar FIN_MS seguidos o se va el CAN. */
public final class ChargeWatch {
    public static final long AVISO_MS = 60_000L, FIN_MS = 10_000L;
    /** Números de evento únicos (EventosTest): NapWakeAudio los distingue por el número. */
    public static final int EV_SIN_CARGA = 42, EV_BATERIA = 43, EV_BATERIA_CASI = 44;
    /** Solo voz, sin pitido. Al 10 % una vez (espera a que NAP suelte); al 5 % siempre. Se rearma al cargar o al pasar
     *  del 15 %. */
    public static final int BATERIA_AVISO = 10, BATERIA_CASI = 5;
    private int bateriaDicha = 101;
    private long sinCargaDesde = -1, cargandoDesde = -1;
    private boolean dicho;
    /** Aviso en pantalla. */
    public boolean activo;

    /** Cada pocos segundos. Devuelve true cuando toca decir la frase (una vez por episodio). */
    public boolean update(boolean canOk, boolean cargando, boolean napEnganchado, long ahoraMs) {
        if (!canOk) { reset(); return false; }
        if (cargando) {
            sinCargaDesde = -1;
            if (cargandoDesde < 0) cargandoDesde = ahoraMs;
            if (ahoraMs - cargandoDesde >= FIN_MS) reset();
            return false;
        }
        cargandoDesde = -1;
        if (sinCargaDesde < 0) sinCargaDesde = ahoraMs;
        activo = ahoraMs - sinCargaDesde >= AVISO_MS;
        if (activo && !dicho && !napEnganchado) { dicho = true; return true; }
        return false;
    }

    /** Cada pocos segundos: % de batería (−1 = no se sabe). Devuelve EV_BATERIA, EV_BATERIA_CASI o 0. */
    public int bateria(int pct, boolean cargando, boolean napEnganchado) {
        if (pct < 0) return 0;
        if (cargando || pct > BATERIA_AVISO + 5) { bateriaDicha = 101; return 0; }
        if (pct <= BATERIA_CASI && bateriaDicha > BATERIA_CASI) { bateriaDicha = BATERIA_CASI; return EV_BATERIA_CASI; }
        if (pct <= BATERIA_AVISO && bateriaDicha > BATERIA_AVISO && !napEnganchado) { bateriaDicha = BATERIA_AVISO; return EV_BATERIA; }
        return 0;
    }

    private void reset() { sinCargaDesde = -1; cargandoDesde = -1; dicho = false; activo = false; }
}
