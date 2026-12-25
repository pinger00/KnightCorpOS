package ai.flow.common.nap;

import java.util.List;

/** Lo único que el modo CONDUCIR puede pedir a la panda por USB. Las peticiones de control de pandad para NAP (SILENT,
 *  ELM327(1), teslaPreap(37, 0), alternative experience 0, heartbeat) y, por el punto bulk 3, solo las tramas que
 *  manda NAP en pre-AP: 0x488 (dirección), 0x214 (EPAS), 0x45 (palanca del crucero), bus 0, ≤ 8 bytes. Cualquier otra
 *  cosa lanza SecurityException y la app pasa a SILENT. La seguridad de la panda (tesla_preap.h de NAP) sigue
 *  filtrando por su cuenta. Puro, para probarlo en el PC. */
public final class NapUsbGuard {
    public static final int SET_SAFETY_MODE = 0xDC, SET_ALT_EXPERIENCE = 0xDF, HEARTBEAT = 0xF3;
    private NapUsbGuard() { }

    public static void checkControl(int request, int value, int index) {
        boolean ok;
        switch (request) {
            case SET_SAFETY_MODE:
                ok = index == 0 && (value == NapDriver.SAFETY_SILENT || value == NapDriver.SAFETY_TESLA_PREAP)
                        || index == 1 && value == NapDriver.SAFETY_ELM327;
                break;
            case SET_ALT_EXPERIENCE: ok = value == 0 && index == 0; break;
            case HEARTBEAT: ok = (value == 0 || value == 1) && index == 0; break;
            default: ok = false;
        }
        if (!ok) throw new SecurityException(String.format(java.util.Locale.ROOT,
                "petición USB no permitida al conducir: req 0x%02X valor %d índice %d", request, value, index));
    }

    public static boolean frameAllowed(int addr, int bus, int len) {
        return bus == 0 && len >= 0 && len <= 8 && (addr == 0x488 || addr == 0x214 || addr == 0x45);
    }

    /** Botón del crucero (el del LED): bit 6 del byte 0 de 0x45. Toda trama imitada copia el de la última trama real. */
    public static boolean botonCrucero(NapControl.Tx t) { return t.addr == 0x45 && t.dat.length > 0 && (t.dat[0] & 0x40) != 0; }
    public static int palancaQuitadas;
    /** Barrera final: sin el botón del crucero encendido no sale NINGUNA orden de palanca (0x45); la dirección (0x488,
     *  0x214) sigue. Se quitan sin error para no cortar la dirección. */
    public static List<NapControl.Tx> sinPalancaSinBoton(List<NapControl.Tx> frames) {
        boolean quitar = false;
        for (NapControl.Tx t : frames) if (t.addr == 0x45 && !botonCrucero(t)) quitar = true;
        if (!quitar) return frames;
        List<NapControl.Tx> r = new java.util.ArrayList<>(frames.size());
        for (NapControl.Tx t : frames) { if (t.addr == 0x45 && !botonCrucero(t)) palancaQuitadas++; else r.add(t); }
        return r;
    }

    public static void checkFrames(List<NapControl.Tx> frames) {
        for (NapControl.Tx t : frames)
            if (!frameAllowed(t.addr, t.bus, t.dat.length))
                throw new SecurityException(String.format(java.util.Locale.ROOT, "trama no permitida al conducir: 0x%X bus %d", t.addr, t.bus));
    }
}
