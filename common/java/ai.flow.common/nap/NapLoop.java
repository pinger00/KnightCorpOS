package ai.flow.common.nap;

import ai.flow.common.NapLateral;
import ai.flow.common.PhoneImu;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

/** El lazo de control de NAP dentro de la app, a 100 Hz. En esta versión SOLO SOMBRA: NapDriver en modo SOMBRA no
 *  escribe nada en la panda (PandaRecorder la mantiene en SILENT y rechaza cualquier trama enviada). Entradas: el CAN
 *  que lee PandaRecorder (frame) y cada plan publicado del modelo (plan). Cada 10 ms: modeld (la desiredCurvature del
 *  último plan, NapLateral.plan) → card/selfdrived/controlsd/carcontroller (NapControl, con NapLateral.controlsTick)
 *  → tramas que NAP mandaría. Eventos de sistema como los de NAP (NO_ENTRY + SOFT_DISABLE): sin plan desde hace > 0,5
 *  s (commIssue: SubMaster
 *  alive = 10 / 20 Hz) o < 16 planes/s en el último segundo (modeldLagging/commIssueAvgFreq).
 *  Registro en DIR/<fecha>/ con el formato del oráculo (entradas.csv + salidas.jsonl) para comparar con NAP en el PC:
 *  control-app/referencia/oraculo.py --entradas. Registro solo con la sombra (/sdcard/flowpilot/nap-control); el lazo
 *  corre siempre para despertar el modelo con el doble tirón (NapWake, 1.50). */
public final class NapLoop {
    /** 1.50: el lazo corre siempre (decide cuándo despertar el modelo, NapWake). /sdcard/flowpilot/nap-apagado lo quita
     *  y vuelve a lo de antes: modelo siempre encendido, sin lazo. */
    public static final boolean ENABLED = !new File("/sdcard/flowpilot/nap-apagado").exists() || Boolean.getBoolean("prex.napcontrol");
    /** Sombra: modelo siempre encendido y registro para comparar con NAP. */
    static final File SHADOW_FLAG = new File("/sdcard/flowpilot/nap-control");
    /** Se cambia en marcha con el botón SOMBRA; el fichero la recuerda. */
    private static volatile boolean shadowWanted = SHADOW_FLAG.exists() || Boolean.getBoolean("prex.napcontrol");
    public static boolean shadow() { return shadowWanted; }
    /** Botón SOMBRA. La aplica el lazo en el siguiente ciclo en que NAP no esté enganchado. */
    public static void setShadow(boolean on) {
        shadowWanted = on;
        try { if (on) SHADOW_FLAG.createNewFile(); else SHADOW_FLAG.delete(); }
        catch (Exception e) { System.out.println("PREXNAPCONTROL no se pudo guardar la sombra: " + e); }
    }
    /** Sombra aplicada (puede ir un ciclo por detrás del botón, o más si NAP está enganchado). */
    public static boolean shadowActive() { NapLoop l = instance; return l != null && l.shadowNow; }
    private boolean shadowNow;
    private static final String NEW_SEGMENT = "\u0000nuevo";
    /** Avisos del despertar (NapWake.EV_*), desde el hilo del lazo: la app pone el sonido y despierta la cámara. */
    public interface Listener { void event(int ev); }
    public static volatile Listener listener;
    static final File DIR = new File(System.getProperty("prex.napcontrol.dir", "/sdcard/Download/prexpilot/nap-control"));
    static final int PLAN_FLOATS = NapLateral.IDX_N * NapLateral.PLAN_WIDTH;
    private volatile float accionScarab;
    static final long PLAN_ALIVE_NS = 500_000_000L, CYCLE_NS = 10_000_000L;
    /** Modelo con NAP despierto («reducir temperatura»): fps fijos desde que despierta, 0 = sin límite (como NAP: ≥ 16
     *  planes/s). Con límite, NAP suelta por debajo de AWAKE_FPS − 3 y avisa en AWAKE_FPS − 2 (a 10 fps una ventana de 3 s
     *  cuenta 29–30 planes = 9: el aviso en 9 saltaría solo): es el único punto en que la app se aparta de NAP (el aviso de
     *  ritmo lo genera la app; las tramas no cambian). /sdcard/flowpilot/nap-fps lo cambia (0 o 6–20; se lee al abrir la
     *  app). 10 por defecto desde 1.55: banco del P30 (15 min: GPU 46 frente a 54 °C, batería +9 frente a +12 °C, 0
     *  bajones) y simulación (autopista con y sin camiones y viento, igual de bien a 10 que a 20; curvas cerradas sin
     *  juzgar en el simulador). */
    static final float DEFAULT_AWAKE_FPS = 10f;
    public static final float AWAKE_FPS = readAwakeFps();
    static final int MIN_PLANS_PER_S = AWAKE_FPS > 0 ? Math.round(AWAKE_FPS) - 3 : 16;
    /** Ventana del ritmo: con límite, la media de 3 s (un hueco de más de 0,5 s sin plan sigue soltando como en NAP);
     *  sin límite, 1 s como antes. */
    static final long RATE_WINDOW_NS = AWAKE_FPS > 0 ? 3_000_000_000L : 1_000_000_000L;
    int plansPerS() { return (int) (planTimes.size() * 1_000_000_000L / RATE_WINDOW_NS); }
    static float readAwakeFps() {
        try {
            File f = new File("/sdcard/flowpilot/nap-fps");
            if (f.exists()) {
                float v = Float.parseFloat(new String(java.nio.file.Files.readAllBytes(f.toPath())).trim());
                if (v == 0 || (v >= 6 && v <= 20)) return v;
                System.out.println("PREXNAPCONTROL nap-fps fuera de rango (" + v + "): uso " + DEFAULT_AWAKE_FPS);
            }
        } catch (Exception e) { System.out.println("PREXNAPCONTROL nap-fps ilegible: " + e); }
        return DEFAULT_AWAKE_FPS;
    }

    private static NapLoop instance;
    private static volatile boolean disabled;

    // CAN recibido desde el último ciclo (PandaRecorder → lazo)
    private int[] fAddr = new int[4096], fBus = new int[4096]; private byte[][] fDat = new byte[4096][]; private int fN;
    private int[] gAddr = new int[4096], gBus = new int[4096]; private byte[][] gDat = new byte[4096][];
    private long framesDropped;
    // último plan sin consumir
    private float[] planBuf = new float[PLAN_FLOATS], planNext; private long planArrivalNs;

    // El centrado por líneas (1.67–1.74) se ha quitado: amplificaba el vaivén y no actuaba donde hacía falta.


    NapDriver driver = new NapDriver(null, NapDriver.Mode.SOMBRA);
    /** La panda por USB para el modo CONDUCIR (PandaRecorder la da al abrir la sesión y la quita al cerrarla). */
    private static volatile NapDriver.PandaIo pandaIo;
    /** La panda con la que se creó el NAP actual (null = sin panda). Si llega otra estando despierto, NAP nuevo con ella. */
    private NapDriver.PandaIo ioDelDriver;
    private static volatile String pandaSerial;
    public static void pandaAttached(NapDriver.PandaIo io, String serial) { pandaSerial = serial; pandaIo = io; }
    public static void pandaDetached(NapDriver.PandaIo io) { if (pandaIo == io) pandaIo = null; }
    volatile String armState = "sin panda";
    /** ¿Está NAP mandando a la panda ahora mismo? */
    public static boolean driving() { NapLoop l = instance; return l != null && l.driver.transmitting(); }
    public static String armText() { NapLoop l = instance; return l == null ? "" : l.armState; }

    /** NAP nuevo. CONDUCIR solo con la EPAS parcheada y verificada, armado a mano y la misma panda (NapArming); si no,
     *  SOMBRA. El anterior, si mandaba, pasa a SILENT. */
    private NapDriver newDriver() {
        driver.stop();
        olvidarToques();
        NapDriver.PandaIo io = pandaIo;
        ioDelDriver = io;
        String why = io == null ? "sin panda" : NapArming.blocked(NapArming.PATCH_RECORD, NapArming.ARM_FLAG, pandaSerial);
        armState = why == null ? "CONDUCIR" : why;
        note("NAP nuevo (" + ai.flow.common.ModeloElegido.nombre() + "): " + (why == null ? "CONDUCIR (transmite a la panda)" : "sombra (" + why + ")"));
        return why == null ? new NapDriver(io, NapDriver.Mode.CONDUCIR) : new NapDriver(null, NapDriver.Mode.SOMBRA);
    }
    /** Con los dos modelos igual: duerme a los 2 min sin enganchar. Las pausas por calor y por coche parado 3
     *  min siguen igual (TrialThermalGuard). */
    final NapWake wake = new NapWake(false);
    /** Relación de dirección de controlsd (la que NAP aprendería con paramsd). Por defecto 13,3, la medida en el coche
     *  de referencia; otro coche la pone en /sdcard/flowpilot/nap-relacion-direccion (un número, p. ej. 15.0). Los
     *  límites del carcontroller NO la usan: siguen con el modelo fijo de NAP, el que coincide con la seguridad de la
     *  panda. */
    public static final double STEER_RATIO = steerRatio();
    NapLateral lat = new NapLateral(STEER_RATIO);

