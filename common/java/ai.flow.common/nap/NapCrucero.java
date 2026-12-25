package ai.flow.common.nap;

import java.util.Locale;

/** Crucero adaptativo, primera etapa: SOLO MIRA. Calcula la velocidad que pediría; no manda nada al coche. «yo marco la
 *  velocidad y PrexPilot la baja si el coche de delante frena o va más lento. En cuanto se pueda, vuelta a la que yo
 *  defina». Lo marcado por el conductor es el tope: nunca se pide más. Se activa por voz (PREX) o en Opciones. Ley y
 *  hueco: 4 m + 2,0 s. Apagado al arrancar. Puro, para probarlo en el PC. Cuando
 *  llegue a mandar, cruiseSetKph dejará de ser solo del conductor: habrá que separar sus toques de los nuestros. */
public final class NapCrucero {
    public static final double HUECO_S = 2.0, HUECO_M = 4, FRENO = 0.4, MIN_KPH = 30, PROB = 0.5;
    /** km/h por segundo: bajar deprisa, subir despacio. */
    static final double BAJA = 12, SUBE = 5;
    static final long S = 1_000_000_000L;
    /** Al perder al de delante se espera antes de subir: en curva o con un parpadeo de la cámara sigue ahí. */
    static final long ESPERA_NS = 2 * S, LEAD_VIVO_NS = S / 2;
    public static final int APAGADO = 0, SIN_CAMARA = 1, SIN_CRUCERO = 2, LIBRE = 3, SIGUE = 4, VUELVE = 5, FRENA = 6;
    static final String[] NOMBRES = {"apagado", "sin cámara", "sin crucero", "libre", "sigue", "vuelve", "frena tú"};

    public int estado = APAGADO;
    /** Velocidad marcada por el conductor y la que pediría PrexPilot, km/h. */
    public double marcada, pedida;
    /** Coche de delante filtrado (m, m/s); delante = hay uno fiable. */
    public double x, vl; public boolean delante;
    long camaraNs = Long.MIN_VALUE, leadNs = Long.MIN_VALUE, tickNs = Long.MIN_VALUE, frenaNs = Long.MIN_VALUE;
    private int seguidas;
    /** Margen para no ir arriba y abajo con el ruido de la cámara: se empieza a mover al pasarlo y se para al llegar. */
    static final double MARGEN_BAJA = 2, MARGEN_SUBE = 4;
    /** Con más de 1,5 s de hueco y el de delante yéndose, vuelve a subir con 2 km/h de diferencia (no 4) y pide como poco
     * su velocidad menos 2: menos rato lento con hueco y el mismo tiempo a menos de 1 s. */
    static final double RECUPERA_S = 1.5, MARGEN_RECUPERA = 2, RECUPERA_RESTA = 2;
    private int sentido;

    /** Cuando PrexPilot mueve la velocidad fijada, lo marcado por el conductor deja de ser cruiseSetKph.
     *  Tope = lo último que fijó el conductor con SU palanca: subir solo lo sube, bajar solo lo baja (lo nuestro no lo
     *  cambia). */
    public double tope;
    public boolean actua;
    private double topeAntes, fijadaAntes, ultimaFijada;
    /** Pulsación ligera que mandaría ahora para acercar la fijada a «pedida»: +1, −1 o 0. Una mueve 1 km/h; el segundo
     * toque de una pulsación larga va de −1 a −15 según lo que se sostenga, y por eso no se usa. */
    public static final double HOLGURA = 1.5;
    public int toque(double setKph) {
        if (estado == APAGADO || estado == SIN_CRUCERO || estado == SIN_CAMARA || setKph <= 0) return 0;
        double obj = Math.max(MIN_KPH, Math.min(marcada, pedida));
        if (setKph > obj + HOLGURA) return -1;
        if (setKph < obj - HOLGURA && setKph < marcada) return 1;
        return 0;
    }

    /** Cuánto le falta a la fijada para llegar al objetivo (km/h, ≥ 0): decide el ritmo de los toques. */
    public double falta(double setKph) {
        if (toque(setKph) == 0) return 0;
        return Math.abs(setKph - Math.max(MIN_KPH, Math.min(marcada, pedida)));
    }

    public boolean activo() { return estado != APAGADO; }
    public void activar(boolean on) {
        if (on == activo()) return;
        tope = topeAntes = fijadaAntes = ultimaFijada = 0;
        estado = on ? SIN_CAMARA : APAGADO;
        marcada = pedida = 0; delante = false; seguidas = 0;
        camaraNs = leadNs = tickNs = frenaNs = Long.MIN_VALUE; sentido = 0;
    }

