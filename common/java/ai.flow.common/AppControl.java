package ai.flow.common;

/** Reiniciar / cerrar la app desde Ajustes. Una app sin root no puede reiniciar ni apagar el teléfono: estos botones
 *  reinician o cierran PrexPilot. La parte Android los rellena al arrancar (AndroidLauncher); en el PC quedan
 *  vacíos. Con NAP enganchado no hacen nada (cerrar la app es como quitar el USB: la panda deja de recibir y suelta
 *  sin aviso). */
public final class AppControl {
    public static volatile Runnable restart, close;
    /** null si se hizo; si no, el motivo para enseñarlo. */
    public static String run(boolean restartApp) {
        if (ai.flow.common.nap.NapLoop.holding()) return "Suelta PrexPilot primero";
        Runnable r = restartApp ? restart : close;
        if (r == null) return "No disponible";
        r.run();
        return null;
    }
}