    /** Paramsd de NAP (NapParams). Siempre aprende y se registra (DIR/paramsd.csv, 1 por segundo); se APLICA a la
     *  dirección como en NAP (angleOffsetDeg, roll, relación y rigidez en controlsd; inválido = NAP suelta,
     *  paramsdTemporaryError) solo con /sdcard/flowpilot/nap-paramsd. Sin él, NAP como hasta ahora (offset 0, roll 0).
     *  Motivo NAP fue 0,3–0,6 m descentrado en la autopista porque el coche pedía ±0,4–1,2° más de volante
     *  (bombeo/viento) que el port no aprendía. Giro: el del P30 alrededor de la vertical (PhoneImu), con su sesgo
     *  aprendido parado; roll: sin localizador, inválido (como NAP cuando locationd no lo da). */
    /** El crucero adaptativo MUEVE la velocidad fijada (toques ligeros de palanca, ±1 km/h, uno por segundo como mucho).
     *  Activarlo (voz u Opciones) ya actúa; solo mira únicamente con /sdcard/flowpilot/crucero-solo-mira. */
    static final File SOLO_MIRA_FLAG = new File("/sdcard/flowpilot/crucero-solo-mira");
    /** Botón «solo mira» de Opciones (2.08): calcula y registra los toques sin mandarlos. Vale al momento. */
    private static volatile boolean soloMira = SOLO_MIRA_FLAG.exists() || Boolean.getBoolean("prex.crucero.solomira");
    public static boolean cruceroSoloMira() { return soloMira; }
    public static void setCruceroSoloMira(boolean si) {
        soloMira = si;
        try { if (si) SOLO_MIRA_FLAG.createNewFile(); else SOLO_MIRA_FLAG.delete(); } catch (Exception e) { System.out.println("PREXNAPCONTROL solo mira: " + e); }
    }
    static final int TOQUE_CADA_FRAMES = 100, TOQUE_RAPIDO_FRAMES = 50, TOQUE_TRAS_KC_NS_S = 2;
    private long toqueFrame = -1_000_000L, kcPalancaNs = Long.MIN_VALUE; private int toqueUltimo, toquesEnviados;
    private long kcDirHastaNs = Long.MIN_VALUE; private int kcDir;
    /** Última trama de palanca imitada (adaptativo o NapHands): entre dos, al menos 1 s (100 ciclos). */
    private long imitadaFrame = -1_000_000L;
    /** toqueFrame e imitadaFrame cuentan en ciclos del NapControl, que con cada NAP nuevo (al despertar) vuelve a 0. Con
     *  los valores del NAP anterior (~150 000 tras 25 min) «frame − toqueFrame ≥ cada» no se cumplía hasta pasar el
     *  mismo tiempo: sin toques del adaptativo ni bajada por falta de manos. Con el NAP nuevo se olvidan. */
    void olvidarToques() { toqueFrame = -1_000_000L; imitadaFrame = -1_000_000L; toquePendDir = 0; }
    private long toqueEnviadoNs = Long.MIN_VALUE; private int toquePendDir, toquesSinEfecto, toquesConEfecto; private double toquePendSet;
    /** Motivo por el que el adaptativo dejó de tocar en este viaje (null = puede). */
    private volatile String cruceroBloqueo;
    /** El bloqueo por fallo del crucero dura todo el viaje; el de «5 toques sin efecto» se quita al volver a activar el
     *  adaptativo. */
    private volatile boolean cruceroBloqueoFallo;
    public static final int EV_CRUCERO_PARA = 39, EV_CRUCERO_ON = 40, EV_CRUCERO_OFF = 41;
    /** centrado. DESCENTRADO = sin corrección automática (pide reset/calibra); _AUTO = recalibra solo;
     *  VOLANTE_LISTO = la calibración acabó con NAP conduciendo (se aplica al soltar). 42–44 son de ChargeWatch. */
    public static final int EV_DESCENTRADO = 45, EV_DESCENTRADO_AUTO = 46, EV_VOLANTE_LISTO = 47;
    void bloquearCrucero(String porque) {
        cruceroBloqueo = porque; cruceroBloqueoFallo = porque.contains("fallo");
        note("crucero adaptativo: deja de mover la velocidad en este viaje (" + porque + ")");
        evento(EV_CRUCERO_PARA);
    }
    static final boolean PARAMSD_APPLIED = new File("/sdcard/flowpilot/nap-paramsd").exists() || Boolean.getBoolean("prex.paramsd");
    static final File PARAMSD_SAVED = new File("/sdcard/flowpilot/params/nap-paramsd.txt");
    /** Cada viaje EMPIEZA con el desvío de referencia, no con el último aprendido (el de la carretera anterior). paramsd
     * sigue aprendiendo en marcha y nap-paramsd.txt se sigue guardando (relación y diagnóstico). Referencia = la de «PREX,
     * calibra» (este fichero) o, sin él, VOLANTE_BUENO_DESVIO. */
    static final File VOLANTE_REF = new File("/sdcard/flowpilot/params/nap-volante-ref.txt");
    static final File VOLANTE_ULTIMO = new File("/sdcard/flowpilot/volante-ultimo");
    /** livePose angularVelocity std que se le da a paramsd (rad/s). */
    static final double YAW_STD = 0.01;
    /** paramsd con el giro del COCHE (0x20A ESP_yawRate) en vez del giróscopo del móvil, que Android recalibra en marcha.
     * Frente al rumbo GPS en 4 viajes: r 0,999, cero fijo +0,0040 rad/s parado, y el error del desvío baja de 1,52° a
     * 0,16° y de 0,68° a 0,28° (evals/paramsd-can). Sin la trama vuelve al móvil; /sdcard/flowpilot/giro-movil fuerza el
     * móvil. */
    static final File GIRO_MOVIL = new File("/sdcard/flowpilot/giro-movil");
    static final double CERO_GIRO_COCHE = 0.0040;
    private double giroCocheSuma, cocheCero = CERO_GIRO_COCHE; private int giroCocheN; private boolean usaCoche, avisadoFuente;
    private final boolean forzarMovil = GIRO_MOVIL.exists();
    /** Sin localizador no hay roll: se le dice a paramsd «0 ± 1,4°» (válido, < ROLL_STD_MAX). Con roll libre la
     *  repetición daba roll > 10° en curvas de ciudad y la mitad más de tramos inválidos; el desfase aprendido
     *  en autopista sale igual (la pendiente lateral la absorbe el offset rápido). */
    static final double ROLL_STD = Math.toRadians(1.4);
    /** Desvío guardado/cargado como mucho ±3° (los reales del S85 rondan 1°); fuera de eso se empieza de 0. */
    static final double OFFSET_GUARDADO_MAX = 3.0;
    final NapParams params = loadParams();
    { params.minLearnSpeed = NapParams.LOW_ACTIVE_SPEED; }
    double gyroBiasRad; int poseCycles; long paramsSavedNs;
    /** Giro del móvil dudoso → paramsd no aprende hasta parar. Tras maniobras lentas a mucho volante el giroscopio (ya
     *  calibrado por Android) se queda con un error fijo de 0,7–4 °/s hasta pararse (y 16:58) y paramsd lo toma por
     *  volante descentrado: −11° (NAP no engancha) o −2° (en autopista empuja a la derecha). Dos pruebas: Android cambia
     *  su sesgo en marcha, o el giro no cuadra con el volante 3 s seguidos. */
    static final double GIRO_DUDOSO_SESGO = 0.003, GIRO_DUDOSO_RESIDUO = 0.03, GIRO_DUDOSO_VOLANTE = 5.0, BATALLA = 2.96;
    static final long GIRO_DUDOSO_NS = 3_000_000_000L;
    double sesgoAndroidParado = Double.NaN, residuoGiro, giroCrudo = Double.NaN; long residuoMalDesdeNs = Long.MIN_VALUE;
    boolean giroDudoso;
    final StringBuilder paramsLog = new StringBuilder();

    static NapParams loadParams() {
        double sr = STEER_RATIO, avg = 0;
        try {
            if (PARAMSD_SAVED.exists()) {
                String[] f = new String(java.nio.file.Files.readAllBytes(PARAMSD_SAVED.toPath())).trim().split("\\s+");
                double s = Double.parseDouble(f[0]), a = Double.parseDouble(f[1]);
                // retrieve_initial_vehicle_params: relación entre 0,5 y 2 veces la de CarParams; rigidez siempre 1
                if (s >= 0.5 * STEER_RATIO && s <= 2.0 * STEER_RATIO && Math.abs(a) < OFFSET_GUARDADO_MAX) { sr = s; avg = a; }
            }
        } catch (Exception e) { System.out.println("PREXNAPCONTROL paramsd guardado ilegible: " + e); }
        String ref = null;
        try { if (VOLANTE_REF.exists()) ref = new String(java.nio.file.Files.readAllBytes(VOLANTE_REF.toPath())); }
        catch (Exception e) { System.out.println("PREXNAPCONTROL referencia del volante ilegible: " + e); }
        double ini = desvioInicio(avg, ref, VOLANTE_ULTIMO.exists());
        System.out.println(String.format(Locale.ROOT, "PREXNAPCONTROL paramsd empieza: relación %.3f, desvío %+.3f° (último aprendido %+.3f°, referencia %s)",
                sr, ini, avg, ref == null ? "de fábrica" : ref.trim()));
        return new NapParams(STEER_RATIO, sr, 1.0, Math.toRadians(ini));
    }

    /** 2.16: desvío con el que empieza el viaje. Referencia válida (|a| < 3°) o la de fábrica; el último solo si se pide. */
    public static double desvioInicio(double ultimo, String refTexto, boolean usarUltimo) {
        if (usarUltimo) return ultimo;
        if (refTexto != null) {
            try { double r = Double.parseDouble(refTexto.trim()); if (Math.abs(r) < OFFSET_GUARDADO_MAX) return r; }
            catch (NumberFormatException e) { /* referencia rota → la de fábrica */ }
        }
        return VOLANTE_BUENO_DESVIO;
    }

