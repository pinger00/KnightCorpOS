package ai.flow.android.can;

import java.util.ArrayList;
import java.util.List;

/**
 * The panda's USB protocol, only what a LISTENER needs (PrexPilot 1.19). Pure Java, no Android: tested on the PC
 * (can-app/tests). Ported from can-lectura/grabar.py and the python library of the firmware in the driver's Red
 * Panda (commaai/panda 2b70e283: health packet 16, CAN packet 4).
 *
 * Safety: the only vendor requests this class lets through: SAFETY_SILENT (0xDC, mode 0, the only mode change),
 * heartbeat 0xF3 with engaged=0, power saving off (0xE7, 0), USB stream reset (0xC0), and the health and version
 * reads. There is no bulk OUT: the endpoint that sends CAN frames is never opened.
 * 1.19c: no 0xF8 (heartbeat checks off) any more. grabar.py sends it, and then the panda never sleeps after the host
 * goes away (firmware main.c: only a missing heartbeat enables power save), so a panda left on the harness kept
 * draining the 12 V battery. Now the recorder sends a heartbeat (engaged=0) every 0.5 s; if the phone, the app or
 * the cable goes, the firmware sets SILENT and power save by itself after 2 s (ignition off) or 5 s (on).
 * */
public final class PandaProtocol {
    private PandaProtocol() {}

    /** 0xBBAA: comma's old firmware; 0x3801: comma's registered VID, used by NAP's firmware (after the flash). */
    public static final int[] VIDS = {0xBBAA, 0x3801};
    public static final int[] PIDS = {0xDDEE, 0xDDCC};

    public static final int REQUEST_OUT = 0x40;   // vendor | device | host-to-device
    public static final int REQUEST_IN = 0xC0;    // vendor | device | device-to-host

    public static final int SET_SAFETY_MODE = 0xDC;
    public static final int HEARTBEAT = 0xF3;
    public static final int SET_POWER_SAVE = 0xE7;
    public static final int COMMS_RESET = 0xC0;
    public static final int HEALTH = 0xD2;
    public static final int PACKET_VERSIONS = 0xDD;

    public static final int SAFETY_SILENT = 0;
    public static final int CAN_PACKET_VERSION = 4;
    /**
     * Health packet versions this listener knows, and their sizes. 16 = comma's DEV-2b70e283, 58 bytes, struct
     * "<IIIIIIIIBBBBBHBBBHfBBHBHHB"; 18 = NAP's DEV-282fae70, 59 bytes, "<IIIIIIIIBBBBBHBBBHfBBHHHBH". Every field
     * read here (bytes 0-41) is in the same place in both; only the tail after spi_error_count differs. Any other
     * version: 0 (not recorded).
     *     */
    public static int healthSize(int version) { return version == 16 ? 58 : version == 18 ? 59 : 0; }
    public static final int CAN_ENDPOINT_IN = 0x81;
    public static final int READ_SIZE = 16384;         // as the library: max batch + reserve
    static final int HEAD = 6;
    static final int[] DLC_TO_LEN = {0, 1, 2, 3, 4, 5, 6, 7, 8, 12, 16, 20, 24, 32, 48, 64};

    public static boolean isPanda(int vid, int pid) {
        boolean known = false;
        for (int v : VIDS) if (v == vid) known = true;
        if (!known) return false;
        for (int p : PIDS) if (p == pid) return true;
        return false;
    }

    /** Bootstub (pid 0xDDEx): never configure nor flash. */
    public static boolean isBootstub(int pid) { return (pid & 0xF0) == 0xE0; }

    /** Throws unless (requestType, request, value, index) is one of the requests a listener may send. */
    public static void checkAllowed(int requestType, int request, int value, int index) {
        boolean ok;
        if (requestType == REQUEST_OUT) {
            switch (request) {
                case SET_SAFETY_MODE: ok = value == SAFETY_SILENT && index == 0; break;
                case SET_POWER_SAVE: ok = value == 0 && index == 0; break;
                case HEARTBEAT: case COMMS_RESET: ok = value == 0 && index == 0; break;   // heartbeat never «engaged»
                default: ok = false;
            }
        } else if (requestType == REQUEST_IN) {
            ok = (request == HEALTH || request == PACKET_VERSIONS) && value == 0 && index == 0;
        } else ok = false;
        if (!ok) throw new SecurityException(String.format(java.util.Locale.ROOT,
                "petición USB no permitida a un lector: tipo 0x%02X req 0x%02X valor %d índice %d", requestType, request, value, index));
    }

