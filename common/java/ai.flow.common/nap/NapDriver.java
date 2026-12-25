package ai.flow.common.nap;

import java.util.Collections;
import java.util.List;

/** Lo que en NAP hacen pandad + card alrededor de NapControl, para la app.
 *  - SOMBRA: todo el cálculo, ninguna escritura a la panda (sigue en SILENT, la de PandaRecorder). Es el paso 8.
 *  - CONDUCIR: al empezar, como PandaSafety::configureSafetyMode → ELM327(1), alternative experience 0 y
 *    teslaPreap(37, 0); heartbeat a 10 Hz con engaged = enabled (pandad); las tramas de cada ciclo por bulk 3.
 *    Al parar (o ante cualquier error de USB) → SILENT. Si la app muere sin pasar por aquí: sin 0x488 la EPAS deja de
 *    girar (no hay órdenes que seguir) y la panda vuelve sola a SILENT tras 5 s sin heartbeat (main.c).
 *  La seguridad de la panda (tesla_preap.h de NAP) sigue decidiendo qué tramas pasan. */
public final class NapDriver {
    public static final int SAFETY_SILENT = 0, SAFETY_ELM327 = 3, SAFETY_TESLA_PREAP = 37, SAFETY_PARAM = 0;

    public interface PandaIo {
        void setSafety(int mode, int param) throws Exception;          // 0xdc
        void setAlternativeExperience(int v) throws Exception;          // 0xdf
        void heartbeat(boolean engaged) throws Exception;              // 0xf3
        void send(List<NapControl.Tx> frames) throws Exception;        // bulk 3 (pack_can_buffer)
    }

    public enum Mode { SOMBRA, CONDUCIR }

    public final NapControl control = new NapControl();
    final PandaIo io; final Mode mode;
    long ticks; boolean configured, stopped;
    public String fault;          // primer error de USB (tras él, SILENT y no se vuelve a transmitir)

    public NapDriver(PandaIo io, Mode mode) { this.io = io; this.mode = mode; }

    /** Un ciclo de 10 ms. Devuelve las tramas que NAP mandaría (en SOMBRA no salen; en CONDUCIR ya se han mandado). */
    public List<NapControl.Tx> tick(long tNs, int[] addr, byte[][] dat, int[] bus, int n, long nowMs, double pedidoDeg, int sysEvents) {
        return tick(tNs, addr, dat, bus, n, nowMs, (lat, v, s) -> lat ? (float) pedidoDeg : s, sysEvents);
    }

    public List<NapControl.Tx> tick(long tNs, int[] addr, byte[][] dat, int[] bus, int n, long nowMs, NapControl.Lateral lateral, int sysEvents) {
        control.vigilaEpas = transmitting();
        List<NapControl.Tx> tx = control.step(tNs, addr, dat, bus, n, nowMs, lateral, sysEvents);
        if (mode != Mode.CONDUCIR || stopped || fault != null) { ticks++; return tx; }
        try {
            if (!configured) {
                io.setSafety(SAFETY_ELM327, 1);
                io.setAlternativeExperience(0);
                io.setSafety(SAFETY_TESLA_PREAP, SAFETY_PARAM);
                configured = true;
            }
            if (ticks % 10 == 0) io.heartbeat(control.enabled);
            tx = NapUsbGuard.sinPalancaSinBoton(tx);
            if (!tx.isEmpty()) { NapUsbGuard.checkFrames(tx); io.send(tx); }
        } catch (Exception e) {
            fault = String.valueOf(e);
            silent();
        }
        ticks++;
        return tx;
    }

    /** Una trama fuera de NAP (NapHands: palanca abajo). Solo transmitiendo; mismo filtro y mismo tratamiento de fallo. */
    public boolean extra(NapControl.Tx t) {
        if (!transmitting()) return false;
        try { List<NapControl.Tx> l = NapUsbGuard.sinPalancaSinBoton(Collections.singletonList(t)); if (l.isEmpty()) return false;
            NapUsbGuard.checkFrames(l); io.send(l); return true; }
        catch (Exception e) { fault = String.valueOf(e); silent(); return false; }
    }

    /** Salir de CONDUCIR: SILENT. Idempotente. */
    public void stop() { stopped = true; silent(); }

    void silent() {
        if (mode != Mode.CONDUCIR) return;
        try { io.setSafety(SAFETY_SILENT, 0); } catch (Exception e) { if (fault == null) fault = "SILENT: " + e; }
    }

    public boolean transmitting() { return mode == Mode.CONDUCIR && configured && !stopped && fault == null; }

    static final List<NapControl.Tx> NONE = Collections.emptyList();
}