    /** 2.10: botón de Opciones «Borrar aprendizaje del volante». Se hace en el hilo de NAP y solo sin NAP dirigiendo. */
    private static volatile boolean olvidarParams;
    public static void olvidarParamsd() { olvidarParams = true; }
    /** «PREX, reset» / «PREX, calibra» u Opciones → relación y desvío buenos (los de antes de ese viaje; en autopista el
     *  volante recto medido por GPS fue −0,3…+0,6°). Se aplica en cuanto NAP no dirige, como «Borrar». */
    public static final double VOLANTE_BUENO_RELACION = 13.529368, VOLANTE_BUENO_DESVIO = 0.117281;
    private static volatile boolean restaurarParams; private static volatile String restaurarPor = "";
    public static void restaurarParamsd(String por) { restaurarPor = por; restaurarParams = true; }
    /** 2.14 «PREX, calibra»: medir el volante para ir recto con CAN + rumbo GPS (VolanteRecto, sin el giróscopo) y, si
     *  la medida es fiable, ponerlo como desvío de paramsd en cuanto NAP no dirija (sin saltos del volante con NAP). */
    private static volatile boolean calibrarPedido; private static volatile String calibrarPor = "";
    public static void calibrarVolante(String por) { calibrarPor = por; calibrarPedido = true; }
    private VolanteRecto calibrando; private Object ultimoFijo; private int calibrandoAviso; private boolean listoAvisado;
    /** Estado para la pantalla/PREX: null sin calibración en marcha. */
    public static volatile String calibracionVolante;
    void calibracionTick(NapControl c, long now) {
        double t = now / 1e9;
        if (calibrarPedido) {
            calibrarPedido = false; calibrando = new VolanteRecto(); ultimoFijo = null; calibrandoAviso = 0; listoAvisado = false;
            calibracionVolante = "Calibrando el volante: conduce recto a más de 50 km/h";
            note("calibración del volante iniciada (" + calibrarPor + "): CAN + rumbo GPS, sin giróscopo");
            rechazo(now, "Calibrando el volante", "conduce recto a más de 50 km/h unos minutos");
        }
        VolanteRecto v = calibrando;
        if (v == null) return;
        v.volante(t, c.steeringAngleDeg, c.vEgo);
        ai.flow.common.PhoneSpeed.Fix f = ai.flow.common.PhoneSpeed.position();
        if (f != null && f != ultimoFijo) { ultimoFijo = f; v.fijo(t, f.bearingDeg, f.accuracyM, c.vEgo); }
        int pct = Math.min(99, 100 * v.ventanas() / VolanteRecto.MIN_VENTANAS);
        calibracionVolante = "Calibrando el volante " + pct + " %: conduce recto a más de 50 km/h";
        if (v.ventanas() / 10 > calibrandoAviso) { calibrandoAviso = v.ventanas() / 10; note(String.format(Locale.ROOT, "calibración del volante: %d tramos rectos, %+.2f° ±%.2f", v.ventanas(), v.desvioDeg(), v.errorTipicoDeg())); }
        // Lista con NAP conduciendo → se aplicará al soltar; una voz para que el conductor sepa que merece la pena soltar y volver a enganchar.
        if (v.listo() && c.enabled && !listoAvisado) { listoAvisado = true; note("calibración del volante lista con NAP conduciendo: se aplica al soltar"); evento(EV_VOLANTE_LISTO); }
        if (v.listo() && !c.enabled) {
            calibrando = null; calibracionVolante = null;
            double antes = params.angleOffsetDeg, a = v.desvioDeg();
            double sr = params.steerRatio >= 12.6 && params.steerRatio <= 14.4 ? params.steerRatio : VOLANTE_BUENO_RELACION;
            params.restaurar(sr, a);
            final String linea = String.format(Locale.ROOT, "%.6f %.6f\n", sr, a), refLinea = String.format(Locale.ROOT, "%.6f\n", a);
            Thread w = new Thread(() -> {
                try { PARAMSD_SAVED.getParentFile().mkdirs(); try (FileWriter fw = new FileWriter(PARAMSD_SAVED)) { fw.write(linea); }
                      try (FileWriter fw = new FileWriter(VOLANTE_REF)) { fw.write(refLinea); } }   // 2.16: referencia de los próximos viajes
                catch (Exception e) { System.out.println("PREXNAPCONTROL volante calibrado sin guardar: " + e); }
            }, "nap-paramsd-calibrado");
            w.setDaemon(true); w.start();
            note(String.format(Locale.ROOT, "calibración del volante LISTA: %+.2f° ±%.2f (%d tramos, pendiente %.0f); desvío %+.2f° → %+.2f°, relación %.2f",
                    a, v.errorTipicoDeg(), v.ventanas(), v.pendiente(), antes, a, sr));
            NapCentrado.tras("calibra");
            rechazo(now, "Volante calibrado", String.format(Locale.ROOT, "%+.2f° (antes %+.2f°)", a, antes));
        } else if (v.agotado(t)) {
            calibrando = null; calibracionVolante = null;
            note("calibración del volante SIN TERMINAR: " + v.ventanas() + " tramos rectos en 40 min; no se cambia nada");
            rechazo(now, "Calibración del volante sin terminar", "faltan rectas a más de 50 km/h");
        }
    }
    /** paramsd: carState cada ciclo (100 Hz); livePose y get_msg cada 5 (20 Hz). Lo que controlsd usa, en lat. */
    void paramsTick(NapControl c, long now) {
        if (olvidarParams && !c.enabled) {
            olvidarParams = false;
            params.olvidar(STEER_RATIO);
            boolean borrado = !PARAMSD_SAVED.exists() || PARAMSD_SAVED.delete();
            note("paramsd: aprendizaje del volante BORRADO desde Opciones (relación " + STEER_RATIO + ", desvío 0)" + (borrado ? "" : "; el fichero guardado no se pudo borrar"));
        }
        if (restaurarParams && !c.enabled) {
            restaurarParams = false; calibrando = null; calibracionVolante = null;   // el reset cancela una calibración en marcha
            double antes = params.angleOffsetDeg;
            params.restaurar(VOLANTE_BUENO_RELACION, VOLANTE_BUENO_DESVIO);
            final String bueno = String.format(Locale.ROOT, "%.6f %.6f\n", VOLANTE_BUENO_RELACION, VOLANTE_BUENO_DESVIO);
            Thread w = new Thread(() -> {
                try { PARAMSD_SAVED.getParentFile().mkdirs(); try (FileWriter fw = new FileWriter(PARAMSD_SAVED)) { fw.write(bueno); }
                      if (VOLANTE_REF.exists() && !VOLANTE_REF.delete()) System.out.println("PREXNAPCONTROL referencia del volante sin borrar"); }   // 2.16
                catch (Exception e) { System.out.println("PREXNAPCONTROL volante bueno sin guardar: " + e); }
            }, "nap-paramsd-bueno");
            w.setDaemon(true); w.start();
            note(String.format(Locale.ROOT, "paramsd: volante vuelto al valor bueno (%s): desvío %+.2f° → %+.2f°, relación %.2f",
                    restaurarPor, antes, VOLANTE_BUENO_DESVIO, VOLANTE_BUENO_RELACION));
            NapCentrado.tras("reset");
        }
        double t = now / 1e9;
        if (!forzarMovil && Double.isFinite(c.yawRateCan)) { giroCocheSuma += c.yawRateCan; giroCocheN++; }
        // 2.15: la guarda del giro del móvil solo cuenta cuando paramsd usa el móvil.
        params.inputsFresh = c.canValid && !c.canTimeout && (usaCoche || !giroDudoso);   // CAN congelado 11:08 → desvío −72°
        params.carState(t, (float) c.steeringAngleDeg, (float) c.vEgo);
        calibracionTick(c, now);
        if (++poseCycles < 5) return;
        poseCycles = 0;
        double r = PhoneImu.takeYawLeftRad();
        boolean ok = !Double.isNaN(r);
        if (ok && Math.abs(c.vEgo) < 0.01) gyroBiasRad += 0.02 * (r - gyroBiasRad);   // parado: ~2,5 s
        double yawDown = ok ? -(r - gyroBiasRad) : 0.0;   // marco del dispositivo de NAP: z hacia abajo
        boolean antes = usaCoche;
        usaCoche = giroCocheN >= 3;   // ≥ 3 de los 5 ciclos con la trama
        double giroCoche = Double.NaN;
        if (usaCoche) {
            giroCoche = giroCocheSuma / giroCocheN;
            // Parado, despacio (~100 s de parada) y entre +0,002 y +0,006: con 2,5 s cada semáforo daría un cero distinto y
            // el desvío medio frente al GPS empeoraría.
            if (Math.abs(c.vEgo) < 0.01) cocheCero = Math.max(0.002, Math.min(0.006, cocheCero + 0.0005 * (giroCoche - cocheCero)));
            yawDown = -(giroCoche - cocheCero); ok = true;
        }
        giroCocheSuma = 0; giroCocheN = 0;
        if (usaCoche != antes || !avisadoFuente) {
            avisadoFuente = true;
            note(usaCoche ? "paramsd: giro del COCHE (0x20A), cero " + String.format(Locale.ROOT, "%+.4f rad/s", cocheCero)
                          : "paramsd: giro del MÓVIL" + (forzarMovil ? " (forzado con giro-movil)" : " (sin trama 0x20A)"));
        }
        giroCrudo = PhoneImu.takeYawUncalLeftRad();
        double sesgoAndroid = PhoneImu.androidBiasLeftRad();
        boolean parado = Math.abs(c.vEgo) < 0.01;
        if (parado) {
            sesgoAndroidParado = sesgoAndroid; residuoMalDesdeNs = Long.MIN_VALUE;
            if (giroDudoso) { giroDudoso = false; note("giro del móvil: parado, paramsd vuelve a aprender"); }
        } else if (ok && !giroDudoso) {
            String por = null;
            if (Double.isFinite(sesgoAndroid) && Double.isFinite(sesgoAndroidParado) && Math.abs(sesgoAndroid - sesgoAndroidParado) > GIRO_DUDOSO_SESGO)
                por = String.format(Locale.ROOT, "Android ha cambiado su sesgo en marcha %+.1f °/s", Math.toDegrees(sesgoAndroid - sesgoAndroidParado));
            // Lo que el volante dice que gira el coche (bicicleta) contra lo que mide el móvil; un volante descentrado de
            // verdad 1° da < 0,01 rad/s a 110 km/h.
            residuoGiro = yawDown + c.vEgo * Math.tan(Math.toRadians(c.steeringAngleDeg) / params.steerRatio) / BATALLA;
            // En volante equivalente (≥ 5°): a 115 km/h el subviraje da 0,03–0,05 rad/s (2–3,5°) y no es que se mueva el
            // móvil.
            double equivalente = Math.toDegrees(Math.atan(Math.abs(residuoGiro) * BATALLA / Math.max(c.vEgo, 1)) * params.steerRatio);
            if (c.vEgo > 3 && Math.abs(c.steeringAngleDeg) < 30 && Math.abs(residuoGiro) > GIRO_DUDOSO_RESIDUO && equivalente > GIRO_DUDOSO_VOLANTE) {
                if (residuoMalDesdeNs == Long.MIN_VALUE) residuoMalDesdeNs = now;
                else if (now - residuoMalDesdeNs >= GIRO_DUDOSO_NS && por == null)
                    por = String.format(Locale.ROOT, "no cuadra con el volante %+.1f °/s durante 3 s", Math.toDegrees(residuoGiro));
            } else residuoMalDesdeNs = Long.MIN_VALUE;
            if (por != null) { giroDudoso = true; note("giro del móvil dudoso (" + por + "): paramsd deja de aprender hasta parar, desvío " + String.format(Locale.ROOT, "%.2f°", params.angleOffsetDeg)); }
        }
        params.livePose(t + 1e-6, yawDown, YAW_STD, ok, 0.0, ROLL_STD, true, true);
        params.publish();
        if (cycles % 100 < 5) paramsLog.append(String.format(Locale.ROOT, "%d,%.3f,%.2f,%.4f,%.4f,%.3f,%.3f,%.5f,%d,%d,%.5f,%.6f,%d,%.5f,%.6f,%d,%.5f,%d,%.5f\n",
                System.currentTimeMillis(), c.vEgo, c.steeringAngleDeg, params.steerRatio, params.stiffnessFactor, params.angleOffsetDeg,
                params.angleOffsetAverageDeg, params.rollRad, params.valid ? 1 : 0, params.sensorValid ? 1 : 0, yawDown, gyroBiasRad, PARAMSD_APPLIED ? 1 : 0,
                giroCrudo, PhoneImu.androidBiasLeftRad(), giroDudoso ? 1 : 0, giroCoche, usaCoche ? 1 : 0, cocheCero));
        if (now - paramsSavedNs > 60_000_000_000L) {   // NAP: LiveParametersV2 una vez por minuto
            paramsSavedNs = now;
            final String log = paramsLog.toString(); paramsLog.setLength(0);
            final String saved = params.valid && Math.abs(params.angleOffsetAverageDeg) < OFFSET_GUARDADO_MAX ? String.format(Locale.ROOT, "%.6f %.6f\n", params.steerRatio, params.angleOffsetAverageDeg) : null;
            Thread w = new Thread(() -> {
                try {
                    DIR.mkdirs();
                    File f = new File(DIR, "paramsd.csv"); boolean head = !f.exists();
                    try (FileWriter fw = new FileWriter(f, true)) {
                        if (head) fw.write("ms,v,volante_nap,relacion,rigidez,offset_deg,offset_medio_deg,roll_rad,valido,sensores,giro_z_abajo,sesgo_giro,aplicado,giro_crudo_izq,sesgo_android_izq,giro_dudoso,giro_coche_izq,usa_coche,cero_coche\n");
                        fw.write(log);
                    }
                    if (saved != null) { PARAMSD_SAVED.getParentFile().mkdirs(); try (FileWriter fw = new FileWriter(PARAMSD_SAVED)) { fw.write(saved); } }
                } catch (Exception e) { System.out.println("PREXNAPCONTROL paramsd sin guardar: " + e); }
            }, "nap-paramsd-io");
            w.setDaemon(true); w.setPriority(Thread.MIN_PRIORITY); w.start();
        }
    }

