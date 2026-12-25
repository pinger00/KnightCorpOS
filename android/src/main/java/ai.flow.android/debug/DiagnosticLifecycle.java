package ai.flow.android.debug;

/** Process workload and visible Activity are separate: an older Activity may pause after the new one resumes. */
public final class DiagnosticLifecycle {
    public static final class Snapshot {
        public final String mode, activity;
        public final boolean foreground;
        Snapshot(String mode, String activity, boolean foreground) {
            this.mode=mode; this.activity=activity; this.foreground=foreground;
        }
    }
    private String mode="starting", activity="unknown";
    private boolean foreground;
    public synchronized void start(String nextMode) {
        if (!"starting".equals(nextMode) || "starting".equals(mode)) mode=nextMode;
    }
    public synchronized void activity(String nextMode, String name, boolean visible) {
        if (visible) { start(nextMode); activity=name; foreground=true; }
        else if (activity.equals(name)) foreground=false;
    }
    public synchronized Snapshot snapshot() { return new Snapshot(mode,activity,foreground); }
}
