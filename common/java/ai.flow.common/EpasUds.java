package ai.flow.common;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;

/**
 * NAP's UDS client (opendbc/car/uds.py, e99f4dc) as flash_epas.py uses it: CanClient, IsoTpMessage and the
 * UdsClient services it calls, line for line, quirks included. Physical 11-bit addressing, no sub-address,
 * classic CAN. Checked against NAP's Python transfer by transfer (evals/epas/).
 * */
public final class EpasUds {
    public static final class MessageTimeoutError extends Exception { MessageTimeoutError(String m) { super(m); } }
    public static final class NegativeResponseError extends Exception {
        public final int serviceId, errorCode;
        NegativeResponseError(String m, int s, int e) { super(m); serviceId = s; errorCode = e; }
    }

    /** The monotonic clock (seconds), replaceable in tests. */
    public interface Clock { double monotonic(); }
    public static Clock clock = () -> System.nanoTime() / 1e9;   // public only for tests (transport limits)

    // ---------------- CanClient ----------------
    static final class CanClient {
        final EpasPanda panda; final long txAddr, rxAddr; final int bus; final int txTimeoutMs;
        final ArrayDeque<byte[]> rxBuff = new ArrayDeque<>();
        CanClient(EpasPanda panda, long tx, long rx, int bus, int txTimeoutMs) {
            this.panda = panda; txAddr = tx; rxAddr = rx; this.bus = bus; this.txTimeoutMs = txTimeoutMs;
        }
        boolean recvFilter(int b, long addr) { return b == bus && addr == rxAddr; }

        /** NAP keeps reading while every batch is full (>= 254 frames); with a busy bus that never returns to check the
         *  UDS deadline. At most 4 batches here; the rest stays in the panda for the next read. */
        static final int MAX_FULL_BATCHES = 4;

        void recvBuffer(boolean drain) throws Exception {
            for (int batch = 0; batch < MAX_FULL_BATCHES; batch++) {
                List<EpasPanda.Frame> msgs = panda.canRecv();
                if (drain) rxBuff.clear();
                else for (EpasPanda.Frame f : msgs)
                    if (recvFilter(f.bus, f.address) && f.data.length > 0) rxBuff.add(f.data);
                if (msgs.size() < 254) return;
            }
        }

        /** The generator recv(): buffer once, then hand out frames one by one, including any buffered while they
         *  are being handled (send() buffers every 10 frames), as Python's popleft loop does. */
        byte[] recvStart() throws Exception { recvBuffer(false); return rxBuff.poll(); }
        byte[] recvNext() { return rxBuff.poll(); }

        void send(List<byte[]> msgs, double delay) throws Exception {
            for (int i = 0; i < msgs.size(); i++) {
                if (delay != 0 && i != 0) Thread.sleep((long) (delay * 1000));
                byte[] msg = msgs.get(i);
                if (msg.length > 8) throw new IllegalStateException("CAN frame > 8 bytes");
                panda.canSend(txAddr, msg, bus, txTimeoutMs);
                if (i % 10 == 9) recvBuffer(false);
            }
        }
    }

    // ---------------- IsoTpMessage ----------------
    static final class IsoTp {
        final CanClient can; final double timeout; final int maxLen = 8; final byte[] flowControl;
        byte[] txDat; int txLen, txIdx; boolean txDone;
        byte[] rxDat = new byte[0]; int rxLen, rxIdx; boolean rxDone;

        IsoTp(CanClient can, double timeout) {
            this.can = can; this.timeout = timeout;
            flowControl = new byte[]{0x30, 0x00, 0x00, 0, 0, 0, 0, 0};     // block size 0, separation time 0
        }

        static byte[] ljust(byte[] b, int n) { return b.length >= n ? b : Arrays.copyOf(b, n); }
        static byte[] cat(byte[] a, byte[] b) { byte[] r = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, r, a.length, b.length); return r; }
        static byte[] slice(byte[] b, int from, int to) { from = Math.min(from, b.length); to = Math.max(from, Math.min(to, b.length)); return Arrays.copyOfRange(b, from, to); }

        void send(byte[] dat) throws Exception {
            // NAP: `self._can_client.recv(drain=True)` creates a generator nobody iterates, so it reads and drops
            // nothing. Kept as a no-op on purpose: same behaviour as NAP.
            txDat = dat; txLen = dat.length; txIdx = 0; txDone = false;
            rxDat = new byte[0]; rxLen = 0; rxIdx = 0; rxDone = false;
            byte[] msg;
            if (txLen < maxLen) {
                msg = ljust(cat(new byte[]{(byte) txLen}, txDat), maxLen);
                txDone = true;
            } else {
                int ff = 0x1000 | txLen;
                msg = ljust(cat(new byte[]{(byte) (ff >> 8), (byte) ff}, slice(txDat, 0, maxLen - 2)), maxLen - 2);
            }
            can.send(java.util.Collections.singletonList(msg), 0);
        }

