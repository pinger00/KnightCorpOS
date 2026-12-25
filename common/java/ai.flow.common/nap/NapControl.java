package ai.flow.common.nap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Port a Java del lazo de NAP para TESLA_MODEL_S_PREAP sin pedal, un ciclo de 10 ms por step(): card
 *  (CarInterface.update: parsers + preap/carstate.update_preap + PreAPEngagement) → selfdrived
 *  (CarSpecificEvents.create_common_events + canError/canBusMissing + StateMachine) → controlsd (latActive) → card
 *  (CarInterface.apply: carcontroller._update_preap + StockCCSpoofer). Cada bloque cita su origen en NAP; la
 *  paridad byte a byte se prueba contra control-app/referencia/oraculo.py. Fuera de alcance (lo pone la app
 *  aparte, como eventos de sistema): modelo, cámara, temperatura, calibración. */
public final class NapControl {
    // ---------- constantes de NAP ----------
    static final double DT_CTRL = 0.01;
    static final double KPH_TO_MS = 1 / 3.6;
    static final int STEER_THRESHOLD = 1;
    static final int PEDAL_DI_PRESSED = 2;
    static final double MAX_CTRL_SPEED = 41.38888888888889;
    static final int IDLE = 0, CANCEL = 1, MAIN = 2, SET_ACCEL = 16, RES_ACCEL_2ND = 4, DECEL_SET = 32, DECEL_2ND = 8;
    static final int CANCEL_ECHO_WINDOW_MS = 600, SPOOF_ECHO_WINDOW_MS = 300;
    static final int DOUBLE_PULL_WINDOW_MS = 400;      // nap_conf: siempre activo, tope 400
    static final int CANCEL_DELAY_FRAMES = 10, CC_ENGAGE_TIMEOUT_FRAMES = 50;
    // CarControllerParams (tesla/values.py) y VehicleModel(TESLA_MODEL_S_HW3), volcados de NAP
    static final double MAX_LATERAL_ACCEL = 3.5886, MAX_LATERAL_JERK = 3.5886, MAX_ANGLE_RATE = 5, STEER_ANGLE_MAX = 360;
    static final int STEER_STEP = 2;
    static final double VM_M = 2236.0, VM_L = 2.9600000381469727, VM_AF = 1.4800000190734863, VM_AR = 1.4800000190734863,
            VM_CHI = 0.0, VM_CF = 244897.0625, VM_CR = 387132.34375, VM_SR = 15.0;
    // KF1D de CarStateBase (get_kalman_gain con DT_CTRL, Q, R de NAP)
    static final double K0_0 = 0.17406038913518396, K1_0 = 1.6592563982783999;
    static final double A_K_0 = 1.0 - K0_0 * 1.0, A_K_1 = DT_CTRL - K0_0 * 0.0, A_K_2 = 0.0 - K1_0 * 1.0, A_K_3 = 1.0 - K1_0 * 0.0;

    // ---------- tipos de evento (selfdrived/events.py) ----------
    static final int ENABLE = 1, PRE_ENABLE = 2, OVERRIDE_LAT = 4, OVERRIDE_LONG = 8, NO_ENTRY = 16, USER_DISABLE = 32,
            SOFT_DISABLE = 64, IMMEDIATE_DISABLE = 128;
    public static final int ST_DISABLED = 0, ST_PRE_ENABLED = 1, ST_ENABLED = 2, ST_SOFT_DISABLING = 3, ST_OVERRIDING = 4;

    // ---------- parsers (get_preap_can_parsers; orden de dict: party, ap_party, pt, ap_pt, chassis) ----------
    final NapCan.Parser party = new NapCan.Parser(0, new NapCan.Msg[]{NapDbc.ESP_B}, new double[]{0});
    final NapCan.Parser apParty = new NapCan.Parser(2, new NapCan.Msg[]{NapDbc.GAS_SENSOR}, new double[]{Double.NaN});
    final NapCan.Parser pt = new NapCan.Parser(0, new NapCan.Msg[]{NapDbc.DI_torque1, NapDbc.ESP_B}, new double[]{0, 0});
    final NapCan.Parser apPt = new NapCan.Parser(0, new NapCan.Msg[]{}, new double[]{});
    final NapCan.Parser chassis = new NapCan.Parser(0, new NapCan.Msg[]{NapDbc.ESP_B, NapDbc.BrakeMessage, NapDbc.DI_state,
            NapDbc.DI_torque2, NapDbc.GTW_carState, NapDbc.STW_ANGLHP_STAT, NapDbc.EPAS_sysStatus, NapDbc.STW_ACTN_RQ},
            new double[]{0, 0, 0, 0, 0, 0, 0, 0});
    final NapCan.Parser[] parsers = {party, apParty, pt, apPt, chassis};

