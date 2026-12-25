package ai.flow.common;

import java.util.ArrayList;
import java.util.List;

/**
 * The part of NAP's panda library (panda/python/__init__.py, e99f4dc) that flash_epas.py uses, line for
 * line. The USB transfers go through {@link Usb}; on the phone that is Android's UsbDeviceConnection, in the
 * tests a replay of what NAP's Python did against a simulated EPAS (evals/epas/).
 * */
public final class EpasPanda {
    /** The four libusb calls NAP's PandaUsbHandle makes (REQUEST_IN/OUT = vendor, device). */
    public interface Usb {
        void controlWrite(int request, int value, int index, byte[] data) throws Exception;
        byte[] controlRead(int request, int value, int index, int length) throws Exception;
        int bulkWrite(int endpoint, byte[] data, int timeoutMs) throws Exception;
        /** Up to length bytes within timeoutMs; empty when the panda had nothing; null on a transfer error. */
        byte[] bulkRead(int endpoint, int length, int timeoutMs) throws Exception;
        /** Whether the panda is still attached (asked only after repeated read errors). */
        default boolean attached() { return true; }
    }

    /** Libusb's 15 s read would let a stalled panda freeze NAP's 0.1 s UDS waits. The panda answers a read at once
     *  (empty if it has nothing), so 50 ms changes nothing when it works and bounds every wait when not. */
    static final int READ_TIMEOUT_MS = 50, ERRORS_BEFORE_CHECK = 20;
    private int readErrors;

    public static final int CAN_PACKET_VERSION = 4, HEALTH_PACKET_VERSION = 18, CAN_HEALTH_PACKET_VERSION = 5;
    public static final int SAFETY_SILENT = 0, SAFETY_ELM327 = 3;   // cereal car.capnp SafetyModel
    static final int CANPACKET_HEAD_SIZE = 6, PANDA_CAN_CNT = 3, CAN_SEND_TIMEOUT_MS = 10;
    static final int[] DLC_TO_LEN = {0, 1, 2, 3, 4, 5, 6, 7, 8, 12, 16, 20, 24, 32, 48, 64};
    static final byte[] SUPPORTED_HW = {0x07, 0x09, 0x0a, (byte) 0xb1};   // red panda, tres, cuatro, body

    public static final class Frame {
        public final long address; public final byte[] data; public final int bus;
        public Frame(long address, byte[] data, int bus) { this.address = address; this.data = data; this.bus = bus; }
    }

    private final Usb usb;
    private int canVersion;
    private byte[] overflow = new byte[0];
    public final List<String> warnings = new ArrayList<>();

    /** Only keeps the USB: init() makes the transfers, so a failure half way through still leaves an object to
     *  return the panda to SILENT with. */
    public EpasPanda(Usb usb) { this.usb = usb; }

    /** Panda(disable_checks=True, can_speed_kbps=500).connect(): the transfers __init__ makes after opening USB. */
    public void init() throws Exception {
        byte[] v = usb.controlRead(0xdd, 0, 0, 3);                        // get_packets_versions
        canVersion = v.length == 3 ? v[1] & 255 : -1;
        byte[] t = usb.controlRead(0xc1, 0, 0, 0x40);                     // get_type
        boolean supported = false;
        for (byte b : SUPPORTED_HW) supported |= t.length > 0 && t[0] == b;
        if (!supported) warnings.add("WARNING: Using deprecated HW");
        usb.controlWrite(0xf8, 0, 0, new byte[0]);                        // set_heartbeat_disabled
        usb.controlWrite(0xe7, 0, 0, new byte[0]);                        // set_power_save(0)
        usb.controlWrite(0xc0, 0, 0, new byte[0]);                        // can_reset_communications
        for (int bus = 0; bus < PANDA_CAN_CNT; bus++) usb.controlWrite(0xe8, bus, 0, new byte[0]);          // set_canfd_auto(bus, False)
        for (int bus = 0; bus < PANDA_CAN_CNT; bus++) usb.controlWrite(0xde, bus, 500 * 10, new byte[0]);   // set_can_speed_kbps
    }

    public void setSafetyMode(int mode) throws Exception { usb.controlWrite(0xdc, mode, 0, new byte[0]); }

    /** Reads health v18 and says whether the panda is in SILENT with controls_allowed 0 (not part of NAP's script). */
    public boolean confirmSilent() throws Exception {
        byte[] h = usb.controlRead(0xd2, 0, 0, 59);
        return h.length >= 59 && (h[36] & 255) == SAFETY_SILENT && (h[34] & 255) == 0;
    }

    public void canClear(int bus) throws Exception { usb.controlWrite(0xf1, bus, 0, new byte[0]); }