    /** The fields of the health packet that matter for listening. */
    public static final class Health {
        public final long uptime, voltageMv, faults;
        public final int ignitionLine, ignitionCan, controlsAllowed, harness, safetyMode, powerSave, heartbeatLost;
        Health(byte[] b) {
            uptime = u32(b, 0); voltageMv = u32(b, 4); faults = u32(b, 28);
            ignitionLine = b[32] & 0xFF; ignitionCan = b[33] & 0xFF; controlsAllowed = b[34] & 0xFF;
            harness = b[35] & 0xFF; safetyMode = b[36] & 0xFF; powerSave = b[40] & 0xFF; heartbeatLost = b[41] & 0xFF;
        }
        /** Silent and no controls: the only state in which recording goes on. */
        public boolean listening() { return safetyMode == SAFETY_SILENT && controlsAllowed == 0; }
    }

    public static Health parseHealth(byte[] b, int len) {
        if (b == null || (len != healthSize(16) && len != healthSize(18)) || b.length < len)
            throw new IllegalStateException("salud de la panda de " + len + " bytes, se esperaban 58 (v16) o 59 (v18)");
        return new Health(b);
    }

    static long u32(byte[] b, int o) {
        return (b[o] & 0xFFL) | (b[o + 1] & 0xFFL) << 8 | (b[o + 2] & 0xFFL) << 16 | (b[o + 3] & 0xFFL) << 24;
    }

    /** One CAN frame as the panda reports it. returned/rejected: the panda tried to SEND it (must never happen). */
    public static final class Frame {
        public final long address; public final int bus; public final byte[] data; public final boolean returned, rejected;
        Frame(long address, int bus, byte[] data, boolean returned, boolean rejected) {
            this.address = address; this.bus = bus; this.data = data; this.returned = returned; this.rejected = rejected;
        }
        public boolean sent() { return returned || rejected; }
    }

    /** Corrupt USB stream: stop and resynchronise (comms reset) rather than record garbage. */
    public static final class ChecksumException extends Exception {
        ChecksumException(String m) { super(m); }
    }

    /**
     * Joins bulk reads into frames, like unpack_can_buffer: a frame split across two reads waits for the next one.
     * Header (6 bytes): dlc<<4 | bus<<1, then (address<<3 | extended<<2 | returned<<1 | rejected) little-endian,
     * then the XOR checksum of header and data, which must give 0.
     */
    public static final class Unpacker {
        private byte[] carry = new byte[0];

        public List<Frame> feed(byte[] buf, int len) throws ChecksumException {
            byte[] dat;
            if (carry.length == 0) { dat = buf; }
            else {
                dat = new byte[carry.length + len];
                System.arraycopy(carry, 0, dat, 0, carry.length);
                System.arraycopy(buf, 0, dat, carry.length, len);
                len = dat.length;
            }
            List<Frame> out = new ArrayList<>();
            int i = 0;
            while (len - i >= HEAD) {
                int dataLen = DLC_TO_LEN[(dat[i] & 0xFF) >> 4];
                if (dataLen > len - i - HEAD) break;
                int x = 0;
                for (int k = 0; k < HEAD + dataLen; k++) x ^= dat[i + k];
                if ((x & 0xFF) != 0) {
                    carry = new byte[0];
                    throw new ChecksumException("trama CAN con suma de control incorrecta en el USB");
                }
                int bus = ((dat[i] & 0xFF) >> 1) & 0x7;
                long word = u32(dat, i + 1);
                boolean returned = ((dat[i + 1] >> 1) & 1) == 1, rejected = (dat[i + 1] & 1) == 1;
                byte[] d = new byte[dataLen];
                System.arraycopy(dat, i + HEAD, d, 0, dataLen);
                out.add(new Frame(word >>> 3, bus, d, returned, rejected));
                i += HEAD + dataLen;
            }
            carry = new byte[len - i];
            System.arraycopy(dat, i, carry, 0, carry.length);
            return out;
        }

        public void reset() { carry = new byte[0]; }
        int pending() { return carry.length; }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** t with four decimals, as grabar.py writes it, without String.format (once per USB batch). */
    public static String time4(double t) {
        long v = Math.round(t * 10000);
        StringBuilder sb = new StringBuilder(12);
        if (v < 0) { sb.append('-'); v = -v; }
        sb.append(v / 10000).append('.');
        String f = Long.toString(v % 10000);
        for (int i = f.length(); i < 4; i++) sb.append('0');
        return sb.append(f).toString();
    }

    /** The CSV line grabar.py writes: t_s,bus,id,data (id in upper-case hex, data in lower-case hex). */
    public static void csvLine(StringBuilder sb, String tS, Frame f) {
        sb.append(tS).append(',').append(f.bus).append(',');
        long a = f.address;
        int start = sb.length();
        do { sb.append(HEX_UP[(int) (a & 0xF)]); a >>>= 4; } while (a != 0);
        for (int i = start, j = sb.length() - 1; i < j; i++, j--) { char c = sb.charAt(i); sb.setCharAt(i, sb.charAt(j)); sb.setCharAt(j, c); }
        sb.append(',');
        for (byte b : f.data) sb.append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        sb.append('\n');
    }

    private static final char[] HEX_UP = "0123456789ABCDEF".toCharArray();
}