        /** Returns the response, or null (non-blocking only, timeout 0). */
        byte[] recv(double timeout) throws Exception {
            double start = clock.monotonic();
            while (true) {
                for (byte[] msg = can.recvStart(); msg != null; msg = can.recvNext()) {
                    rxNext(msg);
                    start = clock.monotonic();
                    if (txDone && rxDone) return rxDat;
                }
                if (timeout == 0) return null;
                if (clock.monotonic() - start > timeout) throw new MessageTimeoutError("timeout waiting for response");
            }
        }

        void rxNext(byte[] rx) throws Exception {
            int type = (rx[0] & 255) >> 4;
            if (type == 0) {                               // single
                check(rxDat.length == 0 || rxDone, "isotp - rx: single frame with active frame");
                int offset;
                if ((rx[0] & 0x0F) == 0 && rx.length > 8) { rxLen = rx[1] & 255; offset = 2; check(rxLen <= 62, "invalid single frame length"); }
                else { rxLen = rx[0] & 0x0F; offset = 1; check(rxLen < maxLen, "isotp - rx: invalid single frame length: " + rxLen); }
                rxDat = slice(rx, offset, offset + rxLen);
                rxIdx = 0; rxDone = true;
            } else if (type == 1) {                        // first
                check(rxDat.length == 0 || rxDone, "isotp - rx: first frame with active frame");
                rxLen = ((rx[0] & 0x0F) << 8) + (rx[1] & 255);
                check(rxLen >= maxLen, "isotp - rx: invalid first frame length: " + rxLen);
                check(rx.length == maxLen, "isotp - rx: invalid CAN frame length: " + rx.length);
                rxDat = slice(rx, 2, rx.length);
                rxIdx = 0; rxDone = false;
                can.send(java.util.Collections.singletonList(flowControl), 0);
            } else if (type == 2) {                        // consecutive
                check(!rxDone, "isotp - rx: consecutive frame with no active frame");
                rxIdx += 1;
                check((rxIdx & 0xF) == (rx[0] & 0xF), "isotp - rx: invalid consecutive frame index");
                int rxSize = rxLen - rxDat.length;
                rxDat = cat(rxDat, slice(rx, 1, 1 + rxSize));
                if (rxLen == rxDat.length) rxDone = true;
            } else if (type == 3) {                        // flow control
                check(!txDone, "isotp - rx: flow control with no active frame");
                check((rx[0] & 255) != 0x32, "isotp - rx: flow-control overflow/abort");
                check((rx[0] & 255) == 0x30 || (rx[0] & 255) == 0x31, "isotp - rx: flow-control transfer state indicator invalid");
                if ((rx[0] & 255) == 0x30) {
                    int delayTs = rx[2] & 0x7F;
                    double delayDiv = (rx[2] & 0x80) == 0 ? 1000. : 10000.;
                    double delaySec = delayTs / delayDiv;
                    int numBytes = maxLen - 1;
                    int start = maxLen - 2 + txIdx * numBytes;
                    int count = rx[1] & 255;
                    int end = count > 0 ? start + count * numBytes : txLen;
                    List<byte[]> txMsgs = new java.util.ArrayList<>();
                    // Python range(start, end, num_bytes): with a block size this runs past tx_len and sends
                    // zero-padded empty consecutive frames, exactly as NAP does.
                    for (int i = start; i < end; i += numBytes) {
                        txIdx += 1;
                        txMsgs.add(ljust(cat(new byte[]{(byte) (0x20 | (txIdx & 0xF))}, slice(txDat, i, i + numBytes)), maxLen));
                    }
                    can.send(txMsgs, delaySec);
                    if (end >= txLen) txDone = true;
                }
            } else {
                throw new IllegalStateException("isotp - rx: invalid frame type: " + type);
            }
        }

