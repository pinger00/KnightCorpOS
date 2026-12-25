package ai.flow.common;

/** The car's speed for every decision, CAN first (ESP_B 0x155, fresh within 1 s) and the phone GPS only without it.
 *  Before, the mounting aids (level, turn guide, ghost photo) needed a GPS fix to know the car was stopped, so in a
 *  garage or right after start (no network, no A-GPS) none of them showed; the calibrator stopped learning in
 *  tunnels. TrialThermalGuard already did this since 1.32. The speed on the screen stays the GPS one. */
public final class CarSpeed {
    private CarSpeed() {}
    /** m/s, or NaN when neither the CAN nor a GPS fix of the last 3 s gives one. */
    public static float mps() {
        float can = CanStatus.carSpeedMps();
        return Float.isFinite(can) ? can : PhoneSpeed.mps();
    }
}