    private void ensureCanVersion() {
        if (canVersion != CAN_PACKET_VERSION)
            throw new IllegalStateException("CAN packet version mismatch: panda's firmware v" + canVersion
                    + ", library v" + CAN_PACKET_VERSION + ". Reflash panda.");
    }

    /** can_send → can_send_many → pack_can_buffer(chunk=True) and bulkWrite until all bytes are taken. */
    public void canSend(long address, byte[] data, int bus, int timeoutMs) throws Exception {
        ensureCanVersion();
        for (byte[] chunk : pack(new long[]{address}, new byte[][]{data}, new int[]{bus}, true)) {
            byte[] tx = chunk;
            while (tx.length > 0) {
                int bs = usb.bulkWrite(3, tx, timeoutMs);
                // NAP's loop would spin forever on 0: no progress is an error here.
                if (bs <= 0 || bs > tx.length) throw new IllegalStateException("USB: la panda no aceptó la trama (" + bs + ")");
                tx = java.util.Arrays.copyOfRange(tx, bs, tx.length);
            }
        }
    }

    /** can_recv: one bulkRead of up to 16384 bytes, unpacked with what was left over last time. */
    public List<Frame> canRecv() throws Exception {
        ensureCanVersion();
        byte[] dat = usb.bulkRead(1, 16384, READ_TIMEOUT_MS);
        if (dat == null) {
            if (++readErrors % ERRORS_BEFORE_CHECK == 0 && !usb.attached()) throw new IllegalStateException("USB: panda desconectada");
            dat = new byte[0];
        } else readErrors = 0;
        byte[] all = new byte[overflow.length + dat.length];
        System.arraycopy(overflow, 0, all, 0, overflow.length);
        System.arraycopy(dat, 0, all, overflow.length, dat.length);
        List<Frame> out = new ArrayList<>();
        overflow = unpack(all, out);
        return out;
    }

    static int checksum(byte[] b, int from, int to) {
        int r = 0;
        for (int i = from; i < to; i++) r ^= b[i] & 255;
        return r;
    }

    static int lenToDlc(int len) {
        for (int i = 0; i < DLC_TO_LEN.length; i++) if (DLC_TO_LEN[i] == len) return i;
        throw new IllegalArgumentException("CAN length " + len);
    }

    /** pack_can_buffer(arr, chunk, fd=False). */
    public static List<byte[]> pack(long[] addr, byte[][] dat, int[] bus, boolean chunk) {
        List<byte[]> snds = new ArrayList<>();
        java.io.ByteArrayOutputStream cur = new java.io.ByteArrayOutputStream();
        for (int k = 0; k < addr.length; k++) {
            long a = addr[k];
            int extended = a >= 0x800 ? 1 : 0;
            long w = (a << 3) | ((long) extended << 2);
            byte[] h = new byte[CANPACKET_HEAD_SIZE + dat[k].length];
            h[0] = (byte) ((lenToDlc(dat[k].length) << 4) | (bus[k] << 1));
            h[1] = (byte) w; h[2] = (byte) (w >> 8); h[3] = (byte) (w >> 16); h[4] = (byte) (w >> 24);
            System.arraycopy(dat[k], 0, h, CANPACKET_HEAD_SIZE, dat[k].length);
            int c = checksum(h, 0, 5) ^ checksum(dat[k], 0, dat[k].length);
            h[5] = (byte) c;
            cur.write(h, 0, h.length);
            if (chunk && cur.size() > 256) { snds.add(cur.toByteArray()); cur.reset(); }
        }
        snds.add(cur.toByteArray());
        return snds;
    }

    /** unpack_can_buffer: frames into out, returns the incomplete tail. */
    static byte[] unpack(byte[] dat, List<Frame> out) {
        int o = 0;
        while (dat.length - o >= CANPACKET_HEAD_SIZE) {
            int len = DLC_TO_LEN[(dat[o] & 255) >> 4];
            int bus = ((dat[o] & 255) >> 1) & 7;
            long address = ((long) (dat[o + 4] & 255) << 24 | (dat[o + 3] & 255) << 16 | (dat[o + 2] & 255) << 8
                    | (dat[o + 1] & 255)) >> 3;
            if (((dat[o + 1] & 255) >> 1 & 1) != 0) bus += 128;
            if ((dat[o + 1] & 1) != 0) bus += 192;
            if (len > dat.length - o - CANPACKET_HEAD_SIZE) break;
            if (checksum(dat, o, o + CANPACKET_HEAD_SIZE + len) != 0)
                throw new IllegalStateException("CAN packet checksum incorrect");
            out.add(new Frame(address, java.util.Arrays.copyOfRange(dat, o + CANPACKET_HEAD_SIZE, o + CANPACKET_HEAD_SIZE + len), bus));
            o += CANPACKET_HEAD_SIZE + len;
        }
        return java.util.Arrays.copyOfRange(dat, o, dat.length);
    }
}
