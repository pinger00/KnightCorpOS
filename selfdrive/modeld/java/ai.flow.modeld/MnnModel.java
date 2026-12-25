package ai.flow.modeld;

/** An openpilot 0.11.1 model (vision or policy) run through MNN in PrexPilot. GPU OpenCL at «normal»
 *  precision (vision: ~42 ms, ~4 cm from FP32; pure FP16 is not acceptable) or CPU at full precision. */
public final class MnnModel {
    private long handle;
    private final String outputName;

    static { System.loadLibrary("MNN"); System.loadLibrary("prex_mnn"); }

    public MnnModel(String modelPath, boolean gpu, String outputName) {
        this.outputName = outputName;
        handle = nativeCreate(modelPath, gpu);
        if (handle == 0) throw new IllegalStateException("MNN no pudo cargar " + modelPath);
    }

    public boolean run(String[] names, float[][] inputs, float[] out) {
        return handle != 0 && nativeRun(handle, names, inputs, outputName, out);
    }

    /** Vision with inputs already in MNN's GPU layout (NC4HW4) in direct buffers: no CPU reorder on upload. */
    public boolean runVisionC4(java.nio.FloatBuffer img, java.nio.FloatBuffer bigImg, float[] out) {
        return handle != 0 && nativeRunVisionC4(handle, img, bigImg, out);
    }

    /** MNN's Module (Express) API, as MNN's own ModuleBasic: the Session path on OpenCL can keep running on a
     * stale input. Inputs in plain NCHW, in the order given at creation. */
    public static MnnModel module(String modelPath, boolean gpu, String[] inputNames, String outputName) {
        MnnModel m = new MnnModel(outputName);
        m.moduleHandle = nativeCreateModule(modelPath, gpu, inputNames, outputName);
        if (m.moduleHandle == 0) throw new IllegalStateException("MNN no pudo cargar el módulo " + modelPath);
        return m;
    }
    private long moduleHandle;
    private MnnModel(String outputName) { this.outputName = outputName; }

    public boolean runModule(float[][] inputs, float[] out) {
        return moduleHandle != 0 && nativeRunModule(moduleHandle, inputs, out);
    }

    public void release() {
        if (handle != 0) { nativeRelease(handle); handle = 0; }
        if (moduleHandle != 0) { nativeReleaseModule(moduleHandle); moduleHandle = 0; }
    }
    private static native long nativeCreateModule(String path, boolean gpu, String[] inNames, String outName);
    private static native boolean nativeRunModule(long handle, float[][] inputs, float[] out);
    private static native void nativeReleaseModule(long handle);

    static native boolean nativePackC4(float[] old, float[] current, java.nio.FloatBuffer output, int hw);
    private static native long nativeCreate(String path, boolean gpu);
    private static native boolean nativeRun(long handle, String[] names, float[][] inputs, String outName, float[] out);
    private static native void nativeRelease(long handle);
    private static native boolean nativeRunVisionC4(long handle, java.nio.FloatBuffer img, java.nio.FloatBuffer bigImg, float[] out);
}
