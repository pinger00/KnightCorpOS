import ai.flow.common.EpasPanda;
import ai.flow.common.EpasUds;

/** Transport cases: bounded waits, no progress, unplugged. */
public final class EpasTransportTest {
    static class Fake implements EpasPanda.Usb {
        double seconds; int writes, reads; int writeReturns = -1; boolean present = true, errors;   // writeReturns -1: accept the whole frame
        public void controlWrite(int r, int v, int i, byte[] d) { }
        public byte[] controlRead(int r, int v, int i, int len) { return r == 0xdd ? new byte[]{18, 4, 5} : new byte[]{7}; }
        public int bulkWrite(int ep, byte[] d, int t) { writes++; return writeReturns < 0 ? d.length : writeReturns; }
        public byte[] bulkRead(int ep, int len, int timeoutMs) {
            reads++;
            seconds += Math.min(15, timeoutMs / 1000.0);    // a stalled panda: every read takes as long as it is allowed
            return errors ? null : new byte[0];
        }
        public boolean attached() { return present; }
    }
    public static void main(String[] a) throws Exception {
        Fake usb = new Fake();
        EpasPanda panda = new EpasPanda(usb);
        panda.init();
        EpasUds.clock = () -> usb.seconds;
        EpasUds uds = new EpasUds(panda, 0x730, 0, 0.1);
        try { uds.testerPresent(); throw new AssertionError("no hubo límite"); }
        catch (Exception e) { if (!(e instanceof EpasUds.MessageTimeoutError)) throw e; }
        if (usb.seconds > 0.2) throw new AssertionError("espera de " + usb.seconds + " s con límite 0,1 s");
        System.out.printf("ok  límite UDS 0,1 s con la panda parada: devuelve a los %.2f s%n", usb.seconds);
        usb.writeReturns = 1;   // accepted the first byte: still progress, then 0
        try { panda.canSend(0x730, new byte[8], 0, 10); } catch (IllegalStateException e) { }
        int before = usb.writes; usb.writeReturns = 0;
        try { panda.canSend(0x730, new byte[8], 0, 10); throw new AssertionError("reintentó sin avance"); }
        catch (IllegalStateException e) { if (usb.writes - before != 1) throw new AssertionError("llamadas sin avance: " + (usb.writes - before)); System.out.println("ok  envío sin avance: " + e.getMessage()); }
        usb.errors = true; usb.present = false;
        try { for (int i = 0; i < 100; i++) panda.canRecv(); throw new AssertionError("no notó la desconexión"); }
        catch (IllegalStateException e) { System.out.println("ok  " + e.getMessage() + " tras " + usb.reads + " lecturas"); }
        // A bus full of other frames (every read a full batch of 254) must not hold the UDS deadline.
        Fake busy = new Fake() {
            public byte[] bulkRead(int ep, int len, int t) {
                seconds += t / 1000.0;
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                for (int i = 0; i < 254; i++) { byte[] f = {(byte) 0x80, (byte) (0x123 << 3), (byte) (0x123 >> 5), 0, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8};
                    int c = 0; for (int k = 0; k < f.length; k++) if (k != 5) c ^= f[k] & 255; f[5] = (byte) c; o.write(f, 0, f.length); }
                return o.toByteArray();
            }
        };
        EpasPanda p2 = new EpasPanda(busy); p2.init();
        EpasUds.clock = () -> busy.seconds;
        try { new EpasUds(p2, 0x730, 0, 0.1).testerPresent(); throw new AssertionError("no hubo límite"); }
        catch (Exception e) { if (!(e instanceof EpasUds.MessageTimeoutError)) throw e; }
        if (busy.seconds > 0.35) throw new AssertionError("con tráfico ajeno la espera llegó a " + busy.seconds + " s");
        System.out.printf("ok  límite UDS 0,1 s con el bus lleno de tráfico ajeno: devuelve a los %.2f s%n", busy.seconds);
        // An EPAS that answers «response pending» forever: the request must give up at the total cap (120 s).
        final byte[] pend = EpasPanda.pack(new long[]{0x738}, new byte[][]{{0x03, 0x7F, 0x3E, 0x78, 0, 0, 0, 0}}, new int[]{0}, false).get(0);
        Fake stuck = new Fake() {
            public byte[] bulkRead(int ep, int len, int t) { seconds += 5; return pend; }
        };
        EpasPanda p3 = new EpasPanda(stuck); p3.init();
        EpasUds.clock = () -> stuck.seconds;
        try { new EpasUds(p3, 0x730, 0, 1).testerPresent(); throw new AssertionError("esperó para siempre"); }
        catch (Exception e) { if (!(e instanceof EpasUds.MessageTimeoutError)) throw e; }
        if (stuck.seconds > 130) throw new AssertionError("tope de pendientes superado: " + stuck.seconds + " s");
        System.out.printf("ok  EPAS «pendiente» para siempre: abandona a los %.0f s (tope 120 s)%n", stuck.seconds);
        System.out.println("TODO OK");
    }
}