    // ---------- estado de carstate ----------
    double kfX0 = 0, kfX1 = 0;
    int steeringPressedCnt = 0;
    public double handsOnLevel = 0;
    int cruiseButtons = 0, prevCruiseButtons = 0;
    int diCruiseState = 0;
    double[] msgStw = new double[NapDbc.STW_ACTN_RQ.sigs.length];
    // CarState "out" (lo que usan eventos y carcontroller)
    public double vEgo, vEgoRaw, steeringAngleDeg, steeringTorque, cruiseSetKph;   // steeringTorque como carState de NAP: + = izquierda
    /** 2.15: giro del coche (0x20A ESP_yawRate, rad/s, izquierda +, con su cero de fábrica ~+0,004); NaN sin trama en 100 ms. */
    public double yawRateCan = Double.NaN;
    public boolean canValid, canTimeout, doorOpen, gasPressed, steeringPressed, steeringDisengage, steerFaultPermanent,
            standstill, accFaulted, cruiseEnabled, realBrakePressed, gearDrive, gearReverse, leftBlinker, rightBlinker, buttonCancel;
    boolean prevSteeringDisengageOut, prevCruiseEnabledOut;

    // ---------- PreAPEngagement ----------
    boolean engCruiseEnabled, enableLongControl, enableJustCC, pendingEnable;
    long stalkPullTimeMs = 0, prevStalkPullTimeMs = -1000, preapLastCcSpoofMs = 0, pendingCancelAtMs = 0,
            lastStalkNonCancelMs = -10000;
    boolean ccCancelNeeded, ccEngageNeeded, preapBrakePressedPrev, engPrevSteeringDisengage;

    // ---------- selfdrived ----------
    public int state = ST_DISABLED;
    /** Dobles tirones vistos (enganchen o no). No es de NAP: lo usa NapWake para despertar el modelo. */
    public int doublePulls;
    public int softDisableTimer = 0;
    public boolean enabled, active, latActive;

    // ---------- vigilante de la EPAS (no es de NAP) ----------
    /** Solo lo enciende NapDriver cuando transmite: en sombra la EPAS no sigue a NAP y la paridad no cambia. */
    public boolean vigilaEpas;
    /** NAP pide giro y la EPAS lleva este tiempo en EAC_INHIBITED: se suelta por la vía de NAP (steeringDisengage). En 160
     * enganches reales obedece en ≤ 0,07 s. Dos causas: el aviso handsOnLevel 3 dura una sola trama y se pierde si llega
     * otra en el mismo ciclo, o EPAS sin parche. */
    public static final long EPAS_PARADA_MS = 500;
    long epasParadaDesdeMs = -1;
    /** EPAS_eacErrorCode con el que ha soltado el vigilante; -1 = nada. Lo consume NapLoop. */
    public int epasSueltaErr = -1;

    // ---------- carcontroller + StockCCSpoofer ----------
    public double applyAngleLast = 0;
    long frame = 0;
    boolean ccEngaging; long ccEngageStartFrame = 0; boolean cancelPending; long cancelFrame = -1_000_000;

    /** Una trama a enviar: id, bus, datos. */
    public static final class Tx {
        public final int addr, bus; public final byte[] dat;
        Tx(int addr, int bus, byte[] dat) { this.addr = addr; this.bus = bus; this.dat = dat; }
    }

    /** Un ciclo de 10 ms. frames: lo recibido desde el ciclo anterior. nowMs: el reloj en ms que NAP toma de
     *  time.time() (en la app, el monotónico del ciclo). pedidoDeg: el ángulo de NapLateral si hay lateral activo. */
    public List<Tx> step(long tNs, int[] addr, byte[][] dat, int[] bus, int n, long nowMs, double pedidoDeg) {
        return step(tNs, addr, dat, bus, n, nowMs, pedidoDeg, 0);
    }

    /** Eventos de sistema que en NAP vienen de otros procesos (todos NO_ENTRY + SOFT_DISABLE: commIssue, modeldLagging,
     *  overheat, cameraFrameRate, usbError, calibración…): impiden enganchar y, enganchado, avisan 3 s y sueltan. */
    public static final int SYS_FAULT = NO_ENTRY | SOFT_DISABLE;
    /** selfdriveInitializing y similares: solo impiden enganchar. */
    public static final int SYS_NO_ENTRY = NO_ENTRY;

    /** controlsd: el ángulo de este ciclo según latActive, con vEgo y volante como los publica card (float32). */
    public interface Lateral { double angle(boolean latActive, float vEgo, float steeringAngleDeg); }

