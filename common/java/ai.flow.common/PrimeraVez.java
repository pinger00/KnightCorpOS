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

    /** Qué le falta al modelo que se va a abrir, o null si está entero. Con Scarab elegido y sin sus ficheros se abre
     *  0.11.1 (ModeloElegido), así que vale con que esté ese. */
    public static String faltaModelo(File dir) {
        if (new File(dir, "modelo-scarab").isFile() && falta(dir, "scarab") == null) return null;
        return falta(dir, "v0111");
    }

    /** El fichero de «modelo» que falta o está a medias, o null. Los tamaños son los de la versión publicada
     *  (instalador/conf/modelos-conduccion.sha256; el instalador comprueba además la huella). */
    static String falta(File dir, String modelo) {
        boolean scarab = modelo.equals("scarab");
        File d = new File(dir, "selfdrive/assets/models/" + modelo);
        if (new File(d, "vision.mnn").length() < (scarab ? 42_617_016L : 92_345_244L)) return modelo + "/vision.mnn";
        if (new File(d, "policy.mnn").length() < (scarab ? 94_839_164L : 27_835_300L)) return modelo + "/policy.mnn";
        return null;
    }
}
