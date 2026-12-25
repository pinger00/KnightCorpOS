package ai.flow.common.nap;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** ¿Puede la app TRANSMITIR a la dirección? (punto 1 de DIA-DEL-PARCHE). Hace falta todo:
 *   1. La EPAS está parcheada y verificada: lo apunta la pantalla EPAS al terminar PARCHEAR con código 0 (incluye el
 *      releído del paso 6) en {@link #PATCH_RECORD}, con el número de serie de la panda; RESTAURAR con éxito lo borra.
 *   2. The driver lo ha armado a mano: existe {@link #ARM_FLAG}.
 *   3. La panda conectada es la misma con la que se parcheó.
 *  Si falta algo, el lazo sigue en sombra y la panda en SILENT. Puro, para probarlo en el PC. */
public final class NapArming {
    public static final File PATCH_RECORD = new File(System.getProperty("prex.epas.parcheada", "/sdcard/flowpilot/epas-parcheada"));
    public static final File ARM_FLAG = new File(System.getProperty("prex.nap.conducir", "/sdcard/flowpilot/nap-conducir"));
    private NapArming() { }

    /** Línea del registro del parche: "PARCHEADA <serie de la panda> <fecha>". */
    public static String record(String pandaSerial, String date) { return "PARCHEADA " + pandaSerial + " " + date + "\n"; }

    /** null si se puede transmitir con esta panda; si no, el motivo (para la pantalla y el registro). */
    public static String blocked(File patchRecord, File armFlag, String pandaSerial) {
        if (!patchRecord.isFile()) return "EPAS sin parche verificado";
        String rec;
        try { rec = new String(Files.readAllBytes(patchRecord.toPath()), StandardCharsets.US_ASCII).trim(); }
        catch (Exception e) { return "registro del parche ilegible"; }
        String[] p = rec.split(" ");
        if (p.length < 2 || !p[0].equals("PARCHEADA") || p[1].isEmpty()) return "registro del parche no válido";
        if (!armFlag.isFile()) return "sin armar (falta nap-conducir)";
        if (pandaSerial == null || !pandaSerial.equals(p[1])) return "panda distinta de la del parche";
        return null;
    }
}
