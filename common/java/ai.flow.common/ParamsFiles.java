package ai.flow.common;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Params without Termux (PrexPilot): one small file per key in /sdcard/flowpilot/params, shared by all the
 * app's processes, same encodings as the original lmdb Params (bools "1"/"0", numbers little-endian). The app
 * used to ask a params server running inside Termux; without it the loading screen waited 45 s and failed.
 * Active with /sdcard/flowpilot/sin-termux (see ParamsInterface).
 * */
public class ParamsFiles extends ParamsInterface {
    static final File DIR = new File("/sdcard/flowpilot/params");
    /** Values a fresh install needs to get past the first-run screens and use metric units. The danger warning (TermsScreen) is never skipped. */
    static final String[][] DEFAULTS = {{"HasAcceptedTerms", "0"}, {"CompletedTrainingVersion", "1"},
            {"IsMetric", "1"}, {"FlowpilotEnabledToggle", "1"},
            {"UserToken", "local"}};   // no flowpilot account: only its existence is checked (SetUpScreen)

    public ParamsFiles() {
        DIR.mkdirs();
        for (String[] kv : DEFAULTS) if (!file(kv[0]).isFile()) write(kv[0], kv[1].getBytes(StandardCharsets.UTF_8));
        // Camera matrix: the same nominal one the app uses when there is none (Camera.fcam_intrinsics), so the
        // flowpilot chessboard screen does not appear on a fresh install. 9 little-endian floats.
        if (!file("CameraMatrix").isFile()) {
            float f = ai.flow.common.transformations.Camera.f_focal_length;
            int[] size = ai.flow.common.transformations.Camera.frameSize;
            ByteBuffer m = le(36);
            for (float v : new float[]{f, 0, size[0] / 2f, 0, f, size[1] / 2f, 0, 0, 1}) m.putFloat(v);
            write("CameraMatrix", m.array());
        }
    }

    static File file(String key) { return new File(DIR, key.replaceAll("[^A-Za-z0-9_.-]", "_")); }

    static void write(String key, byte[] value) {
        try {
            File tmp = new File(DIR, "." + file(key).getName() + ".tmp");
            Files.write(tmp.toPath(), value);
            if (!tmp.renameTo(file(key))) Files.write(file(key).toPath(), value);
        } catch (Exception e) {
            System.out.println("PREXPILOT params: no se pudo guardar " + key + ": " + e);
        }
    }

    static byte[] read(String key) {
        try { File f = file(key); return f.isFile() ? Files.readAllBytes(f.toPath()) : null; }
        catch (Exception e) { return null; }
    }

    static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }
    static ByteBuffer le(byte[] b) { return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); }

    @Override public void putInt(String key, int value) { write(key, le(4).putInt(value).array()); }
    @Override public void putFloat(String key, float value) { write(key, le(4).putFloat(value).array()); }
    @Override public void putShort(String key, short value) { write(key, le(2).putShort(value).array()); }
    @Override public void putLong(String key, long value) { write(key, le(8).putLong(value).array()); }
    @Override public void putDouble(String key, double value) { write(key, le(8).putDouble(value).array()); }
    @Override public void putBool(String key, boolean value) { write(key, (value ? "1" : "0").getBytes(StandardCharsets.UTF_8)); }
    @Override public void put(String key, byte[] value) { write(key, value); }
    @Override public void put(String key, String value) { write(key, value.getBytes(StandardCharsets.UTF_8)); }

    @Override public byte[] getBytes(String key) { return read(key); }
    @Override public int getInt(String key) { byte[] b = read(key); return b == null || b.length < 4 ? 0 : le(b).getInt(); }
    @Override public float getFloat(String key) { byte[] b = read(key); return b == null || b.length < 4 ? 0 : le(b).getFloat(); }
    @Override public short getShort(String key) { byte[] b = read(key); return b == null || b.length < 2 ? 0 : le(b).getShort(); }
    @Override public long getLong(String key) { byte[] b = read(key); return b == null || b.length < 8 ? 0 : le(b).getLong(); }
    @Override public double getDouble(String key) { byte[] b = read(key); return b == null || b.length < 8 ? 0 : le(b).getDouble(); }
    @Override public String getString(String key) { byte[] b = read(key); return b == null ? null : new String(b, StandardCharsets.UTF_8); }
    @Override public boolean getBool(String key) { return "1".equals(getString(key)); }
    @Override public boolean exists(String key) { return file(key).isFile(); }
    @Override public void deleteKey(String key) { file(key).delete(); }
    @Override public boolean existsAndCompare(String key, boolean value) { return exists(key) && getBool(key) == value; }
    @Override public void blockTillExists(String key) throws InterruptedException { while (!exists(key)) Thread.sleep(50); }
    @Override public boolean initialized() { return true; }
}
