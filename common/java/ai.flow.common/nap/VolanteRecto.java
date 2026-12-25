package ai.flow.common.nap;

/** El ángulo de volante para ir recto, medido SIN el giróscopo del móvil. Android cambia el sesgo del giro en marcha
 * (hasta 0,5 °/s) y paramsd, que aprende el desvío con ese giro, se iría hasta 1°. Aquí la curvatura sale del rumbo
 * GPS: ventanas de 4–6 s entre fijos GPS seguidos (huecos < 1,6 s) a más de 50 km/h con precisión < 10 m;
 * κ = Δrumbo / Δt / v; volante medio por CAN en la ventana; con |κ| < 0,002 se ajusta volante = a + b·κ. a (° de
 * volante, + = izquierda, convenio NAP) es el desvío para paramsd. Listo con MIN_VENTANAS, pendiente plausible (SR·L ≈
 * 2256 °·m; medido −2300…−2860 con GPS) y error típico pequeño. Puro, para probarlo en el PC. */
public final class VolanteRecto {
    static final double V_MIN = 50 / 3.6, PRECISION_MAX = 10, HUECO_MAX_S = 1.6, VENTANA_MIN_S = 4, VENTANA_MAX_S = 6;
    static final double K_MAX = 0.002, B_MIN = -3300, B_MAX = -1700, A_MAX = 1.5, ET_MAX = 0.08;
    public static final int MIN_VENTANAS = 50;
    /** Sin bastantes rectas en este tiempo, se abandona (no se aplica nada). */
    public static final double PLAZO_S = 40 * 60;

    private double t0 = Double.NaN, tUlt, rumbo0, rumboUlt;
    private double winSum, winVSum, pendSum, pendVSum; private int winN, pendN;
    private final double[] ks = new double[4096], ys = new double[4096];
    private int n;
    private double inicio = Double.NaN;
    private double a = Double.NaN, b = Double.NaN, et = Double.NaN;

    /** Cada ciclo de control: volante por CAN (°, + = izquierda) y velocidad (m/s). */
    public void volante(double t, double volanteDeg, double vMps) {
        if (Double.isNaN(inicio)) inicio = t;
        if (Double.isNaN(t0) || vMps <= 10) return;
        pendSum += volanteDeg; pendVSum += vMps; pendN++;
    }

    /** Cada fijo GPS nuevo: rumbo (°, como Android: + horario) y precisión (m); v por CAN (m/s). */
    public void fijo(double t, double rumboDeg, double precisionM, double vMps) {
        if (Double.isNaN(inicio)) inicio = t;
        boolean valido = Double.isFinite(rumboDeg) && precisionM < PRECISION_MAX && vMps > V_MIN;
        if (!Double.isNaN(t0) && valido && t - tUlt < HUECO_MAX_S && t - t0 <= VENTANA_MAX_S) {
            winSum += pendSum; winVSum += pendVSum; winN += pendN;
            pendSum = pendVSum = 0; pendN = 0;
            tUlt = t; rumboUlt = rumboDeg;
            return;
        }
        cerrar();
        if (valido) { t0 = tUlt = t; rumbo0 = rumboUlt = rumboDeg; } else t0 = Double.NaN;
        winSum = winVSum = pendSum = pendVSum = 0; winN = pendN = 0;
    }

    private void cerrar() {
        if (Double.isNaN(t0) || tUlt - t0 < VENTANA_MIN_S || winN < 3 || n >= ks.length) return;
        double dpsi = Math.toRadians(((rumboUlt - rumbo0 + 540) % 360 + 360) % 360 - 180);
        double v = winVSum / winN, k = dpsi / (tUlt - t0) / v;
        if (Math.abs(k) >= K_MAX) return;
        ks[n] = k; ys[n] = winSum / winN; n++;
        if (n >= MIN_VENTANAS) ajustar();
    }

    private void ajustar() {
        double mk = 0, my = 0;
        for (int i = 0; i < n; i++) { mk += ks[i]; my += ys[i]; }
        mk /= n; my /= n;
        double vk = 0, cov = 0;
        for (int i = 0; i < n; i++) { vk += (ks[i] - mk) * (ks[i] - mk); cov += (ks[i] - mk) * (ys[i] - my); }
        if (vk <= 0) return;
        b = cov / vk; a = my - b * mk;
        double ss = 0;
        for (int i = 0; i < n; i++) { double r = ys[i] - a - b * ks[i]; ss += r * r; }
        double s2 = ss / Math.max(1, n - 2);
        et = Math.sqrt(s2 * (1.0 / n + mk * mk / vk));
    }

    public int ventanas() { return n; }
    public double desvioDeg() { return a; }
    public double pendiente() { return b; }
    public double errorTipicoDeg() { return et; }
    /** Medida fiable para aplicar. */
    public boolean listo() {
        return n >= MIN_VENTANAS && Double.isFinite(a) && b >= B_MIN && b <= B_MAX && Math.abs(a) <= A_MAX && et <= ET_MAX;
    }
    /** Pasado el plazo sin una medida fiable. */
    public boolean agotado(double t) { return !Double.isNaN(inicio) && t - inicio > PLAZO_S && !listo(); }
}