    public List<Tx> step(long tNs, int[] addr, byte[][] dat, int[] bus, int n, long nowMs, double pedidoDeg, int sysEvents) {
        return step(tNs, addr, dat, bus, n, nowMs, (lat, v, s) -> lat ? (float) pedidoDeg : s, sysEvents);
    }

    public List<Tx> step(long tNs, int[] addr, byte[][] dat, int[] bus, int n, long nowMs, Lateral lateral, int sysEvents) {
        // ===== card: CarInterface.update =====
        for (NapCan.Parser p : parsers) p.update(tNs, addr, dat, bus, n);
        updatePreap(nowMs);
        boolean valid = true;
        for (NapCan.Parser p : parsers) { if (!p.canValid()) { valid = false; break; } }   // all(): corta en el primero
        canValid = valid;
        boolean to = false;
        for (NapCan.Parser p : parsers) if (p.busTimeout()) { to = true; break; }
        canTimeout = to;

        // ===== selfdrived: eventos + StateMachine =====
        int ev = 0;
        if (canValid) ev |= commonEvents();
        if (canTimeout) ev |= NO_ENTRY | IMMEDIATE_DISABLE;          // canBusMissing
        else if (!canValid) ev |= NO_ENTRY | IMMEDIATE_DISABLE;      // canError
        ev |= sysEvents;
        stateMachine(ev);
        prevSteeringDisengageOut = steeringDisengage;
        prevCruiseEnabledOut = cruiseEnabled;

        // ===== controlsd =====
        // standstill: abs(vEgo) <= max(minSteerSpeed 0, 0.3) or CS.standstill; steerAtStandstill=True lo anula.
        latActive = active && !steerFaultPermanent;          // steerFaultTemporary siempre False en pre-AP
        // carControl viaja en capnp: actuators.steeringAngleDeg es float32 (y latcontrol toma CS.steeringAngleDeg de
        // carState, también float32).
        double desired = lateral.angle(latActive, (float) vEgo, (float) steeringAngleDeg);

        // ===== card: CarInterface.apply → carcontroller._update_preap =====
        List<Tx> out = new ArrayList<>(3);
        boolean latOk = latActive && handsOnLevel < 3;
        if (frame % 2 == 0) {
            applyAngleLast = applySteerAngleLimitsVm(desired, applyAngleLast, vEgoRaw, steeringAngleDeg, latOk);
            int cntr = (int) ((frame / 2) % 16);
            out.add(steeringControl(cntr, applyAngleLast, latOk));
            out.add(epasControl(cntr, 1));
        }
        stockCc(out);
        frame++;
        return out;
    }

