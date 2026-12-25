package ai.flow.modeld;

public abstract class ModelExecutor {
    protected volatile boolean thermalPaused = false;
    public void setThermalPaused(boolean paused) { thermalPaused = paused; }
    public boolean isThermalPaused() { return thermalPaused; }
    /** Thermal frame-rate cap in fps, 0 = none (PrexPilot, stepped thermal policy). */
    protected volatile float thermalFpsCap = 0f;
    public void setThermalFpsCap(float fps) { thermalFpsCap = fps; }
    public void init(){}
    public long getIterationRate(){return 0;}
    /** Model outputs per second over the last measuring window (PrexPilot). */
    public float getFps(){return 0;}
    public float getFrameDropPercent() {return 0f;}
    public boolean isRunning() {return false;}
    public boolean isInitialized() {return false;}
    public void dispose(){}
    public void stop() {}
    public void start() {}
}