    /** controlsd lee el último liveParameters publicado. */
    void applyParams() {
        if (PARAMSD_APPLIED) lat.setLiveParameters(params.steerRatio, params.stiffnessFactor, params.angleOffsetDeg, params.rollRad);
    }

    static double steerRatio() {
        try {
            File f = new File("/sdcard/flowpilot/nap-relacion-direccion");
            if (f.exists()) {
                double v = Double.parseDouble(new String(java.nio.file.Files.readAllBytes(f.toPath())).trim().replace(',', '.'));
                if (v >= 8 && v <= 25) return v;
                System.out.println("PREXNAPCONTROL relación de dirección fuera de rango (" + v + "), uso 13,3");
            }
        } catch (Exception e) { System.out.println("PREXNAPCONTROL relación de dirección ilegible: " + e + "; uso 13,3"); }
        return 13.3;
    }
    final ArrayDeque<Long> planTimes = new ArrayDeque<>();
    long lastPlanNs = Long.MIN_VALUE, cycles, late, maxLateNs;
    boolean lastEnabled, faultNoted;
    int testPulls;
    final java.util.concurrent.atomic.AtomicInteger remotePulls = new java.util.concurrent.atomic.AtomicInteger();
    boolean firstPlanNoted, healthyNoted;
    static final File TEST_WAKE = new File("/sdcard/flowpilot/nap-despertar-prueba");
    volatile String status = "arrancando";
    private final ArrayDeque<String> out = new ArrayDeque<>();
    private Thread writer;

    public static synchronized NapLoop get() {
        if (!ENABLED || disabled) return null;
        if (instance == null) { instance = new NapLoop(); instance.start(); }
        return instance;
    }

    /** PandaRecorder, por cada trama recibida. */
    /** Límite del mapa del propio coche (0x2F8 UI_mppSpeedLimit = (byte6 & 31) × 5 km/h, 0 = sin dato, parpadea a 0 cada pocos
     *  segundos: se guarda el último ≠ 0). En la urbanización (30) el modelo no ve líneas (p ≈ 0,1), el conductor toma el control cada
     *  ~130 m y hay coches aparcados. (Lo usaba el centrado, quitado; queda como dato) */
    static volatile int limiteMapa; static volatile long limiteMapaNs;
    static final long LIMITE_VALIDO_NS = 30_000_000_000L;
    public static int limiteMapa() { return System.nanoTime() - limiteMapaNs < LIMITE_VALIDO_NS ? limiteMapa : 0; }

    public static void frame(int bus, int addr, byte[] data) {
        if (bus == 0 && addr == 0x2F8 && data != null && data.length >= 7) {
            int lim = (data[6] & 31) * 5;
            if (lim > 0) { limiteMapa = lim; limiteMapaNs = System.nanoTime(); }
        }
        NapLoop l = get(); if (l == null) return;
        synchronized (l) {
            if (l.fN == l.fAddr.length) { l.framesDropped++; return; }
            l.fAddr[l.fN] = addr; l.fBus[l.fN] = bus; l.fDat[l.fN] = data; l.fN++;
        }
    }

    /** Hilo del modelo, tras publicar un plan. */
    public static void plan(long arrivalNs, float[] policyOut) {
        NapLoop l = get(); if (l == null) return;
        synchronized (l) {
            float[] b = l.planNext == null ? l.planBuf : l.planNext;
            System.arraycopy(policyOut, 0, b, 0, PLAN_FLOATS);
            if (ai.flow.common.ModeloElegido.SCARAB) l.accionScarab = policyOut[ai.flow.common.ModeloElegido.ACCION];
            l.planNext = b; l.planArrivalNs = arrivalNs;
        }
    }

    /** Apaga el lazo para el resto de la sesión (nunca debe parar el modelo ni la grabación del CAN). */
    public static void disable(Throwable e) {
        if (disabled) return;
        disabled = true;
        System.out.println("PREXNAPCONTROL desactivado por error: " + e);
    }

    /** ¿Debe estar encendido el modelo? Sin lazo (apagado o roto) sí, como antes de 1.50. */
    public static boolean modelWanted() {
        NapLoop l = instance;
        return !ENABLED || disabled || l == null || l.wake.modelWanted();
    }

    /** Despertar pedido desde fuera (1.51: «prepara auto» por voz). Cuenta como el primer doble tirón: despierta y
     *  nada más. Estando listo, alarga los 2 min. */
    public static void remoteWake(String why) {
        NapLoop l = get(); if (l == null) return;
        l.remotePulls.incrementAndGet();
        note("despertar pedido por " + why);
    }

    /** Lo que DesireHelper lee de carState/carControl, publicado en cada ciclo para el hilo del modelo (punto 2). */
    public static final class Car {
        public final boolean leftBlinker, rightBlinker, steeringPressed, latActive; public final double steeringTorque, vEgo;
        Car(NapControl c) { leftBlinker = c.leftBlinker; rightBlinker = c.rightBlinker; steeringPressed = c.steeringPressed;
            latActive = c.latActive; steeringTorque = c.steeringTorque; vEgo = c.vEgo; }
    }
    private static volatile Car car;
    public static Car car() { return car; }

    /** Punto 3: temperatura desde TrialThermalGuard (cada 5 s). */
    private static volatile double thermalC = Double.NaN; private static volatile int thermalAndroid; private static volatile boolean thermalSeen;
    public static void thermal(double batteryC, int androidStatus) { thermalC = batteryC; thermalAndroid = androidStatus; thermalSeen = true; }
    final NapThermal therm = new NapThermal(MIN_PLANS_PER_S + 1);
    /** NAP despierto: el modelo va a AWAKE_FPS (0 = sin límite), sin los escalones térmicos (NapThermal). */
    public static boolean awake() {
        NapLoop l = instance;
        if (!ENABLED || disabled || l == null) return false;
        int w = l.wake.state();
        return w == NapWake.DESPERTANDO || w == NapWake.LISTO || l.lastEnabled;
    }
    /** NAP enganchado (o soltando): no se puede pausar el modelo todavía. */
    public static boolean holding() { NapLoop l = instance; return ENABLED && !disabled && l != null && l.lastEnabled; }