    // ---------- preap/carstate.update_preap ----------
    void updatePreap(long currTimeMs) {
        NapCan.Msg EPAS = NapDbc.EPAS_sysStatus, DI = NapDbc.DI_state, GTW = NapDbc.GTW_carState;
        vEgoRaw = chassis.vl(NapDbc.ESP_B, "ESP_vehicleSpeed") * KPH_TO_MS;
        if (Math.abs(vEgoRaw - kfX0) > 2.0) { kfX0 = vEgoRaw; kfX1 = 0.0; }
        double x0 = A_K_0 * kfX0 + A_K_1 * kfX1 + K0_0 * vEgoRaw;
        double x1 = A_K_2 * kfX0 + A_K_3 * kfX1 + K1_0 * vEgoRaw;
        kfX0 = x0; kfX1 = x1; vEgo = kfX0;

        gasPressed = pt.vl(NapDbc.DI_torque1, "DI_pedalPos") > PEDAL_DI_PRESSED;
        motorTorqueNm = pt.vl(NapDbc.DI_torque1, "DI_torqueMotor");
        realBrakePressed = chassis.vl(NapDbc.BrakeMessage, "driverBrakeStatus") == 2;

        handsOnLevel = chassis.vl(EPAS, "EPAS_handsOnLevel");
        steeringAngleDeg = -chassis.vl(EPAS, "EPAS_internalSAS");
        double yaw = chassis.vl(NapDbc.BrakeMessage, "ESP_yawRate");
        yawRateCan = chassis.recibido(NapDbc.BrakeMessage, 100_000_000L) && Math.abs(yaw) < 1.9 ? yaw : Double.NaN;
        steeringTorque = -chassis.vl(EPAS, "EPAS_torsionBarTorque");
        steeringPressedCnt += Math.abs(steeringTorque) > STEER_THRESHOLD ? 1 : -1;
        steeringPressedCnt = Math.max(0, Math.min(steeringPressedCnt, 5 * 2 + 1));
        steeringPressed = steeringPressedCnt > 5;

        int eac = (int) chassis.vl(EPAS, "EPAS_eacStatus");
        steerFaultPermanent = eac == NapDbc.EPAS_eacStatus_EAC_FAULT;
        int err = (int) chassis.vl(EPAS, "EPAS_eacErrorCode");
        boolean rejecting = eac == NapDbc.EPAS_eacStatus_EAC_INHIBITED && err >= 6 && err <= 9;
        boolean parada = false;
        if (!vigilaEpas || !latActive || eac != NapDbc.EPAS_eacStatus_EAC_INHIBITED) epasParadaDesdeMs = -1;
        else if (epasParadaDesdeMs < 0) epasParadaDesdeMs = currTimeMs;
        else if (currTimeMs - epasParadaDesdeMs >= EPAS_PARADA_MS) { parada = true; epasSueltaErr = err; }
        steeringDisengage = handsOnLevel >= 3 || rejecting || parada;
        // engagement.handle_steering_disengage
        if (steeringDisengage && !engPrevSteeringDisengage) {
            engCruiseEnabled = false; enableLongControl = false; enableJustCC = false; pendingEnable = false;
            stalkPullTimeMs = 0; prevStalkPullTimeMs = -1000; pendingCancelAtMs = 0;
        }
        engPrevSteeringDisengage = steeringDisengage;

        // NapHands (no NAP): velocidad fijada del crucero en km/h. Es DI_digitalSpeed (48|8): DI_cruiseSet (32|9 × 0,5) da la
        // MITAD de la velocidad real (CAN de 4 días: cada toque de palanca mueve 1 el byte 6) y paraba de bajar a ~80.
        cruiseSetKph = chassis.vl(DI, "DI_digitalSpeed") * (chassis.vl(DI, "DI_speedUnits") == 1 ? 1.0 : 1.609344);
        int cs = (int) chassis.vl(DI, "DI_cruiseState");
        diCruiseState = (cs >= 0 && cs <= 7) ? cs : NapDbc.DI_cruiseState_OFF;
        standstill = diCruiseState == NapDbc.DI_cruiseState_STANDSTILL;
        accFaulted = diCruiseState == NapDbc.DI_cruiseState_FAULT;

        int gear = (int) chassis.vl(NapDbc.DI_torque2, "DI_gear");
        gearDrive = gear == NapDbc.DI_gear_DI_GEAR_D;
        gearReverse = gear == NapDbc.DI_gear_DI_GEAR_R;

        doorOpen = false;
        for (String d : new String[]{"DOOR_STATE_FL", "DOOR_STATE_FR", "DOOR_STATE_RL", "DOOR_STATE_RR", "DOOR_STATE_FrontTrunk", "BOOT_STATE"}) {
            int v = (int) chassis.vl(GTW, d);
            if (v == 1 || v < 0 || v > 3) doorOpen = true;            // .get(v, "OPEN") == "OPEN"
        }
        leftBlinker = chassis.vl(GTW, "BC_indicatorLStatus") == 1;
        rightBlinker = chassis.vl(GTW, "BC_indicatorRStatus") == 1;

        prevCruiseButtons = cruiseButtons;
        cruiseButtons = (int) chassis.vl(NapDbc.STW_ACTN_RQ, "SpdCtrlLvr_Stat");
        for (int i = 0; i < msgStw.length; i++) msgStw[i] = chassis.vl(NapDbc.STW_ACTN_RQ, NapDbc.STW_ACTN_RQ.sigs[i].name);
        int mc = (int) stw("MC_STW_ACTN_RQ");
        if (mc != stwMcUlt) { stwMcUlt = mc; stwFrame = frame; }

        buttonCancel = processButtons(currTimeMs, realBrakePressed);
        // check_can_engage(door, gear, seatbelt=False)
        boolean canEngage = !doorOpen && gearDrive;
        if (!canEngage && engCruiseEnabled) { engCruiseEnabled = false; enableLongControl = false; enableJustCC = false; pendingEnable = false; }
        cruiseEnabled = engCruiseEnabled && canEngage;
    }

