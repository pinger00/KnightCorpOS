package ai.flow.common.nap;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Port a Java del CANParser/CANPacker de NAP (opendbc/can/parser.py y packer.py), línea a línea. La DBC
 *  tesla_preap no tiene checksums ni contadores de recepción, pero se conservan las reglas de validez por
 *  tiempo (timeouts aprendidos por frecuencia, can_invalid_cnt, bus_timeout) tal cual. */
public final class NapCan {
    private NapCan() {}

    public static final int MAX_BAD_COUNTER = 5, CAN_INVALID_CNT = 5;

    public static final class Sig {
        public final String name; public final int lsb, msb, size; public final boolean signed, little;
        public final double factor, offset;
        public Sig(String name, int lsb, int msb, int size, boolean signed, double factor, double offset, boolean little) {
            this.name = name; this.lsb = lsb; this.msb = msb; this.size = size; this.signed = signed;
            this.factor = factor; this.offset = offset; this.little = little;
        }
    }

    public static final class Msg {
        public final String name; public final int address, size; public final Sig[] sigs;
        final Map<String, Sig> byName = new HashMap<>();
        public Msg(String name, int address, int size, Sig[] sigs) {
            this.name = name; this.address = address; this.size = size; this.sigs = sigs;
            for (Sig s : sigs) byName.put(s.name, s);
        }
        public Sig sig(String n) { Sig s = byName.get(n); if (s == null) throw new IllegalArgumentException(name + "." + n); return s; }
    }

    static long getRawValue(byte[] dat, Sig sig) {
        long ret = 0;
        int i = sig.msb / 8, bits = sig.size;
        while (0 <= i && i < dat.length && bits > 0) {
            int lsb = (sig.lsb / 8) == i ? sig.lsb : i * 8;
            int msb = (sig.msb / 8) == i ? sig.msb : (i + 1) * 8 - 1;
            int size = msb - lsb + 1;
            long d = ((dat[i] & 0xFF) >> (lsb - (i * 8))) & ((1L << size) - 1);
            ret |= d << (bits - size);
            bits -= size;
            i = sig.little ? i - 1 : i + 1;
        }
        return ret;
    }

    static void setValue(byte[] msg, Sig sig, long ival) {
        int i = sig.lsb / 8, bits = sig.size;
        if (sig.size < 64) ival &= (1L << sig.size) - 1;
        while (0 <= i && i < msg.length && bits > 0) {
            int shift = (sig.lsb / 8) == i ? sig.lsb % 8 : 0;
            int size = Math.min(bits, 8 - shift);
            int mask = ((1 << size) - 1) << shift;
            msg[i] = (byte) ((msg[i] & ~mask) | (int) ((ival & ((1L << size) - 1)) << shift));
            bits -= size;
            ival >>= size;
            i = sig.little ? i + 1 : i - 1;
        }
    }

    /** CANPacker.pack sin contadores ni checksums automáticos (la DBC no los define para estos mensajes). */
    public static byte[] pack(Msg msg, LinkedHashMap<String, Double> values) {
        byte[] dat = new byte[msg.size];
        for (Map.Entry<String, Double> e : values.entrySet()) {
            Sig sig = msg.sig(e.getKey());
            long ival = (long) Math.floor((e.getValue() - sig.offset) / sig.factor + 0.5);
            if (ival < 0) ival = (1L << sig.size) + ival;
            setValue(dat, sig, ival);
        }
        return dat;
    }

    static final class MessageState {
        final Msg msg; final boolean ignoreAlive;
        double frequency = 0.0, timeoutThreshold = 1e5;
        double[] vals; boolean hasVals;
        final ArrayDeque<Long> timestamps = new ArrayDeque<>();
        long firstSeenNanos = 0;
        MessageState(Msg msg, boolean ignoreAlive) { this.msg = msg; this.ignoreAlive = ignoreAlive; vals = new double[msg.sigs.length]; }