    /** Cada imagen del modelo: probabilidad, distancia (m) y velocidad (m/s) del coche de delante; vEgo en m/s. */
    public void lead(long now, double p, double mx, double mv, double vEgo) {
        if (!activo()) return;
        double dt = camaraNs == Long.MIN_VALUE ? 0 : (now - camaraNs) / 1e9;
        camaraNs = now;
        if (!(p > PROB) || !(mx > 0) || Double.isInfinite(mx) || Double.isNaN(mv) || Double.isInfinite(mv)) { seguidas = 0; return; }
        double prev = x + (vl - vEgo) * dt;
        if (!delante || dt > 1 || Math.abs(mx - prev) > Math.max(8, 0.25 * prev)) {
            // Coche nuevo: uno más cerca vale ya; uno más lejos o recién visto, a la segunda imagen.
            boolean cerca = delante && mx < prev;
            if (!cerca && ++seguidas < 2) return;
            x = mx; vl = Math.max(0, mv);
        } else {
            double k = 1 - Math.exp(-dt / 1.0), kv = 1 - Math.exp(-dt / .4);
            x = prev + k * (mx - prev); vl += kv * (Math.max(0, mv) - vl);
        }
        seguidas = 0; delante = true; leadNs = now;
    }

    /** Retención medida en el coche de referencia (evals/retencion), m/s². */
    static double retencion(double kph) {
        double[] v = {0, 5, 10, 30, 70, 90, 130}, r = {0, .4, 1.1, 1.4, 1.4, .5, .5};
        for (int i = 1; i < v.length; i++) if (kph <= v[i]) return r[i - 1] + (r[i] - r[i - 1]) * (kph - v[i - 1]) / (v[i] - v[i - 1]);
        return .5;
    }