    /** PreAPEngagement.process_buttons sin pedal; devuelve si hubo un evento de botón de tipo cancel. */
    boolean processButtons(long now, boolean realBrakePressed) {
        boolean cancelEvent = false;
        ccCancelNeeded = false; ccEngageNeeded = false;
        if (cruiseButtons == MAIN && prevCruiseButtons != MAIN) handleDoublePull(now);
        if (cruiseButtons != prevCruiseButtons) {
            boolean pressed = cruiseButtons != IDLE;
            int st = pressed ? cruiseButtons : prevCruiseButtons;
            if (st == MAIN) {
                if (pressed) lastStalkNonCancelMs = now;
            } else if (st == CANCEL) {
                boolean echo = (engCruiseEnabled && (now - lastStalkNonCancelMs) < CANCEL_ECHO_WINDOW_MS)
                        || ((now - preapLastCcSpoofMs) < SPOOF_ECHO_WINDOW_MS);
                if (!echo) {
                    cancelEvent = true;
                    engCruiseEnabled = false; enableLongControl = false; enableJustCC = false; pendingEnable = false;
                    stalkPullTimeMs = 0; prevStalkPullTimeMs = -1000; pendingCancelAtMs = 0;
                }
            } else if (st == SET_ACCEL || st == RES_ACCEL_2ND || st == DECEL_SET || st == DECEL_2ND) {
                if (pressed) lastStalkNonCancelMs = now;
            }
        }
        if (pendingEnable && now - stalkPullTimeMs > DOUBLE_PULL_WINDOW_MS) pendingEnable = false;
        preapBrakePressedPrev = realBrakePressed;
        return cancelEvent;
    }

    void handleDoublePull(long now) {
        prevStalkPullTimeMs = stalkPullTimeMs;
        stalkPullTimeMs = now;
        boolean doublePull = (stalkPullTimeMs - prevStalkPullTimeMs) < DOUBLE_PULL_WINDOW_MS;
        if (doublePull) doublePulls++;   // fuera de NAP: solo lo lee NapWake; no cambia nada de NAP
        if (doublePull) {
            pendingCancelAtMs = 0;
            engCruiseEnabled = true; pendingEnable = false; enableLongControl = true; enableJustCC = false;
            ccEngageNeeded = true; preapLastCcSpoofMs = now;
        } else {
            engCruiseEnabled = true; enableLongControl = false; enableJustCC = true; pendingEnable = true;
            ccCancelNeeded = true; preapLastCcSpoofMs = now;
        }
    }

    // ---------- CarSpecificEvents.create_common_events (lo que puede darse en pre-AP sin pedal) ----------
    int commonEvents() {
        int e = 0;
        if (doorOpen) e |= NO_ENTRY | SOFT_DISABLE;
        if (!gearDrive) e |= NO_ENTRY | SOFT_DISABLE;                          // wrongGear (DRIVABLE_GEARS vacío)
        if (gearReverse) e |= NO_ENTRY | USER_DISABLE;                         // reverseGear
        if ((float) vEgo > MAX_CTRL_SPEED) e |= NO_ENTRY;                      // speedTooHigh (carState float32)
        if (accFaulted) e |= NO_ENTRY | IMMEDIATE_DISABLE;
        if (steeringPressed) e |= OVERRIDE_LAT;                                // steerOverride
        if (steeringDisengage && !prevSteeringDisengageOut) e |= NO_ENTRY | USER_DISABLE;
        if (gasPressed) e |= OVERRIDE_LONG;                                    // gasPressedOverride
        if (buttonCancel) e |= NO_ENTRY | USER_DISABLE;                        // buttonCancel
        if (steerFaultPermanent) e |= NO_ENTRY | IMMEDIATE_DISABLE;            // steerUnavailable
        if (cruiseEnabled && !prevCruiseEnabledOut) e |= ENABLE;              // pcmEnable
        else if (!cruiseEnabled) e |= USER_DISABLE;                            // pcmDisable
        return e;
    }

    // ---------- selfdrived/state.py StateMachine ----------
    void stateMachine(int ev) {
        softDisableTimer = Math.max(0, softDisableTimer - 1);
        if (state != ST_DISABLED) {
            if ((ev & USER_DISABLE) != 0) state = ST_DISABLED;
            else if ((ev & IMMEDIATE_DISABLE) != 0) state = ST_DISABLED;
            else if (state == ST_ENABLED) {
                if ((ev & SOFT_DISABLE) != 0) { state = ST_SOFT_DISABLING; softDisableTimer = (int) (3 / DT_CTRL); }
                else if ((ev & (OVERRIDE_LAT | OVERRIDE_LONG)) != 0) state = ST_OVERRIDING;
            } else if (state == ST_SOFT_DISABLING) {
                if ((ev & SOFT_DISABLE) == 0) state = ST_ENABLED;
                else if (softDisableTimer > 0) { /* alerta */ }
                else state = ST_DISABLED;
            } else if (state == ST_PRE_ENABLED) {
                if ((ev & PRE_ENABLE) == 0) state = ST_ENABLED;
            } else if (state == ST_OVERRIDING) {
                if ((ev & SOFT_DISABLE) != 0) { state = ST_SOFT_DISABLING; softDisableTimer = (int) (3 / DT_CTRL); }
                else if ((ev & (OVERRIDE_LAT | OVERRIDE_LONG)) == 0) state = ST_ENABLED;
            }
        } else {
            if ((ev & ENABLE) != 0 && (ev & NO_ENTRY) == 0) {
                if ((ev & PRE_ENABLE) != 0) state = ST_PRE_ENABLED;
                else if ((ev & (OVERRIDE_LAT | OVERRIDE_LONG)) != 0) state = ST_OVERRIDING;
                else state = ST_ENABLED;
            }
        }
        enabled = state != ST_DISABLED;
        active = state == ST_ENABLED || state == ST_SOFT_DISABLING || state == ST_OVERRIDING;
    }