    final NapHands hands = new NapHands();
    /** NAP empieza a soltar (softDisable: 3 s de aviso). */
    public static final int EV_SOLTANDO = 32;
    /** La EPAS no obedece y no es porque el conductor agarre el volante (p. ej. parche perdido): NAP ya ha soltado. */
    public static final int EV_SIN_DIRECCION = 33;
    /** El crucero adaptativo ve que soltar el acelerador no basta: frena tú (sonido propio, no solo texto). */
    public static final int EV_FRENA = 34;
    /** NAP no engancha tras un doble tirón: el sonido de rechazo de NAP (refuse), el motivo en pantalla. */
    public static final int EV_RECHAZO = 35;
    /** Avisos no urgentes de la calibración, solo con voz. */
    public static final int EV_CAL_CALIBRANDO = 36, EV_CAL_LISTA = 37, EV_CAL_MAL = 38;
    static void evento(int ev) { Listener li = listener; if (li != null) try { li.event(ev); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); } }
    /** 1.96: calibración de la cámara (JavaCalibrator). null = lista; si no, el motivo. Sin calibrador (PC) no cuenta. */
    private static volatile String calMotivo; private static volatile boolean calInvalida, calPresente;
    public static String calibracionMotivo() { return calPresente ? calMotivo : null; }
    public static void calibracion(String motivo, boolean invalida) {
        String antes = calMotivo; boolean primera = !calPresente;
        calMotivo = motivo; calInvalida = invalida; calPresente = true;
        boolean malNueva = invalida && (antes == null || !antes.startsWith("Cámara mal"));
        if (primera || (antes == null) != (motivo == null) || malNueva)
            note("calibración de la cámara: " + (motivo == null ? "lista, NAP puede enganchar" : motivo));
        if (!primera && antes != null && motivo == null) evento(EV_CAL_LISTA);   // «cámara calibrada», una vez
        if (malNueva) evento(EV_CAL_MAL);
    }
    static final long FRENA_SONIDO_NS = 3_000_000_000L;
    private long frenaSonidoNs = Long.MIN_VALUE; private boolean frenaAntes;
    static final long SIN_DIRECCION_NS = 10_000_000_000L;
    long sinDireccionNs = Long.MIN_VALUE;
    int prevCtlState;
    private volatile String[] alertNow;
    /** Aviso para la pantalla (dos líneas) o null. Manda sobre los de la cámara. */
    public static String[] alert() { NapLoop l = instance; return l == null ? null : l.alertNow; }
    private int pullsVistos; private long rechazoPendNs, rechazoHastaNs;
    private volatile String[] rechazoTxt;
    private volatile String ccAvisoTxt; private long ccAvisoHastaNs; private NapControl ccAvisoDe; private int ccAvisoVisto;
    void rechazo(long now, String a, String b) {
        rechazoTxt = new String[]{a, b}; rechazoHastaNs = now + 5_000_000_000L; note("aviso: " + a + " — " + b);
        if ("NAP no engancha".equals(a)) {
            evento(EV_RECHAZO);   // 1.97: solo voz, la frase de la causa (rechazoVoz)
        }
    }
    /** La causa concreta y la frase que la dice. Lo que pasa en el tirón (agarrar fuerte) se mira desde el tirón, no 0,6
     *  s después. */
    private volatile String rechazoVoz;
    public static String rechazoVoz() { NapLoop l = instance; return l == null ? null : l.rechazoVoz; }
    private long kcSoltaNs = Long.MIN_VALUE; private String kcComo = "";
    private double manosDesdeTiron; private boolean sueltaDesdeTiron, planesMal;
    String porQueNo(NapControl c) {
        String[] r = causa(c); rechazoVoz = r[1]; return r[0];
    }
    /** «¿podrá revisar paramsd y cosas así?». Ya explicado en palabras: Gemma no interpreta números crudos. */
    String diagnosticoMirada(NapControl c) {
        java.util.List<String> d = new java.util.ArrayList<>();
        double off = params.angleOffsetDeg;
        if (!Double.isNaN(off) && Math.abs(off) >= 1.5)
            d.add(String.format(Locale.ROOT, "paramsd calcula el centro del volante desviado %.1f grados hacia la %s%s", Math.abs(off),
                    off < 0 ? "derecha" : "izquierda", PARAMSD_APPLIED ? " y lo está aplicando: puede tirar hacia ese lado" : " (no se aplica: no afecta)"));
        if (PARAMSD_APPLIED && !params.valid) d.add("paramsd no es válido: NAP espera a recalcular el centro del volante");
        if (giroDudoso) d.add("el giroscopio del móvil da error tras una maniobra lenta; se arregla parando un momento");
        if (calMotivo != null) d.add(calMotivo);
        if (therm.hot) d.add("el móvil está demasiado caliente");
        if (planesMal) d.add("el modelo va lento (pocas imágenes por segundo)");
        if (c.epasSueltaErr >= 0) d.add("la dirección del coche (EPAS) dejó de seguir a NAP");
        if (d.isEmpty()) d.add("ningún problema interno detectado");
        StringBuilder s = new StringBuilder();
        for (String x : d) { if (s.length() > 0) s.append(','); s.append('"').append(x.replace("\"", "'")).append('"'); }
        return s.toString();
    }

    String[] causa(NapControl c) {
        if (driver.fault != null) return new String[]{"La panda ha fallado: doble tirón para reintentar", "panda"};
        if (!driver.transmitting()) return "sin panda".equals(armState) ? new String[]{"Sin conexión con el coche (panda)", "panda"}
                : new String[]{"No conduce: " + armState, "noconduce"};
        if (calPresente && calMotivo != null) return new String[]{calMotivo, calInvalida ? "colocada" : "calibra"};
        if (c.canTimeout || !c.canValid) return new String[]{"Faltan datos del coche (CAN)", "panda"};
        if (!c.gearDrive) return new String[]{"Pon la marcha D", "marcha"};
        if (c.doorOpen) return new String[]{"Hay una puerta o el maletero abiertos", "puerta"};
        if (c.accFaulted) return new String[]{"El crucero del coche está en fallo", "crucero"};
        if (c.steerFaultPermanent) return new String[]{"La dirección no responde", "direccion"};
        if (manosDesdeTiron >= 3 || sueltaDesdeTiron) return new String[]{"Agarras el volante demasiado fuerte", "fuerza"};
        if (therm.hot) return new String[]{"Demasiado calor", "calor"};
        if (planesMal) return new String[]{"El modelo va lento", "lento"};
        if (PARAMSD_APPLIED && !params.valid) return new String[]{"NAP espera: recalculando el centro del volante", "noconduce"};
        if (c.vEgo > NapControl.MAX_CTRL_SPEED) return new String[]{"Demasiado rápido para NAP", "noconduce"};
        return new String[]{"NAP no lo ha aceptado", "noconduce"};
    }
    String[] alertFor(NapControl c, long now) {
        if (rechazoTxt != null && now < rechazoHastaNs && c.state == NapControl.ST_DISABLED) return rechazoTxt;
        if (c.state == NapControl.ST_SOFT_DISABLING) return new String[]{"TOMA EL CONTROL", therm.hot ? "Demasiado calor: PrexPilot suelta" : "PrexPilot suelta"};
        if (sinDireccionNs != Long.MIN_VALUE && now - sinDireccionNs < SIN_DIRECCION_NS) return new String[]{"TOMA EL CONTROL", "La dirección no obedece a NAP"};
        if (hands.level >= NapHands.BAJANDO) return new String[]{"PON LAS MANOS EN EL VOLANTE", String.format(Locale.ROOT, hands.lowering ? "Sin manos %.0f s: bajando el crucero" : "Sin manos %.0f s", hands.offSeconds(now))};
        if (ccAvisoTxt != null && now < ccAvisoHastaNs) return new String[]{"Crucero", ccAvisoTxt};
        if (hands.level >= NapHands.PANTALLA) return new String[]{"Pon las manos en el volante", String.format(Locale.ROOT, "Sin manos %.0f s", hands.offSeconds(now))};
        if (c.enabled && therm.warm) return new String[]{"PrexPilot caliente", "Si sigue subiendo soltará"};
        if (c.enabled && therm.plansWarned) return new String[]{"Modelo lento", "Puede soltar en cualquier momento"};
        return null;
    }

    /** Crucero adaptativo, solo mira (NapCrucero). Lo piden la voz (PREX) y Opciones; el lazo lo aplica en su ciclo. */
    final NapCrucero crucero = new NapCrucero();
    private static volatile boolean cruceroPedido;
    private static volatile String cruceroTexto;
    private static volatile double[] leadNuevo;   // {p, x, v}
    public static boolean crucero() { return cruceroPedido; }

    /** El estado del adaptativo para la app de PREX, que enciende su botón ACC y lo enseña en el panel. Registro PXM1 id 0xFFFD, 6 bytes: estado (NapCrucero, 0 = apagado), flags (bit 0
     *  actúa, bit 1 bloqueado, bit 2 rápido, bits 3–4 distancia 1–3 desde la 2.23: el panel 1 la enseña y la cambia), marcada y pedida (km/h), distancia al de delante (m) y su velocidad
     *  (km/h), 255 = sin coche delante. Solo lectura: no cambia nada del control. */
    public static final int ACC_SHARE_ID = 0xFFFD;
    public static byte[] accRecord() {
        NapLoop l = instance;
        if (!ENABLED || disabled || l == null) return null;
        NapCrucero k = l.crucero;
        int est = cruceroPedido ? k.estado : NapCrucero.APAGADO;
        int fl = (k.actua ? 1 : 0) | (l.cruceroBloqueo != null ? 2 : 0) | (NapCrucero.rapido() ? 4 : 0) | (NapCrucero.distancia() << 3);
        boolean hay = est != NapCrucero.APAGADO && k.delante;
        return new byte[]{(byte) (ACC_SHARE_ID >> 8), (byte) ACC_SHARE_ID, 6, (byte) est, (byte) fl, kmh(k.marcada), kmh(k.pedida),
                hay ? (byte) Math.max(0, Math.min(254, Math.round(k.x))) : (byte) 255, hay ? kmh(k.vl * 3.6) : (byte) 255};
    }
    static byte kmh(double v) { return (byte) Math.max(0, Math.min(254, Math.round(v))); }
    /** Texto para la pantalla o null. */
    public static String cruceroTexto() { return cruceroTexto; }
    /** 2.23: distancia del adaptativo (1 corta, 2 media, 3 larga). */
    public static void setDistancia(int nivel, String why) {
        if (!NapCrucero.distancia(nivel)) return;
        note(String.format(Locale.ROOT, "crucero adaptativo: distancia %s (%.1f s) por %s", NapCrucero.DISTANCIAS[nivel - 1], NapCrucero.huecoS(), why));
    }
    public static void setCrucero(boolean on, String why) {
        if (get() == null) return;
        boolean antes = cruceroPedido; cruceroPedido = on;
        if (on != antes) {
            note("crucero adaptativo " + (on ? "ACTIVADO" : "desactivado") + " por " + why + (on && NapCrucero.rapido() ? " (modo rápido)" : ""));
            // Lo dice el P30; por voz ya lo dice PREX.
            if (!why.startsWith("voz")) evento(on ? EV_CRUCERO_ON : EV_CRUCERO_OFF);
        }
        if (on && !antes) remoteWake("crucero adaptativo");
    }
    /** Hilo del modelo, cada imagen: logit, distancia y velocidad del coche de delante. */
    public static void lead(float logit, float x, float v) { if (cruceroPedido) leadNuevo = new double[]{1 / (1 + Math.exp(-logit)), x, v}; }
    private final StringBuilder cruceroLog = new StringBuilder();
    private final NapCurvas curvas = new NapCurvas();
    private long cruceroGuardadoNs;
    private boolean cruceroCocheAntes;

    /** Lo que el coche y el tiempo dejan para mandar un toque del adaptativo ahora. Aparte para que CruceroCadenaTest lo
     * pruebe con CAN real. */
    static boolean puedeTocar(NapControl c, int toque, long now, long kcPalancaNs, long toqueFrame, int cada, long imitadaFrame) {
        return toque != 0 && c.cruiseOn() && c.botonCrucero() && c.frame() >= c.ccFalloHasta && !c.kcAcelera()
                && !c.realBrakePressed && (toque > 0 || c.cruiseSetKph >= NapCrucero.MIN_KPH + 1)
                && (kcPalancaNs == Long.MIN_VALUE || now - kcPalancaNs > TOQUE_TRAS_KC_NS_S * 1_000_000_000L)
                && c.frame() - toqueFrame >= cada && c.frame() - imitadaFrame >= TOQUE_RAPIDO_FRAMES && c.palancaFresca();
    }

    void cruceroTick(NapControl c, long now) {
        boolean on = cruceroPedido;
        if (on != crucero.activo()) { if (on && cruceroBloqueo != null && !cruceroBloqueoFallo) { note("crucero adaptativo: vuelve a poder mover la velocidad (activado de nuevo)"); cruceroBloqueo = null; } crucero.activar(on); leadNuevo = null; cruceroGuardadoNs = now; toquesConEfecto = 0; toquesSinEfecto = 0; toquePendDir = 0; }
        double[] l = leadNuevo;
        if (on && l != null) { leadNuevo = null; crucero.lead(now, l[0], l[1], l[2], c.vEgo); }
        if (on) {
            // La velocidad fijada cambia en el coche unos ms DESPUÉS de la trama de la palanca: el toque del conductor se
            // aplica al tope durante 1,5 s (y mientras la sostenga), no solo en el ciclo del flanco. Si no, el tope se
            // quedaría con el valor de antes y el adaptativo le devolvería la velocidad que él acaba de quitar.
            int b = c.cruiseButtons;
            int dir = b == NapControl.SET_ACCEL || b == NapControl.RES_ACCEL_2ND ? 1 : b == NapControl.DECEL_SET || b == NapControl.DECEL_2ND ? -1 : 0;
            if (dir != 0) { kcDir = dir; kcDirHastaNs = now + 1_500_000_000L; }
            if (b != NapControl.IDLE) kcPalancaNs = now;
            int kc = now < kcDirHastaNs ? kcDir : 0;
            // Revisión 2: NapHands baja la fijada si no hay manos (60 s). Lo que baja NapHands baja también el tope y,
            // mientras falten las manos, el adaptativo nunca sube (si no, le devolvía la velocidad entre toque y toque).
            boolean sinManos = hands.level >= NapHands.PANTALLA;
            if (hands.level >= NapHands.BAJANDO) kc = -1;
            final boolean CRUCERO_ACTUA = !soloMira;   // una sola lectura por ciclo
            boolean cambia = crucero.tick(now, c.cruiseOn(), c.cruiseSetKph, c.vEgo, kc, CRUCERO_ACTUA);
            int toque = crucero.toque(c.cruiseSetKph);
            // Solo con su crucero puesto y su botón encendido, sin pedal, sin fallo reciente, sin que el conductor acabe de
            // tocar la palanca, sin bajar del mínimo del crucero y sin pisar el hueco de NapHands (bajar por falta de manos
            // manda). Seguro de la trama imitada: si el crucero entra en fallo poco después de un toque nuestro, o 5 toques
            // seguidos no mueven la fijada, deja de tocar en todo el viaje (vuelve a solo mirar) y lo dice.
            boolean fallo = c.diCruiseState == NapDbc.DI_cruiseState_FAULT || c.diCruiseState == NapDbc.DI_cruiseState_PRE_FAULT;
            if (cruceroBloqueo == null && fallo && toqueEnviadoNs != Long.MIN_VALUE && now - toqueEnviadoNs < 3_000_000_000L)
                bloquearCrucero("el crucero del coche entró en fallo tras un toque");
            if (toquePendDir != 0 && c.frame() - toqueFrame >= 50) {   // medio segundo después: ¿se movió la fijada?
                boolean movio = toquePendDir < 0 ? c.cruiseSetKph < toquePendSet - .5 : c.cruiseSetKph > toquePendSet + .5;
                toquesSinEfecto = movio ? 0 : toquesSinEfecto + 1; if (movio) toquesConEfecto++; toquePendDir = 0;
                if (cruceroBloqueo == null && toquesSinEfecto >= 5) bloquearCrucero("5 toques seguidos sin cambiar la velocidad");
            }
            if (toque > 0 && sinManos) toque = 0;
            // Ritmo según lo que haga falta: con 3 km/h o más por recorrer, 2 toques/s, lo mismo que deja el coche con la
            // palanca mantenida (~2 km/h/s medido en 30 pulsaciones suyas); si no, 1/s. Lo rápido, solo después de 10 toques
            // que sí movieron la fijada en este viaje.
            int cada = toque != 0 && crucero.falta(c.cruiseSetKph) >= 3 && (toquesConEfecto >= 10 || (toque < 0 && NapCrucero.rapido())) ? TOQUE_RAPIDO_FRAMES : TOQUE_CADA_FRAMES;
            boolean puede = cruceroBloqueo == null && !hands.downDue && puedeTocar(c, toque, now, kcPalancaNs, toqueFrame, cada, imitadaFrame);
            if (puede) {
                toqueFrame = c.frame(); toqueUltimo = toque;
                if (CRUCERO_ACTUA) {
                    boolean sent = driver.extra(toque < 0 ? c.decelRequest() : c.accelRequest());
                    if (sent) { imitadaFrame = c.frame(); toquesEnviados++; toqueEnviadoNs = now; toquePendDir = toque; toquePendSet = c.cruiseSetKph; }
                    if (toquesEnviados % 10 == 1) note(String.format(Locale.ROOT, "crucero adaptativo: %s la fijada (%.0f → %.0f, tope %.0f, %d toques)",
                            toque < 0 ? "baja" : "sube", c.cruiseSetKph, crucero.pedida, crucero.marcada, toquesEnviados));
                }
            }
            boolean frena = crucero.estado == NapCrucero.FRENA;
            if (frena && !frenaAntes && (frenaSonidoNs == Long.MIN_VALUE || now - frenaSonidoNs >= FRENA_SONIDO_NS)) {
                frenaSonidoNs = now;
                note("aviso sonoro: frena tú (crucero adaptativo)");
                Listener li = listener;
                if (li != null) try { li.event(EV_FRENA); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
            }
            frenaAntes = frena;
            if (cambia || cycles % 20 == 0) cruceroTexto = cruceroBloqueo != null ? "CRUCERO solo mira · " + cruceroBloqueo : crucero.texto();
            if (cambia || puede || cycles % 50 == 0) cruceroLog.append(String.format(Locale.ROOT, "%d,%s,%.1f,%.0f,%.1f,%d,%.1f,%.1f,%d,%d,%.0f,%d,%d\n", System.currentTimeMillis(),
                    crucero.nombre(), c.vEgo * 3.6, crucero.marcada, crucero.pedida, crucero.delante ? 1 : 0, crucero.x, crucero.vl * 3.6, c.realBrakePressed ? 1 : 0, limiteMapa(),
                    c.cruiseSetKph, puede ? toque : 0, CRUCERO_ACTUA ? 1 : 0));
        } else cruceroTexto = null;
        if (cruceroLog.length() > 0 && (!on || now - cruceroGuardadoNs > 10_000_000_000L)) {
            cruceroGuardadoNs = now;
            final String log = cruceroLog.toString(); cruceroLog.setLength(0);
            Thread w = new Thread(() -> {
                try {
                    DIR.mkdirs();
                    File f = new File(DIR, "crucero.csv");
                    if (f.exists()) try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
                        String h = r.readLine();   // 1.99: columnas nuevas; el fichero de antes se aparta
                        if (h != null && !h.contains("fijada")) { r.close(); f.renameTo(new File(DIR, "crucero-" + System.currentTimeMillis() + ".csv")); }
                    }
                    boolean head = !f.exists();
                    try (FileWriter fw = new FileWriter(f, true)) {
                        if (head) fw.write("ms,estado,v_kmh,marcada,pedida,delante,dist_m,v_delante,freno,limite_mapa,fijada,toque,actua\n");
                        fw.write(log);
                    }
                } catch (Exception e) { System.out.println("PREXNAPCONTROL crucero sin guardar: " + e); }
            }, "nap-crucero-io");
            w.setDaemon(true); w.setPriority(Thread.MIN_PRIORITY); w.start();
        }
    }

    public static String wakeName() { NapLoop l = instance; return l == null ? "" : l.wake.name(); }

    public static String text() { NapLoop l = instance; return l == null ? (disabled ? "NAP control: desactivado por error" : "NAP control: apagado") : l.status; }

    private void start() {
        Thread t = new Thread(this::run, "nap-control");
        t.setPriority(Thread.MAX_PRIORITY);
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        long t0 = System.nanoTime(), next = t0;
        float[] plan = new float[PLAN_FLOATS];
        StringBuilder sb = new StringBuilder(8192);
        try {
            while (true) {
                next += CYCLE_NS;
                long wait = next - System.nanoTime();
                if (wait > 0) LockSupport.parkNanos(wait);
                long now = System.nanoTime();
                long lateNs = now - next;
                if (lateNs > 2 * CYCLE_NS) { late++; maxLateNs = Math.max(maxLateNs, lateNs); next = now; }
                int n; boolean newPlan = false; long arrival = 0;
                synchronized (this) {
                    int[] a = fAddr; fAddr = gAddr; gAddr = a;
                    int[] b = fBus; fBus = gBus; gBus = b;
                    byte[][] d = fDat; fDat = gDat; gDat = d;
                    n = fN; fN = 0;
                    if (planNext != null) { System.arraycopy(planNext, 0, plan, 0, PLAN_FLOATS); planNext = null; newPlan = true; arrival = planArrivalNs; }
                }
                NapControl c = driver.control;
                if (newPlan) {
                    if (wake.state() == NapWake.DESPERTANDO && !firstPlanNoted) { firstPlanNoted = true; note("primer plan tras despertar"); }
                    if (ai.flow.common.ModeloElegido.SCARAB) lat.accion(accionScarab, (float) c.vEgo);
                    else lat.plan(plan, 0, (float) c.vEgo);
                    lastPlanNs = arrival; planTimes.addLast(arrival);
                    try { curvas.plan(plan, c.vEgo, c.cruiseSetKph, c.cruiseOn(), DIR); } catch (Throwable e) { System.out.println("PREXNAPCONTROL curvas: " + e); }
                }
                if (NapCentrado.activo()) NapCentrado.estado(c.vEgo, c.enabled, c.steeringAngleDeg, params.angleOffsetDeg);
                while (!planTimes.isEmpty() && now - planTimes.peekFirst() > RATE_WINDOW_NS) planTimes.pollFirst();
                int sys = 0;
                boolean stale = lastPlanNs == Long.MIN_VALUE || now - lastPlanNs > PLAN_ALIVE_NS;
                boolean slow = now - t0 > RATE_WINDOW_NS + 1_000_000_000L && plansPerS() < MIN_PLANS_PER_S;
                if (stale || slow) sys |= NapControl.SYS_FAULT;
                planesMal = stale || slow;
                // NAP: liveParameters inválido con la calibración hecha → paramsdTemporaryError (NO_ENTRY + SOFT_DISABLE)
                if (PARAMSD_APPLIED && !params.valid) sys |= NapControl.SYS_FAULT;
                // NAP: calibrationIncomplete = NO_ENTRY; calibrationInvalid = NO_ENTRY + SOFT_DISABLE.
                if (calPresente && calMotivo != null) sys |= calInvalida ? NapControl.SYS_FAULT : NapControl.SYS_NO_ENTRY;
                applyParams();
                if (thermalSeen) therm.temperature(thermalC, thermalAndroid);
                sys |= therm.sys();
                long tNs = now - t0, nowMs = now / 1_000_000L;
                double dc = lat.desiredCurvature();
                List<NapControl.Tx> tx = driver.tick(tNs, gAddr, gDat, gBus, n, nowMs, lat::controlsTick, sys);
                paramsTick(c, now);
                cruceroTick(c, now);
                car = new Car(c);
                // «Mirada»: qué hizo el conductor en el último segundo antes de soltarse NAP.
                if (c.buttonCancel) { kcSoltaNs = now; kcComo = "palanca"; }
                else if (c.realBrakePressed) { kcSoltaNs = now; kcComo = "freno"; }
                else if (c.steeringDisengage) { kcSoltaNs = now; kcComo = "volante"; }   // su par vence a NAP (no basta apoyar las manos)
                if (c.enabled != lastEnabled) {
                    lastEnabled = c.enabled;
                    note("NAP " + (c.enabled ? "ENGANCHA" : "suelta") + " (despertar: " + wake.name() + ")");
                    // Mira siempre; con la palanca (fin normal) solo se guarda, no habla.
                    if (!c.enabled) {
                        boolean kc = kcSoltaNs != Long.MIN_VALUE && now - kcSoltaNs <= 1_000_000_000L;
                        String como = kc ? kcComo : "solo";
                        String motivo = !kc ? "NAP se suelta sin que el conductor lo pida" : como.equals("palanca") ? "El conductor cancela con la palanca"
                                : como.equals("freno") ? "El conductor frena y NAP se suelta" : "El conductor gira el volante y NAP se suelta";
                        String[] r = causa(c);
                        String estado = String.format(Locale.ROOT, "{\"motivo\":\"%s\",\"quien\":\"%s\",\"decir\":%s,\"causa\":\"%s\","
                                + "\"kmh\":%.0f,\"volante_grados\":%.1f,\"planes_por_s\":%d,\"temperatura_c\":%.0f,\"manos_nivel\":%.0f,\"modelo\":\"%s\"",
                                motivo, como, como.equals("palanca") ? "false" : "true", r[0].replace("\"", "'"), c.vEgo * 3.6, c.steeringAngleDeg, plansPerS(),
                                Double.isNaN(thermalC) ? -1 : thermalC, c.handsOnLevel, ai.flow.common.ModeloElegido.nombre());
                        estado += ",\"diagnostico\":[" + diagnosticoMirada(c) + "]";
                        if (NapMirada.pedir(estado, System.currentTimeMillis(), como.equals("palanca"))) note("mirada: foto pedida para PREX (" + como + ")");
                    }
                }
                boolean healthy = !stale && plansPerS() >= MIN_PLANS_PER_S;
                // Punto 4: manos (NapHands). La palanca abajo sale en el hueco 5 de cada 10 ciclos (NAP usa el 0).
                int hw = hands.tick(now, c.latActive, c.steeringTorque, c.cruiseOn(), c.cruiseSetKph, c.vEgo * 3.6);
                // Revisión 2: nunca dos tramas imitadas en el mismo ciclo; si el adaptativo acaba de tocar, NapHands espera al siguiente hueco.
                if (hands.downDue && c.palancaFresca() && c.botonCrucero() && c.frame() - imitadaFrame >= 100) {   // 2.22: justo después de la trama real (antes: hueco 5)
                    boolean sent = driver.extra(c.decelRequest());
                    if (sent) imitadaFrame = c.frame();
                    hands.pressed(now);
                    note(String.format(Locale.ROOT, "sin manos %.0f s: %s el crucero (%.0f km/h)", hands.offSeconds(now), sent ? "baja" : "(sombra) bajaría", c.cruiseSetKph));
                }
                if (hw != 0) {
                    note(hw == NapHands.EV_MANOS_OK ? (c.vEgo * 3.6 < NapHands.MIN_KPH ? "parado: cuenta de manos a cero" : "manos de vuelta") : String.format(Locale.ROOT, "sin manos %.0f s (aviso %d)", hands.offSeconds(now), hw));
                    Listener li = listener;
                    if (li != null) try { li.event(hw); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
                }
                if (c.epasSueltaErr >= 0) {
                    int err = c.epasSueltaErr; c.epasSueltaErr = -1;
                    boolean manos = err == NapDbc.EPAS_eacErrorCode_EAC_ERROR_HANDS_ON;
                    note("la EPAS no seguía a NAP (inhibida, error " + err + (manos ? ", manos" : ", ¿parche?") + "): suelta");
                    if (!manos) {
                        sinDireccionNs = now;
                        Listener li = listener;
                        if (li != null) try { li.event(EV_SIN_DIRECCION); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
                    }
                }
                alertNow = alertFor(c, now);
                if (c.state == NapControl.ST_SOFT_DISABLING && prevCtlState != NapControl.ST_SOFT_DISABLING) {
                    note("NAP soltando (3 s)" + (therm.hot ? " por calor" : ""));
                    Listener li = listener;
                    if (li != null) try { li.event(EV_SOLTANDO); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
                }
                prevCtlState = c.state;
                int tw = therm.tick(now, c.enabled, plansPerS());
                if (tw != 0) {
                    note(tw == NapThermal.EV_SOLTAR_CALOR ? String.format(Locale.ROOT, "CALOR: suelta (batería %.1f °C, Android %d)", thermalC, thermalAndroid)
                            : tw == NapThermal.EV_AVISO_CALOR ? String.format(Locale.ROOT, "aviso de calor (batería %.1f °C)", thermalC)
                            : "aviso: planes/s " + plansPerS() + " (NAP suelta por debajo de " + MIN_PLANS_PER_S + ")");
                    Listener li = listener;
                    if (li != null) try { li.event(tw); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
                }
                // Prueba en la mesa, sin coche: /sdcard/flowpilot/nap-despertar-prueba cuenta como un doble tirón para
                // NapWake (no para NAP: no engancha nada) y se borra. Se mira una vez por segundo.
                if (cycles % 100 == 0 && TEST_WAKE.exists() && TEST_WAKE.delete()) {
                    testPulls++;
                    note("despertar de prueba (fichero)");
                }
                if (wake.state() == NapWake.DESPERTANDO && healthy && !healthyNoted) { healthyNoted = true; note("planes sanos (≥ " + MIN_PLANS_PER_S + "/s) tras despertar"); }
                if (wake.state() != NapWake.DESPERTANDO) { firstPlanNoted = false; healthyNoted = false; }
                // Despierto mientras NAP conduce o el adaptativo trabaja con el crucero del conductor puesto; si no, a los 2 min
                // duerme.
                int ev = wake.tick(now, c.doublePulls + testPulls + remotePulls.get(), healthy, c.enabled || cruceroPedido && c.cruiseOn());
                if (ev == NapWake.EV_DESPIERTA && !cruceroPedido) {
                    // El doble tirón que despierta activa también el adaptativo; solo actúa con su crucero puesto.
                    cruceroPedido = true; note("crucero adaptativo ACTIVADO por el doble tirón");
                    evento(EV_CRUCERO_ON);
                }
                // Dormido con el adaptativo pedido, al poner el conductor su crucero se despierta solo (una vez por flanco).
                boolean cruceroCoche = c.cruiseOn();
                if (cruceroPedido && cruceroCoche && !cruceroCocheAntes && wake.state() == NapWake.DORMIDO) remoteWake("crucero puesto con el adaptativo activo");
                cruceroCocheAntes = cruceroCoche;
                if (ev == NapWake.EV_LISTO) {
                    NapCentrado.despierta();
                    // NAP nuevo, como si arrancara ahora: olvida el tirón que despertó (que NAP rechazó sin plan).
                    driver = newDriver();
                    pullsVistos = driver.control.doublePulls;
                    lat = new NapLateral(STEER_RATIO);
                    wake.lastPulls = testPulls + remotePulls.get();   // el NAP nuevo cuenta desde 0
                }
                if (ev == NapWake.EV_DUERME || ev == NapWake.EV_NO_LISTO) {
                    // Dormido: la panda vuelve a SILENT y el doble tirón llega tal cual al crucero de serie.
                    if (driver.transmitting()) note("panda a SILENT (dormido)");
                    driver.stop();
                    driver = new NapDriver(null, NapDriver.Mode.SOMBRA);
                    wake.lastPulls = testPulls + remotePulls.get();
                    armState = "dormido";
                    // El adaptativo ya NO se apaga al dormirse (se apagaba solo y sin avisar a los 2 min sin crucero
                    // puesto). Dormido no toca nada (sin cámara ni panda); al volver a poner el crucero, despierta.
                }
                // La panda solo transmite mientras NAP se usa. Despierta por el crucero adaptativo (o la sombra) y 2 min sin
                // enganchar → SILENT, como al dormirse; el siguiente doble tirón la vuelve a preparar (y tras un fallo de USB, igual).
                // Despierto = panda lista: sin la espera de 2 min harían falta dos dobles tirones. Si la panda llega tarde (la app
                // arranca con el crucero adaptativo y despierta antes de abrir el USB) o vuelve tras un fallo de USB, NAP nuevo con
                // ella sin esperar a dormirse. Siempre suelto: engancha el doble tirón del conductor.
                NapControl cc = driver.control;
                int pullsNow = cc.doublePulls;
                boolean pulledNow = pullsNow != pullsVistos; pullsVistos = pullsNow;
                NapDriver.PandaIo ioAhora = pandaIo;
                if (wake.state() == NapWake.LISTO && !cc.enabled && ioAhora != null && ioAhora != ioDelDriver
                        && (driver.fault != null || !driver.transmitting())) {
                    note(driver.fault != null ? "panda de nuevo tras el fallo de USB: NAP nuevo" : "la panda ha llegado: NAP nuevo");
                    driver = newDriver(); lat = new NapLateral(STEER_RATIO);
                    pullsVistos = driver.control.doublePulls; pulledNow = false;
                } else if (pulledNow && wake.state() == NapWake.LISTO && driver.fault != null) {   // el nuevo empieza suelto
                    note("doble tirón tras el fallo de USB: se reintenta");
                    driver = newDriver(); lat = new NapLateral(STEER_RATIO);
                    pullsVistos = driver.control.doublePulls;
                    rechazo(now, "PrexPilot preparado", "Doble tirón otra vez para conducir");
                } else if (pulledNow && !cc.enabled && wake.state() == NapWake.LISTO) {
                    rechazoPendNs = now; manosDesdeTiron = 0; sueltaDesdeTiron = false;
                }
                if (rechazoPendNs != 0) { manosDesdeTiron = Math.max(manosDesdeTiron, cc.handsOnLevel); sueltaDesdeTiron |= cc.steeringDisengage; }
                if (rechazoPendNs != 0 && now - rechazoPendNs > 600_000_000L) {
                    rechazoPendNs = 0;
                    if (!driver.control.enabled) rechazo(now, "NAP no engancha", porQueNo(driver.control));
                }
                if (c != ccAvisoDe) { ccAvisoDe = c; ccAvisoVisto = c.ccAvisoN; }
                if (c.ccAvisoN != ccAvisoVisto) {   // Guarda de la imitación de palanca (NapControl)
                    ccAvisoVisto = c.ccAvisoN;
                    if (driver.transmitting()) { ccAvisoTxt = c.ccAviso; ccAvisoHastaNs = now + 5_000_000_000L; note("aviso: crucero — " + c.ccAviso); }
                }
                if (driver.fault != null && !faultNoted) { faultNoted = true; note("FALLO de USB al conducir: " + driver.fault + " → SILENT, no se reintenta hasta volver a despertar"); }
                if (driver.fault == null) faultNoted = false;
                if (ev != NapWake.EV_NINGUNO) {
                    note("despertar: " + wake.name() + " (evento " + ev + "), planes/s " + plansPerS());
                    Listener li = listener;
                    if (li != null) try { li.event(ev); } catch (Throwable e) { System.out.println("PREXNAPCONTROL aviso fallido: " + e); }
                }
                boolean want = shadowWanted;
                if (want != shadowNow && !c.enabled) {
                    shadowNow = want;
                    wake.setAlways(want, now);
                    if (want) {
                        // Registro nuevo con un NAP nuevo desde su primera línea: así comparar_registro.py, que reproduce
                        // el registro con un NAP recién arrancado, compara lo mismo.
                        driver = newDriver(); pullsVistos = driver.control.doublePulls;
                        lat = new NapLateral(STEER_RATIO);
                        wake.lastPulls = testPulls + remotePulls.get();
                        sb.setLength(0);
                        push(NEW_SEGMENT);
                        sb.append("H,relacion_direccion,").append(STEER_RATIO).append('\n');
                        note("sombra ACTIVADA (registro nuevo)");
                        for (int i = 0; i < n; i++) gDat[i] = null;
                        cycles++;
                        continue;
                    } else {
                        if (sb.length() > 0) { push(sb.toString()); sb.setLength(0); }
                        note("sombra desactivada");
                    }
                }
                if (!shadowNow) {
                    for (int i = 0; i < n; i++) gDat[i] = null;
                    cycles++;
                    if (cycles % 500 == 0) status(c, sys);
                    continue;
                }
                // registro en el formato del oráculo (+ sys al final de la línea C)
                for (int i = 0; i < n; i++) {
                    sb.append(tNs).append(',').append(gBus[i]).append(',').append(Integer.toHexString(gAddr[i])).append(',');
                    hex(sb, gDat[i]); sb.append('\n');
                    gDat[i] = null;
                }
                sb.append("C,").append(tNs).append(',').append(nowMs).append(',').append(Double.toString(dc)).append(',').append(sys).append('\n');
                sb.append("R{\"t\": ").append(tNs).append(", \"en\": ").append(c.enabled).append(", \"act\": ").append(c.active)
                  .append(", \"lat\": ").append(c.latActive).append(", \"hands\": ").append((int) c.handsOnLevel)
                  .append(", \"ang\": ").append((double) (float) c.applyAngleLast).append(", \"tx\": [");
                for (int i = 0; i < tx.size(); i++) {
                    NapControl.Tx x = tx.get(i);
                    if (i > 0) sb.append(", ");
                    sb.append('[').append(x.addr).append(", ").append(x.bus).append(", \""); hex(sb, x.dat); sb.append("\"]");
                }
                sb.append("]}\n");
                cycles++;
                if (sb.length() > 6000) { push(sb.toString()); sb.setLength(0); }
                if (cycles % 500 == 0) status(c, sys);
            }
        } catch (Throwable e) {
            disabled = true;
            status = "NAP control: desactivado por error " + e;
            System.out.println("PREXNAPCONTROL " + status);
        }
    }

    /** Eventos raros (despertar, enganche): al log y a DIR/eventos.txt con la hora, porque el log de EMUI pierde líneas. */
    static void note(String s) {
        String line = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new java.util.Date()) + " " + s;
        System.out.println("PREXNAPCONTROL " + line);
        try { DIR.mkdirs(); try (FileWriter w = new FileWriter(new File(DIR, "eventos.txt"), true)) { w.write(line + "\n"); } }
        catch (Exception ignored) { }
    }

    private void status(NapControl c, int sys) {
        status = String.format(Locale.ROOT, "NAP control (%s, %s, %s): %s%s, planes/s %d, ciclos tarde %d (máx %.0f ms), tramas perdidas %d",
                shadowNow ? "sombra" : "sin registro", wake.name(), driver.transmitting() ? "TRANSMITE" : armState,
                c.latActive ? "LATERAL" : c.enabled ? "enganchado" : "suelto", sys != 0 ? " [fallo sistema]" : "",
                plansPerS(), late, maxLateNs / 1e6, framesDropped);
        System.out.println("PREXNAPCONTROL " + status);
    }

    private static final char[] HX = "0123456789abcdef".toCharArray();
    private static void hex(StringBuilder sb, byte[] b) { for (byte x : b) sb.append(HX[(x >> 4) & 15]).append(HX[x & 15]); }

    private void push(String s) {
        synchronized (out) {
            if (out.size() >= 3000) { out.pollFirst(); }
            out.addLast(s);
            out.notify();
        }
        if (writer == null) startWriter();
    }

    private void startWriter() {
        writer = new Thread(() -> {
            BufferedWriter w = null;
            try {
                while (true) {
                    String s;
                    synchronized (out) { while (out.isEmpty()) out.wait(2000); s = out.pollFirst(); }
                    if (s == NEW_SEGMENT) { if (w != null) { w.close(); w = null; } continue; }   // cada sombra, su carpeta
                    if (w == null) {
                        File dir = new File(DIR, new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date()));
                        dir.mkdirs();
                        w = new BufferedWriter(new FileWriter(new File(dir, "registro.txt")), 1 << 16);
                    }
                    w.write(s);
                    if (out.isEmpty()) w.flush();
                }
            } catch (Throwable e) { System.out.println("PREXNAPCONTROL registro parado: " + e); }
            finally { try { if (w != null) w.close(); } catch (Exception ignored) { } }
        }, "nap-control-registro");
        writer.setDaemon(true);
        writer.setPriority(Thread.MIN_PRIORITY);
        writer.start();
    }
}