    /** Modo rápido. Planea la bajada con 0,2 m/s² en vez de 0,4 (empieza el doble de lejos) y toca a 2/s desde el primer
     *  toque (NapLoop). Con 2.31: en el móvil es el modo normal, sin botón; en el PC, con -Dprex.crucero.rapido=true. */
    static final java.io.File RAPIDO_FLAG = new java.io.File("/sdcard/flowpilot/crucero-rapido");
    public static final double FRENO_RAPIDO = 0.2;
    private static volatile boolean rapido = new java.io.File("/sdcard").exists() || Boolean.getBoolean("prex.crucero.rapido");
    public static boolean rapido() { return rapido; }
    public static void rapido(boolean si) {
        rapido = si;
        try { if (si) RAPIDO_FLAG.createNewFile(); else RAPIDO_FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL crucero rápido: " + e); }
    }

    /** «PREX, distancia corta / media / larga». Media = 2,0 s, la de siempre. Se guarda en
     *  /sdcard/flowpilot/crucero-distancia (1, 2 o 3) y vale para los viajes siguientes. */
    public static final double[] HUECOS_S = {1.5, HUECO_S, 2.5};
    public static final String[] DISTANCIAS = {"corta", "media", "larga"};
    static final java.io.File DISTANCIA_FLAG = new java.io.File("/sdcard/flowpilot/crucero-distancia");
    private static volatile int distancia = leerDistancia();
    static int leerDistancia() {
        try { String t = new String(java.nio.file.Files.readAllBytes(DISTANCIA_FLAG.toPath())).trim(); int n = Integer.parseInt(t); return n >= 1 && n <= 3 ? n : 2; }
        catch (Exception e) { return 2; }
    }
    public static int distancia() { return distancia; }
    public static double huecoS() { return HUECOS_S[distancia - 1]; }
    /** nivel 1 corta, 2 media, 3 larga; otro número no cambia nada. Devuelve si lo ha aceptado. */
    public static boolean distancia(int nivel) {
        if (nivel < 1 || nivel > 3) return false;
        distancia = nivel;
        try { java.nio.file.Files.write(DISTANCIA_FLAG.toPath(), String.valueOf(nivel).getBytes()); } catch (Exception e) { System.out.println("PREXNAPCONTROL distancia: " + e); }
        return true;
    }

    static double ley(double x, double vl) {
        double d = x - (HUECO_M + huecoS() * vl), fr = rapido ? FRENO_RAPIDO : FRENO;
        return 3.6 * Math.max(0, vl + (d > 0 ? Math.min(Math.sqrt(2 * fr * d), .2 * d) : Math.max(-5 / 3.6, .1 * d)));
    }

    /** Cada ciclo. Devuelve true si cambia el estado. */
    public boolean tick(long now, boolean cruceroOn, double cruiseSetKph, double vEgo) { return tick(now, cruceroOn, cruiseSetKph, vEgo, 0, false); }

    /** kcToca: +1/−1 si el conductor acaba de mover la palanca (trama real), 0 si no. actua: PrexPilot mueve la fijada. */
    public boolean tick(long now, boolean cruceroOn, double setReal, double vEgo, int kcToca, boolean actua) {
        if (!activo()) return false;
        this.actua = actua;
        if (!cruceroOn || setReal <= 0) { if (tope > 0) { topeAntes = tope; fijadaAntes = ultimaFijada; } tope = 0; }
        else if (!actua) tope = setReal;
        else if (tope <= 0) {
            // Al reanudar tras frenar, el coche vuelve a la fijada que dejó el adaptativo (más baja que la del conductor).
            // Si reanuda justo ahí, su tope sigue siendo el de antes; si fija otra velocidad, esa es el tope.
            tope = topeAntes > setReal && Math.abs(setReal - fijadaAntes) < .5 ? topeAntes : setReal;
            topeAntes = 0;
        }
        else if (kcToca > 0) tope = Math.max(tope, setReal);
        else if (kcToca < 0) tope = Math.min(tope, setReal);
        if (cruceroOn && setReal > 0) ultimaFijada = setReal;
        double cruiseSetKph = actua && tope > 0 ? tope : setReal;
        double dt = tickNs == Long.MIN_VALUE ? 0 : Math.min(.1, (now - tickNs) / 1e9); tickNs = now;
        int antes = estado;
        if (!cruceroOn || cruiseSetKph <= 0) { estado = SIN_CRUCERO; marcada = pedida = 0; return estado != antes; }
        boolean nuevo = pedida == 0 || cruiseSetKph != marcada;
        double prevMarcada = marcada;
        marcada = cruiseSetKph;
        // Si el conductor la mueve: bajarla baja el tope; subirla solo levanta el tope, la subida va a su ritmo.
        if (nuevo) pedida = prevMarcada == 0 || pedida == prevMarcada ? marcada : Math.min(pedida, marcada);
        if (camaraNs == Long.MIN_VALUE || now - camaraNs > LEAD_VIVO_NS * 2) {   // sin imágenes no se sabe nada: ni baja ni sube
            delante = false; estado = SIN_CAMARA; return estado != antes;
        }
        long sinLead = leadNs == Long.MIN_VALUE ? Long.MAX_VALUE : now - leadNs;
        if (sinLead > ESPERA_NS) delante = false;
        double quiere = delante ? Math.min(marcada, ley(x, vl)) : marcada;
        boolean recupera = delante && x > RECUPERA_S * Math.max(1, vEgo) && vl > vEgo + .3;
        if (recupera) quiere = Math.max(quiere, Math.min(marcada, vl * 3.6 - RECUPERA_RESTA));
        quiere = Math.max(Math.min(MIN_KPH, marcada), quiere);
        if (quiere <= pedida - MARGEN_BAJA) sentido = -1;
        else if (quiere >= pedida + (recupera ? MARGEN_RECUPERA : MARGEN_SUBE) || !delante) sentido = 1;
        else if (sentido < 0 ? quiere >= pedida : quiere <= pedida) sentido = 0;
        if (sentido < 0) pedida = Math.max(quiere, pedida - BAJA * dt);
        else if (sentido > 0 && quiere > pedida && (sinLead <= LEAD_VIVO_NS || !delante)) pedida = Math.min(quiere, pedida + SUBE * dt);
        // ¿Basta con soltar el acelerador? Si no, frena el conductor (el crucero de serie no frena).
        if (delante && sinLead <= LEAD_VIVO_NS) {
            double cierre = Math.max(0, vEgo - vl);
            // Cerca pero alejándose (va más de 1 m/s más rápido) no es «frena tú».
            boolean seAleja = vl > vEgo + 1;
            if (vEgo > 3 && ((x / vEgo < .8 && !seAleja) || cierre * cierre / (2 * Math.max(.5, x - 5)) > retencion(vEgo * 3.6) + .4)) frenaNs = now;
            // El crucero no baja de 30: si el de delante va a menos (semáforo, retención), avisar ya y no al tenerlo encima.
            if (cierre > 1 && ley(x, vl) < MIN_KPH - 2) frenaNs = now;
        }
        if (frenaNs != Long.MIN_VALUE && now - frenaNs < S) estado = FRENA;
        else if (pedida >= marcada - .5) estado = LIBRE;
        else estado = delante ? SIGUE : VUELVE;
        return estado != antes;
    }

    /** Para la pantalla; null si está apagado. */
    public String texto() {
        switch (estado) {
            case APAGADO: return null;
            case SIN_CAMARA: return (actua ? "CRUCERO" : "CRUCERO solo mira") + " · sin cámara";
            case SIN_CRUCERO: return (actua ? "CRUCERO" : "CRUCERO solo mira") + " · marca tu velocidad";
            case LIBRE: return String.format(Locale.ROOT, "%s · %.0f", actua ? "CRUCERO" : "CRUCERO solo mira", marcada);
            case FRENA: return String.format(Locale.ROOT, "%s · FRENA TÚ · %.0f de %.0f", actua ? "CRUCERO" : "CRUCERO solo mira", pedida, marcada);
            case SIGUE: return String.format(Locale.ROOT, actua ? "CRUCERO · siguiendo a %.0f de %.0f" : "CRUCERO solo mira · bajaría a %.0f de %.0f", pedida, marcada);
            default: return String.format(Locale.ROOT, actua ? "CRUCERO · volviendo a %.0f (%.0f)" : "CRUCERO solo mira · volvería a %.0f (%.0f)", marcada, pedida);
        }
    }
    public String nombre() { return NOMBRES[estado]; }
}