        boolean parse(long nanos, byte[] dat) {
            double[] tmp = new double[msg.sigs.length];
            if (firstSeenNanos == 0) firstSeenNanos = nanos;
            for (int i = 0; i < msg.sigs.length; i++) {
                Sig sig = msg.sigs[i];
                long t = getRawValue(dat, sig);
                if (sig.signed) t -= ((t >> (sig.size - 1)) & 0x1) * (1L << sig.size);
                tmp[i] = t * sig.factor + sig.offset;
            }
            System.arraycopy(tmp, 0, vals, 0, tmp.length); hasVals = true;
            if (timestamps.size() == 500) timestamps.pollFirst();
            timestamps.addLast(nanos);
            if (frequency < 1e-5 && timestamps.size() >= 3) {
                double dt = (timestamps.peekLast() - timestamps.peekFirst()) * 1e-9;
                if ((dt > 1.0 || timestamps.size() >= 500) && dt != 0) {
                    frequency = Math.min(timestamps.size() / dt, 100.0);
                    timeoutThreshold = (1_000_000_000 / frequency) * 10;
                }
            }
            return true;
        }

        boolean valid(long currentNanos) {
            if (ignoreAlive) return true;
            if (timestamps.isEmpty()) return false;
            return (currentNanos - timestamps.peekLast()) <= timeoutThreshold;
        }
    }

    /** CANParser de NAP para un bus. msgs[i] con freq[i]: NaN = ignore_alive, 0 = aprender la frecuencia. */
    public static final class Parser {
        final int bus;
        final LinkedHashMap<Integer, MessageState> states = new LinkedHashMap<>();
        int canInvalidCnt = CAN_INVALID_CNT;
        long lastNonemptyNanos = 0, lastUpdateNanos = 0;

        public Parser(int bus, Msg[] msgs, double[] freqs) {
            this.bus = bus;
            for (int k = 0; k < msgs.length; k++) {
                double f = freqs[k];
                MessageState st = new MessageState(msgs[k], Double.isNaN(f));
                double freq = 1;
                if (f > 0) { st.frequency = f; freq = f; }
                st.timeoutThreshold = (1_000_000_000 / freq) * 10;
                states.put(msgs[k].address, st);
            }
        }

        /** Valor actual (0.0 hasta la primera trama), como vl[msg][sig]. */
        public double vl(Msg m, String sig) {
            MessageState st = states.get(m.address);
            for (int i = 0; i < m.sigs.length; i++) if (m.sigs[i].name.equals(sig)) return st.vals[i];
            throw new IllegalArgumentException(sig);
        }

        /** 2.15: ¿ha llegado la trama m en los últimos maxAgeNanos (con la hora de update)? No cambia la validez de NAP. */
        public boolean recibido(Msg m, long maxAgeNanos) {
            MessageState st = states.get(m.address);
            return st != null && !st.timestamps.isEmpty() && lastUpdateNanos - st.timestamps.peekLast() <= maxAgeNanos;
        }

        public boolean busTimeout() {
            boolean ignoreAlive = true;
            for (MessageState s : states.values()) ignoreAlive &= s.ignoreAlive;
            double thr = 500 * 1_000_000;
            for (MessageState s : states.values()) if (s.timeoutThreshold > 0) thr = Math.min(thr, s.timeoutThreshold);
            return ((lastUpdateNanos - lastNonemptyNanos) > thr) && !ignoreAlive;
        }

        public boolean canValid() {
            boolean valid = true;
            for (MessageState s : states.values()) if (!s.valid(lastUpdateNanos)) valid = false;
            canInvalidCnt = valid ? 0 : Math.min(canInvalidCnt + 1, CAN_INVALID_CNT);
            return canInvalidCnt < CAN_INVALID_CNT;
        }

        /** Un ciclo de card: todas las tramas recibidas desde el anterior, con su hora común t. */
        public void update(long t, int[] addr, byte[][] dat, int[] src, int n) {
            boolean busEmpty = true;
            for (int k = 0; k < n; k++) {
                if (src[k] != bus) continue;
                busEmpty = false;
                MessageState st = states.get(addr[k]);
                if (st == null || dat[k].length > 64) continue;
                st.parse(t, dat[k]);
            }
            if (!busEmpty) lastNonemptyNanos = t;
            lastUpdateNanos = t;
        }
    }
}
