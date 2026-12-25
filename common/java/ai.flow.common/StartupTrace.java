package ai.flow.common;

/** Monotonic startup stage timings; labels only, no sensor data or credentials. */
public final class StartupTrace {
    private StartupTrace() {}
    public static void mark(String stage) {
        DebugSignals.stage=stage;DebugSignals.event("startup_stage",stage);
        System.err.println("PREXPILOT_STARTUP stage=" + stage + " mono_ms=" + System.nanoTime()/1000000L);
    }
    public static long begin(String stage) {
        mark(stage + ".begin");
        return System.nanoTime();
    }
    public static void end(String stage, long started) {
        DebugSignals.stage=stage+".end";DebugSignals.event("startup_stage",stage+".end");
        System.err.println("PREXPILOT_STARTUP stage=" + stage + ".end mono_ms=" + System.nanoTime()/1000000L
                + " duration_ms=" + Math.max(0L, (System.nanoTime()-started)/1000000L));
    }
}
