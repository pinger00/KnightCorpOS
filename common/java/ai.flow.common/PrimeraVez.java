package ai.flow.common;

import java.io.File;
import java.io.IOException;

/** Móvil nuevo: deja puestas las opciones con las que PrexPilot está probado en el coche. Solo la primera vez: después
 *  manda lo que se elija en Opciones. El permiso para que PrexPilot mueva el volante no está aquí: se da aparte. */
public final class PrimeraVez {
    static final String[] OPCIONES = {
            "modelo-nuevo", "modelo-scarab",                                    // los modelos que pone el instalador
            "can-grabar",                                                       // leer el coche por la panda
            "nap-sombra", "nap-paramsd", "crucero-rapido", "curvas-sombra",     // cálculo de NAP
            "shadow-policy-20hz", "policy-10hz-prueba", "policy-prioridad-igual-prueba",
            "par-temporal-200ms-prueba", "calibracion-agrupada-prueba", "sin-rafagas"};
    /** La última: si está, el móvil ya está preparado. */
    static final String LISTO = "sin-termux";

    private PrimeraVez() { }

    /** true si acaba de prepararlo. */
    public static boolean preparar(File dir) throws IOException {
        File listo = new File(dir, LISTO);
        if (listo.isFile()) return false;
        dir.mkdirs();
        for (String o : OPCIONES) new File(dir, o).createNewFile();
        if (!listo.createNewFile() && !listo.isFile()) throw new IOException("no se pudo crear " + listo);
        return true;
    }

    /** Instalación a medias: ¿está entero alguno de los dos modelos que sabe usar la app? */
    public static boolean hayModelos(File dir) {
        return entero(new File(dir, "selfdrive/assets/models/scarab"), 42_000_000L, 94_000_000L)
                || entero(new File(dir, "selfdrive/assets/models/v0111"), 92_000_000L, 27_000_000L);
    }

    private static boolean entero(File d, long vision, long politica) {
        return new File(d, "vision.mnn").length() >= vision && new File(d, "policy.mnn").length() >= politica;
    }
}