    // ---------- lateral.py apply_steer_angle_limits_vm + VehicleModel ----------
    // x**2 de Python es pow() de glibc, correctamente redondeado = x*x; Math.pow de Java puede diferir 1 ulp.
    static double steerFromCurvature(double curv, double u) {
        double sf = VM_M * (VM_CF * VM_AF - VM_CR * VM_AR) / ((VM_L * VM_L) * VM_CF * VM_CR);
        double roll = Math.abs(sf) < 1e-6 ? 0 : (9.81 * 0.0) / ((1 / sf) - (u * u));
        double cf = (1. - VM_CHI) / (1. - sf * (u * u)) / VM_L;
        return (curv - roll) * VM_SR * 1.0 / cf;
    }

    static double applySteerAngleLimitsVm(double apply, double last, double vRaw, double steeringAngle, boolean latActive) {
        vRaw = Math.max(vRaw, 1);
        double maxDelta = Math.toDegrees(steerFromCurvature(MAX_LATERAL_JERK / (vRaw * vRaw), vRaw)) * (DT_CTRL * STEER_STEP);
        maxDelta = Math.min(maxDelta, MAX_ANGLE_RATE);
        double a = Math.min(Math.max(apply, last + -maxDelta), last + maxDelta);
        double maxAngle = Math.toDegrees(steerFromCurvature(MAX_LATERAL_ACCEL / (vRaw * vRaw), vRaw));
        a = Math.min(Math.max(a, -maxAngle), maxAngle);
        if (!latActive) a = steeringAngle;
        return Math.min(Math.max(a, -STEER_ANGLE_MAX), STEER_ANGLE_MAX);
    }

    // ---------- tramas (teslacan_legacy.py / preap/teslacan.py) ----------
    static int checksum(int id, byte[] d, int len) {
        int r = (id & 0xFF) + ((id >> 8) & 0xFF);
        for (int i = 0; i < len; i++) r += d[i] & 0xFF;
        return r & 0xFF;
    }

    static Tx steeringControl(int counter, double angle, boolean enabled) {
        LinkedHashMap<String, Double> v = new LinkedHashMap<>();
        v.put("DAS_steeringControlCounter", (double) counter);
        v.put("DAS_steeringAngleRequest", -angle);
        v.put("DAS_steeringHapticRequest", 0.0);
        v.put("DAS_steeringControlType", enabled ? 1.0 : 0.0);
        byte[] d = NapCan.pack(NapDbc.DAS_steeringControl, v);
        v.put("DAS_steeringControlChecksum", (double) checksum(0x488, d, 3));
        return new Tx(0x488, 0, NapCan.pack(NapDbc.DAS_steeringControl, v));
    }

    static Tx epasControl(int counter, int mode) {
        LinkedHashMap<String, Double> v = new LinkedHashMap<>();
        v.put("EPB_epasEACAllow", (double) mode);
        v.put("EPB_epasControlCounter", (double) counter);
        v.put("EPB_epasControlChecksum", 0.0);
        byte[] d = NapCan.pack(NapDbc.EPB_epasControl, v);
        v.put("EPB_epasControlChecksum", (double) checksum(0x214, d, d.length));
        return new Tx(0x214, 0, NapCan.pack(NapDbc.EPB_epasControl, v));
    }

    static final String[] STW_DEFAULT_KEYS = {"VSL_Enbl_Rq", "DTR_Dist_Rq", "TurnIndLvr_Stat", "HiBmLvr_Stat", "WprWashSw_Psd",
            "WprWash_R_Sw_Posn_V2", "WprSw6Posn", "StW_Lvr_Stat", "StW_Cond_Flt", "StW_Cond_Psd", "HrnSw_Psd", "StW_Sw00_Psd",
            "StW_Sw01_Psd", "StW_Sw02_Psd", "StW_Sw03_Psd", "StW_Sw04_Psd", "StW_Sw05_Psd", "StW_Sw06_Psd"};

