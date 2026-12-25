package ai.flow.common.nap;

/** Intermitente → modelo, como NAP (punto 2). Port línea a línea de selfdrive/controls/lib/desire_helper.py
 *  (DesireHelper) y del pulso de deseo de modeld.py (flanco de subida, sin «none»; cada una de las 25 casillas de la
 *  política = el máximo de 0,2 s, InputQueues.get 'pulse'). En NAP el intermitente solo NO cambia de carril: hace falta
 *  NAP con lateral activo, > 20 mph, el intermitente recién puesto y un empujón del volante hacia ese lado
 *  (steeringPressed con el par en ese sentido); entonces el modelo recibe laneChangeLeft/Right hasta que su propia
 *  probabilidad de cambio baja del 2 % (o 10 s).
 *  Diferencia con NAP: el paso de tiempo es el real entre imágenes (la app no va a 20 Hz fijos); con dt = 0,05 es
 *  idéntico (evals/nap-control/NapDesireTest contra el Python de NAP). */
public final class NapDesire {
    public static final int NONE = 0, LANE_CHANGE_LEFT = 3, LANE_CHANGE_RIGHT = 4, DESIRE_LEN = 8;
    public static final int OFF = 0, PRE = 1, STARTING = 2, FINISHING = 3;           // LaneChangeState
    public static final int DIR_NONE = 0, DIR_LEFT = 1, DIR_RIGHT = 2;                 // LaneChangeDirection
    static final double LANE_CHANGE_SPEED_MIN = 20 * 0.44704, LANE_CHANGE_TIME_MAX = 10.;

    public int laneChangeState = OFF, laneChangeDirection = DIR_NONE, desire = NONE;
    public double laneChangeTimer, laneChangeLlProb = 1.0, keepPulseTimer;
    boolean prevOneBlinker;

    /** DesireHelper.update. steeringTorque con el signo de NAP (carState: + = izquierda). */
    public int update(boolean leftBlinker, boolean rightBlinker, boolean steeringPressed, double steeringTorque, double vEgo,
                      boolean leftBlindspot, boolean rightBlindspot, boolean lateralActive, double laneChangeProb, double dt) {
        boolean oneBlinker = leftBlinker != rightBlinker;
        boolean below = vEgo < LANE_CHANGE_SPEED_MIN;
        if (!lateralActive || laneChangeTimer > LANE_CHANGE_TIME_MAX) {
            laneChangeState = OFF; laneChangeDirection = DIR_NONE;
        } else {
            if (laneChangeState == OFF && oneBlinker && !prevOneBlinker && !below) {
                laneChangeState = PRE; laneChangeLlProb = 1.0;
                laneChangeDirection = leftBlinker ? DIR_LEFT : DIR_RIGHT;
            } else if (laneChangeState == PRE) {
                laneChangeDirection = leftBlinker ? DIR_LEFT : DIR_RIGHT;
                boolean torqueApplied = steeringPressed && ((steeringTorque > 0 && laneChangeDirection == DIR_LEFT)
                        || (steeringTorque < 0 && laneChangeDirection == DIR_RIGHT));
                boolean blindspot = (leftBlindspot && laneChangeDirection == DIR_LEFT) || (rightBlindspot && laneChangeDirection == DIR_RIGHT);
                if (!oneBlinker || below) { laneChangeState = OFF; laneChangeDirection = DIR_NONE; }
                else if (torqueApplied && !blindspot) laneChangeState = STARTING;
            } else if (laneChangeState == STARTING) {
                laneChangeLlProb = Math.max(laneChangeLlProb - 2 * dt, 0.0);
                if (laneChangeProb < 0.02 && laneChangeLlProb < 0.01) laneChangeState = FINISHING;
            } else if (laneChangeState == FINISHING) {
                laneChangeLlProb = Math.min(laneChangeLlProb + dt, 1.0);
                if (laneChangeLlProb > 0.99) {
                    laneChangeDirection = DIR_NONE;
                    laneChangeState = oneBlinker ? PRE : OFF;
                }
            }
        }
        if (laneChangeState == OFF || laneChangeState == PRE) laneChangeTimer = 0.0;
        else laneChangeTimer += dt;
        prevOneBlinker = oneBlinker;
        desire = (laneChangeState == STARTING || laneChangeState == FINISHING)
                ? (laneChangeDirection == DIR_LEFT ? LANE_CHANGE_LEFT : laneChangeDirection == DIR_RIGHT ? LANE_CHANGE_RIGHT : NONE) : NONE;
        if (laneChangeState == OFF || laneChangeState == STARTING) keepPulseTimer = 0.0;
        else if (laneChangeState == PRE) {
            keepPulseTimer += dt;
            if (keepPulseTimer > 1.0) keepPulseTimer = 0.0;
        }
        return desire;
    }

    /** probabilidad de cambio de carril = softmax(desire_state)[3] + [4], desire_state = logits 990..997 de la política. */
    public static double laneChangeProb(float[] policyOut, int at) {
        double m = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < DESIRE_LEN; i++) m = Math.max(m, policyOut[at + i]);
        double s = 0; double[] e = new double[DESIRE_LEN];
        for (int i = 0; i < DESIRE_LEN; i++) { e[i] = Math.exp(policyOut[at + i] - m); s += e[i]; }
        return (e[LANE_CHANGE_LEFT] + e[LANE_CHANGE_RIGHT]) / s;
    }

    // ---------- pulso (modeld.ModelState.run + InputQueues 'pulse'), por hora de captura ----------
    static final long SLOT_NS = 200_000_000L;
    private final float[] prev = new float[DESIRE_LEN];
    private final long[] pulseT = new long[128]; private final int[] pulseD = new int[128]; private int pulseN, pulseHead;

    /** Una imagen: el deseo de este momento (vec_desire) → pulso en el flanco de subida (sin la casilla 0). */
    public void push(int desireNow, long tNs) {
        float[] vec = new float[DESIRE_LEN];
        if (desireNow >= 0 && desireNow < DESIRE_LEN) vec[desireNow] = 1;
        vec[0] = 0;
        int fired = -1;
        for (int i = 0; i < DESIRE_LEN; i++) { if (vec[i] - prev[i] > .99f) fired = i; prev[i] = vec[i]; }
        if (fired < 0) return;
        pulseT[pulseHead] = tNs; pulseD[pulseHead] = fired;
        pulseHead = (pulseHead + 1) % pulseT.length; pulseN = Math.min(pulseN + 1, pulseT.length);
    }

    /** Las 25 casillas (25 × 8) para la política en tNs: la casilla k cubre (tNs - (25-k)·0,2 s, tNs - (24-k)·0,2 s]. */
    public void fill(float[] desireBuf, long tNs) {
        java.util.Arrays.fill(desireBuf, 0f);
        int ultima = desireBuf.length / DESIRE_LEN - 1;   // 24 en 0.11.1, 32 en Scarab
        for (int j = 0; j < pulseN; j++) {
            int i = (pulseHead - 1 - j + pulseT.length) % pulseT.length;
            long age = tNs - pulseT[i];
            if (age < 0) continue;
            long slotFromEnd = age / SLOT_NS;                 // 0 = la casilla 24
            if (slotFromEnd > ultima) break;
            desireBuf[(int) (ultima - slotFromEnd) * DESIRE_LEN + pulseD[i]] = 1f;
        }
    }
}
