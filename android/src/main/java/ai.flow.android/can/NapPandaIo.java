package ai.flow.android.can;

import ai.flow.common.EpasPanda;
import ai.flow.common.nap.NapControl;
import ai.flow.common.nap.NapDriver;
import ai.flow.common.nap.NapUsbGuard;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import java.util.List;

/** La panda para el modo CONDUCIR de NAP (punto 1): las mismas peticiones que pandad sobre la conexión USB que ya
 *  tiene abierta PandaRecorder. Cada petición pasa por NapUsbGuard (lista blanca); cualquier error lanza y
 *  NapDriver pasa a SILENT. Solo existe mientras dura la sesión USB del lector: al cerrarla queda inválida y
 *  todo lanza. Quién decide si se usa: NapLoop (NapArming). */
final class NapPandaIo implements NapDriver.PandaIo {
    static final int CTRL_TIMEOUT_MS = 100, BULK_TIMEOUT_MS = 10;
    private final UsbDeviceConnection c;
    private final UsbEndpoint out;
    volatile boolean valid = true;
    /** La panda está (o va a estar) fuera de SILENT por orden de NAP: el lector no la da por mala ni manda su latido. */
    volatile boolean expectDriving;
    /** Última vez que NAP la tuvo fuera de SILENT: los ecos de lo enviado pueden llegar un poco después. */
    volatile long lastDrivingNs = Long.MIN_VALUE;

    NapPandaIo(UsbDeviceConnection c, UsbEndpoint out) { this.c = c; this.out = out; }

    private void ctrl(int request, int value, int index) throws Exception {
        if (!valid) throw new IllegalStateException("sesión USB cerrada");
        NapUsbGuard.checkControl(request, value, index);
        int r;
        synchronized (c) { r = c.controlTransfer(PandaProtocol.REQUEST_OUT, request, value, index, null, 0, CTRL_TIMEOUT_MS); }
        if (r < 0) throw new IllegalStateException(String.format(java.util.Locale.ROOT, "la panda no respondió a 0x%02X", request));
    }

    @Override public void setSafety(int mode, int param) throws Exception {
        if (mode != NapDriver.SAFETY_SILENT) { expectDriving = true; lastDrivingNs = System.nanoTime(); }
        ctrl(NapUsbGuard.SET_SAFETY_MODE, mode, param);
        if (mode == NapDriver.SAFETY_SILENT) { lastDrivingNs = System.nanoTime(); expectDriving = false; }
    }

    @Override public void setAlternativeExperience(int v) throws Exception { ctrl(NapUsbGuard.SET_ALT_EXPERIENCE, v, 0); }

    @Override public void heartbeat(boolean engaged) throws Exception { ctrl(NapUsbGuard.HEARTBEAT, engaged ? 1 : 0, 0); lastDrivingNs = System.nanoTime(); }

    @Override public void send(List<NapControl.Tx> frames) throws Exception {
        if (!valid) throw new IllegalStateException("sesión USB cerrada");
        if (out == null) throw new IllegalStateException("la panda no tiene el punto de envío CAN 0x03");
        NapUsbGuard.checkFrames(frames);
        long[] a = new long[frames.size()]; byte[][] d = new byte[frames.size()][]; int[] b = new int[frames.size()];
        for (int i = 0; i < a.length; i++) { NapControl.Tx t = frames.get(i); a[i] = t.addr; d[i] = t.dat; b[i] = t.bus; }
        for (byte[] chunk : EpasPanda.pack(a, d, b, true)) {
            int done = 0;
            while (done < chunk.length) {
                byte[] rest = done == 0 ? chunk : java.util.Arrays.copyOfRange(chunk, done, chunk.length);
                int n = c.bulkTransfer(out, rest, rest.length, BULK_TIMEOUT_MS);
                if (n <= 0) throw new IllegalStateException("USB: la panda no aceptó las tramas (" + n + ")");
                done += n;
            }
        }
    }

    /** ¿Es un eco esperado de lo que NAP mandó? (devuelto, no rechazado, de la lista blanca, mientras manda o hasta
     *  2 s después). */
    boolean expectedEcho(PandaProtocol.Frame f) {
        return f.returned && !f.rejected && NapUsbGuard.frameAllowed((int) f.address, f.bus, f.data.length)
                && (expectDriving || System.nanoTime() - lastDrivingNs < 2_000_000_000L);
    }

    /** ¿Es una trama de NAP que la seguridad de la panda ha rechazado? (NAP lo ignora; aquí se apunta.) */
    boolean rejectedWhileDriving(PandaProtocol.Frame f) {
        return f.rejected && NapUsbGuard.frameAllowed((int) f.address, f.bus, f.data.length)
                && (expectDriving || System.nanoTime() - lastDrivingNs < 2_000_000_000L);
    }
}