    /** crcmod.mkCrcFun(0x11d, initCrc=0x00, rev=False, xorOut=0xff): registro inicial 0x00^0xff. */
    static int stwCrc(byte[] d, int len) {
        int crc = 0xFF;
        for (int i = 0; i < len; i++) {
            crc ^= d[i] & 0xFF;
            for (int b = 0; b < 8; b++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0x1D) & 0xFF : (crc << 1) & 0xFF;
        }
        return crc ^ 0xFF;
    }

    /** NapHands: una pulsación hacia abajo (DN_1ST) con el mismo formato que las de StockCCSpoofer. */
    /** Botón del crucero (LED) encendido en la última trama real de la palanca. Sin él no se imita nada. */
    public boolean botonCrucero() { return stw("VSL_Enbl_Rq") == 1; }
    public Tx decelRequest() { return actionRequest(DECEL_SET, ((int) stw("MC_STW_ACTN_RQ") + 1) % 16); }
    /** 1.99: palanca arriba, primer toque (+1 km/h con el crucero puesto). Solo el crucero adaptativo, con su interruptor. */
    public Tx accelRequest() { return actionRequest(SET_ACCEL, ((int) stw("MC_STW_ACTN_RQ") + 1) % 16); }
    public long frame() { return frame; }
    /** La trama imitada lleva el contador de la SIGUIENTE trama real. Si sale menos de 1 ms antes que ella, la real la pisa:
     *  10 de 24 toques movieron la fijada; con 1 ms o más, 456 de 472. El hueco fijo (frame % 10) deriva despacio frente a
     *  los 10 Hz de la palanca y daba rachas de fallos: 5 seguidas bloquearon el adaptativo a las 11:39 y a las 00:01. Por
     *  desfase, lo mejor: 40–60 ms antes de la real (237 de 240); 60–100 ms, 88 de 98. Ahora se imita a mitad de ciclo,
     *  40–60 ms después de RECIBIR la trama real, nunca en el hueco de NAP (frame % 10 == 1 tras avanzar). */
    static final int STW_DESDE_FRAMES = 4, STW_HASTA_FRAMES = 6;
    long stwFrame = Long.MIN_VALUE / 2; int stwMcUlt = -1;
    public boolean palancaFresca() { long d = frame - stwFrame; return d >= STW_DESDE_FRAMES && d <= STW_HASTA_FRAMES && frame % 10 != 1; }
    public boolean cruiseOn() { return diCruiseState == NapDbc.DI_cruiseState_ENABLED; }
    /** Con el crucero puesto DI_pedalPos es el pedal VIRTUAL del crucero (13–18 % a 45 km/h sin pie), así que gasPressed
     *  sale siempre cierto y el adaptativo no tocaba nunca. Acelerar encima del crucero tampoco cambia DI_cruiseState
     *  (sigue en 2). Lo que sí se ve: ir más de KC_ACELERA_KPH por encima de lo fijado. */
    public static final double KC_ACELERA_KPH = 1.0, KC_PAR_NM = 20.0;
    /** Ir por encima de la fijada no basta para saber que el conductor acelera: también pasa cuando la bajamos NOSOTROS y el
     * coche aún no ha frenado. Por encima de la fijada el crucero solo retiene; si el motor EMPUJA ahí, es el pie del
     * conductor. */
    public double motorTorqueNm;
    public boolean kcAcelera() { return cruiseOn() && cruiseSetKph > 0 && vEgo * 3.6 > cruiseSetKph + KC_ACELERA_KPH && motorTorqueNm > KC_PAR_NM; }

    Tx actionRequest(int button, int counter) {
        LinkedHashMap<String, Double> v = new LinkedHashMap<>();
        v.put("MC_STW_ACTN_RQ", (double) counter);
        v.put("CRC_STW_ACTN_RQ", 0.0);
        v.put("SpdCtrlLvr_Stat", (double) button);
        for (String k : STW_DEFAULT_KEYS) v.put(k, stw(k));
        byte[] d = NapCan.pack(NapDbc.STW_ACTN_RQ, v);
        v.put("CRC_STW_ACTN_RQ", (double) stwCrc(d, 7));
        return new Tx(0x45, 0, NapCan.pack(NapDbc.STW_ACTN_RQ, v));
    }

    double stw(String name) {
        NapCan.Sig[] s = NapDbc.STW_ACTN_RQ.sigs;
        for (int i = 0; i < s.length; i++) if (s[i].name.equals(name)) return msgStw[i];
        throw new IllegalArgumentException(name);
    }

