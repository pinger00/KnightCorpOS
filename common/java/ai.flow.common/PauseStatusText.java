package ai.flow.common;
/** Presentation only. Never controls camera, inference, brightness or thermal policy. */
public final class PauseStatusText {
    private PauseStatusText() {}
    /** 1.50: con el modelo dormido hasta el doble tirón (NapWake). */
    public static String message(boolean heat, boolean parked, boolean asleep) {
        if (heat || parked) return message(heat, parked);
        if (asleep) return "Dormido: doble tiron para despertar";
        return message(false, false);
    }
    public static String message(boolean heat, boolean parked) {
        if (heat && parked) return "Pausa por temperatura y por estar parado";
        if (heat) return "Pausa por temperatura";
        if (parked) return "Pausa por estar parado";
        return "Vision en pausa";
    }
}