        static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    }

    // ---------------- UdsClient ----------------
    final CanClient can;
    public double timeout;
    final double responsePendingTimeout = 10;
    static final double MAX_PENDING_S = 120;   // longest erase seen in the field is seconds; this only catches a stuck ECU

    /** UdsClient(panda, tx_addr, bus=bus, timeout=timeout): rx = tx + 8, tx_timeout 1 s. */
    public EpasUds(EpasPanda panda, long txAddr, int bus, double timeout) {
        can = new CanClient(panda, txAddr, txAddr + 8, bus, 1000);
        this.timeout = timeout;
    }

    byte[] request(int service, Integer subfunction, byte[] data) throws Exception {
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write(service);
        if (subfunction != null) req.write(subfunction);
        if (data != null) req.write(data);
        IsoTp iso = new IsoTp(can, timeout);
        iso.send(req.toByteArray());
        boolean pending = false;
        double started = clock.monotonic();
        while (true) {
            // NAP restarts the 10 s wait on every «response pending» without a total cap.
            if (pending && clock.monotonic() - started > MAX_PENDING_S) throw new MessageTimeoutError("response pending for more than " + MAX_PENDING_S + " s");
            byte[] resp = iso.recv(pending ? responsePendingTimeout : timeout);
            if (resp == null) continue;
            pending = false;
            int sid = resp.length > 0 ? resp[0] & 255 : -1;
            if (sid == 0x7F) {
                int serviceId = resp.length > 1 ? resp[1] & 255 : -1;
                int code = resp.length > 2 ? resp[2] & 255 : -1;
                if (code == 0x78) { pending = true; continue; }
                throw new NegativeResponseError(String.format("service 0x%02x - negative response 0x%02x", serviceId, code), serviceId, code);
            }
            if (service + 0x40 != sid) throw new IllegalStateException("invalid response service id: " + sid);
            if (subfunction != null) {
                int sfn = resp.length > 1 ? resp[1] & 255 : -1;
                if (subfunction != sfn) throw new IllegalStateException("invalid response subfunction: " + sfn);
            }
            return Arrays.copyOfRange(resp, subfunction == null ? 1 : 2, resp.length);
        }
    }

    public void diagnosticSessionControl(int session) throws Exception { request(0x10, session, null); }
    public void ecuReset(int type) throws Exception { request(0x11, type, null); }
    public void testerPresent() throws Exception { request(0x3E, 0x00, null); }

    public byte[] securityAccess(int accessType, byte[] key) throws Exception {
        boolean requestSeed = accessType % 2 != 0;
        if (requestSeed && key.length != 0) throw new IllegalArgumentException("security_key not allowed");
        if (!requestSeed && key.length == 0) throw new IllegalArgumentException("security_key is missing");
        byte[] resp = request(0x27, accessType, key);
        return requestSeed ? resp : null;
    }

    static byte[] be(long v, int n) { byte[] b = new byte[n]; for (int i = 0; i < n; i++) b[i] = (byte) (v >> (8 * (n - 1 - i))); return b; }

    public byte[] readMemoryByAddress(long address, int size) throws Exception {   // 4 address bytes, 1 size byte
        if (address >= 1L << 32) throw new IllegalArgumentException("invalid memory_address");
        if (size >= 1 << 8) throw new IllegalArgumentException("invalid memory_size");
        ByteArrayOutputStream d = new ByteArrayOutputStream();
        d.write(1 << 4 | 4); d.write(be(address, 4)); d.write(be(size, 1));
        return request(0x23, null, d.toByteArray());
    }

    public byte[] routineControl(int type, int routineId, byte[] option) throws Exception {
        byte[] data = IsoTp.cat(be(routineId, 2), option);
        byte[] resp = request(0x31, type, data);
        int id = resp.length >= 2 ? ((resp[0] & 255) << 8) | (resp[1] & 255) : -1;
        if (id != routineId) throw new IllegalStateException("invalid response routine identifier: " + id);
        return Arrays.copyOfRange(resp, 2, resp.length);
    }

    public long requestDownload(long address, long size) throws Exception {   // 4 + 4 bytes, data format 0
        if (address >= 1L << 32) throw new IllegalArgumentException("invalid memory_address");
        if (size >= 1L << 32) throw new IllegalArgumentException("invalid memory_size");
        ByteArrayOutputStream d = new ByteArrayOutputStream();
        d.write(0x00); d.write(4 << 4 | 4); d.write(be(address, 4)); d.write(be(size, 4));
        byte[] resp = request(0x34, null, d.toByteArray());
        int n = resp.length > 0 ? (resp[0] & 255) >> 4 : 0;
        if (n < 1 || n > 4) throw new IllegalStateException("invalid max_num_bytes_len: " + n);
        // NAP's struct.unpack raises on a short answer; no zero padding here either.
        if (resp.length < n + 1) throw new IllegalStateException("truncated request_download response");
        long max = 0;
        for (int i = 1; i <= n; i++) max = max << 8 | (resp[i] & 255);
        return max;
    }

    public byte[] transferData(int seq, byte[] data) throws Exception {
        byte[] resp = request(0x36, null, IsoTp.cat(new byte[]{(byte) seq}, data));
        int id = resp.length > 0 ? resp[0] & 255 : -1;
        if (id != seq) throw new IllegalStateException("invalid block_sequence_count: " + id);
        return Arrays.copyOfRange(resp, 1, resp.length);
    }

    public void requestTransferExit() throws Exception { request(0x37, null, null); }
}