    // ---------- guarda de la imitación de palanca (no es de NAP) ----------
    // Cada trama imitada lleva el contador de la siguiente trama real de la palanca: el inversor recibe dos con el mismo
    // número y distinto contenido, y varias seguidas pueden acabar en DI_w124_cruiseFault. El tirón real ya pone el
    // crucero (STANDBY→ENABLED en 10–90 ms), así que los CANCEL imitados con el crucero OFF/STANDBY y los SET_ACCEL con
    // el crucero OFF no sirven de nada. La lógica de NAP no cambia: solo se filtra lo que sale al coche.
    static final int CC_CANCEL_ESPERA_FRAMES = 50;              // CANCEL: hasta 0,5 s tras su hora esperando a que haya crucero que cancelar
    static final int CC_SET_PRIMERA = 20, CC_SET_SEGUNDA = 40;   // SET_ACCEL: como mucho dos, a 0,2 y 0,4 s del doble tirón (antes cinco seguidas)
    static final int CC_SET_FIN = 90;                            // a 0,9 s sin ENABLED: se rinde y avisa
    static final int CC_FALLO_ESPERA_FRAMES = 1000;              // tras FAULT/PRE_FAULT, 10 s sin imitar nada
    static final int CC_VENTANA_FRAMES = 3000, CC_MAX_VENTANA = 6;   // y nunca más de 6 imitadas cada 30 s, se tire lo que se tire
    long ccFalloHasta = -1; int ccEnviadas; final long[] ccHist = new long[CC_MAX_VENTANA];
    { java.util.Arrays.fill(ccHist, -1_000_000L); }
    int ccHistI; public int ccBloqueadas;
    /** Último aviso de la guarda para la pantalla; ccAvisoN sube con cada aviso nuevo. Lo lee NapLoop. */
    public volatile String ccAviso; public volatile int ccAvisoN;
    void ccAvisar(String t) { ccAviso = t; ccAvisoN++; }
    boolean ccCabe() { return frame - ccHist[ccHistI] >= CC_VENTANA_FRAMES; }
    void ccEnviar(List<Tx> out, int button) {
        out.add(actionRequest(button, ((int) stw("MC_STW_ACTN_RQ") + 1) % 16));
        ccHist[ccHistI] = frame; ccHistI = (ccHistI + 1) % CC_MAX_VENTANA;
    }

    // ---------- preap/stock_cc_spoofer.StockCCSpoofer.update (con la guarda de arriba) ----------
    void stockCc(List<Tx> out) {
        boolean enFallo = diCruiseState == NapDbc.DI_cruiseState_FAULT || diCruiseState == NapDbc.DI_cruiseState_PRE_FAULT;
        if (enFallo) ccFalloHasta = frame + CC_FALLO_ESPERA_FRAMES;
        boolean bloqueado = frame < ccFalloHasta || !botonCrucero();
        if (ccCancelNeeded) { cancelPending = true; cancelFrame = frame; ccEngaging = false; ccCancelNeeded = false; }
        if (ccEngageNeeded && !ccEngaging) {
            ccEngaging = true; ccEngageStartFrame = frame; ccEngageNeeded = false; ccEnviadas = 0;
            cancelPending = false;   // el doble tirón quiere crucero: un CANCEL aún pendiente lo quitaría
            if (!botonCrucero()) ccAvisar("Botón del crucero apagado: la velocidad no se toca");
            else if (bloqueado) ccAvisar("El crucero del coche está en fallo: espera unos segundos");
        }
        boolean cancelReady = (frame - cancelFrame) >= CANCEL_DELAY_FRAMES;
        if (cancelPending && cancelReady && frame % 10 == 0) {
            if (diCruiseState == NapDbc.DI_cruiseState_ENABLED && !bloqueado && ccCabe()) { ccEnviar(out, CANCEL); cancelPending = false; }
            else if (frame - cancelFrame >= CANCEL_DELAY_FRAMES + CC_CANCEL_ESPERA_FRAMES) { cancelPending = false; ccBloqueadas++; }
        } else if (ccEngaging && frame % 10 == 0) {
            long k = frame - ccEngageStartFrame;
            if (diCruiseState == NapDbc.DI_cruiseState_ENABLED) ccEngaging = false;
            else if (k >= CC_SET_FIN) {
                ccEngaging = false;
                if (!bloqueado) ccAvisar(vEgo * 3.6 < 30 ? "Por debajo de 30 km/h el crucero no se pone"
                        : "El crucero no se ha puesto: ponlo tú con la palanca");
            } else if ((k >= CC_SET_PRIMERA && ccEnviadas == 0) || (k >= CC_SET_SEGUNDA && ccEnviadas == 1)) {
                if (!bloqueado && diCruiseState == NapDbc.DI_cruiseState_STANDBY && ccCabe()) ccEnviar(out, SET_ACCEL);
                else ccBloqueadas++;
                ccEnviadas++;
            }
        }
    }
}
