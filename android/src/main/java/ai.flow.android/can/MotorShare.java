package ai.flow.android.can;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * The chassis frames (first only the motor's) to the PREX app on the driver's everyday phone (the V8 and the turbine went in jumps;
 * the NexLink ELM327 gives rpm every few hundred ms, the panda sees them 100 times a second).
 *
 * This P30 rides in airplane mode with Wi-Fi on, joined to the everyday phone's hotspot; that phone is then the Wi-Fi gateway. Up to
 * 20 times a second, the latest unsent DI_torque1 (0x108: rpm, motor torque, accelerator) and DI_torque2 (0x118: gear) and, since
 * 1.41, DI_state (0x368: DI_analogSpeed, what the speedometer shows) heard on bus 0 go to the gateway, UDP port {@link #PORT},
 * exactly as they came. The PREX app decodes them with its own OBD decoder (they are the powertrain's 0x106 / 0x116 as the gateway
 * copies them to the chassis bus, same layout). Nothing leaves the car; with no Wi-Fi nothing is sent. Read only: it never touches
 * the panda, it only copies what was already received.
 *
 * Packet: "PXM1", then per frame: id (2 bytes, big-endian), length (1 byte), data.
 * */
public final class MotorShare {
    public static final int PORT = 47108;
    /**
     * Every chassis frame PREX's dashboard uses, as its decoder lists them (server Chasis.ids = app ChassisCan.IDS):
     * steering angle 0x00E, high-beam stalk 0x045, motor 0x108, gear 0x118, speed 0x155, brake 0x20A, GPS speed/heading
     * 0x2F8, lights/indicators/doors/clock 0x318, tyres 0x31F, parking corners 0x32E/0x33E, UI status 0x338, 12 V 0x348,
     * speedometer/cruise/regen 0x368, EPAS 0x370, GPS 0x3D8. Seat belts 0x201 (SDM1).
     *     */
    static final int[] IDS = {0x00E, 0x045, 0x108, 0x118, 0x155, 0x20A, 0x2F8, 0x318, 0x31F, 0x32E, 0x338, 0x33E, 0x348, 0x368, 0x370, 0x3D8, 0x201};
    static final long PERIOD_MS = 50;
    /** A frame older than this is not sent again (the panda stopped, or the car is asleep). */
    static final long FRESH_NS = 500_000_000L;

    private static final byte[][] data = new byte[IDS.length][];
    private static final long[] at = new long[IDS.length];
    // PXM1 metadata record (zero length), sent only alongside the EPAS sample it describes.
    private static final int EXIT_SOUND_STARTED = 0xffff;
    private static boolean epasExitSoundStarted;
    private static volatile Context app;
    private static Thread thread;

    private MotorShare() { }

    /** From the Panda reading loop. Local audio never depends on this sender. */
    public static void frame(Context context, int bus, long address, byte[] d, long nowNs, boolean exitSoundStarted) {
        if (bus != 0) return;
        int k = -1;
        for (int i = 0; i < IDS.length; i++) if (IDS[i] == address) k = i;
        if (k < 0) return;
        synchronized (data) {
            data[k] = d.clone();
            at[k] = nowNs;
            if (address == 0x370) epasExitSoundStarted = exitSoundStarted;
        }
        if (thread == null) start(context);
    }

    private static synchronized void start(Context context) {
        if (thread != null) return;
        app = context.getApplicationContext();
        thread = new Thread(MotorShare::run, "prex-motor");
        thread.setDaemon(true);
        thread.start();
        PrepareListener.start(context);   // 1.51: «prepara auto» por voz desde PREX
    }

    /** An outgoing packet and the exact sample times it represents. */
    static final class Batch {
        final byte[] bytes;
        final long[] sampleTimes;

        Batch(byte[] bytes, long[] sampleTimes) {
            this.bytes = bytes;
            this.sampleTimes = sampleTimes;
        }

        void markSent(long[] sentAt) {
            for (int i = 0; i < sampleTimes.length; i++) {
                if (sampleTimes[i] != Long.MIN_VALUE) sentAt[i] = sampleTimes[i];
            }
        }
    }

    static Batch packet(byte[][] frames, long[] times, long[] sentAt, long nowNs, boolean exitSoundStarted) {
        int size = 4;
        boolean sendExitSoundMarker = false;
        long[] selected = new long[frames.length];
        java.util.Arrays.fill(selected, Long.MIN_VALUE);
        for (int i = 0; i < frames.length; i++) {
            long age = nowNs - times[i];
            if (frames[i] == null || times[i] <= sentAt[i] || age < 0 || age >= FRESH_NS) continue;
            selected[i] = times[i];
            size += 3 + frames[i].length;
            if (IDS[i] == 0x370) sendExitSoundMarker = exitSoundStarted;
        }
        if (size == 4) return null;
        if (sendExitSoundMarker) size += 3;
        byte[] p = new byte[size];
        p[0] = 'P'; p[1] = 'X'; p[2] = 'M'; p[3] = '1';
        int o = 4;
        for (int i = 0; i < frames.length; i++) {
            if (selected[i] == Long.MIN_VALUE) continue;
            p[o++] = (byte) (IDS[i] >> 8); p[o++] = (byte) IDS[i]; p[o++] = (byte) frames[i].length;
            System.arraycopy(frames[i], 0, p, o, frames[i].length);
            o += frames[i].length;
        }
        if (sendExitSoundMarker) {
            p[o++] = (byte) (EXIT_SOUND_STARTED >> 8);
            p[o++] = (byte) EXIT_SOUND_STARTED;
            p[o] = 0;
        }
        return new Batch(p, selected);
    }

    /** The Wi-Fi gateway (the hotspot phone), or null without Wi-Fi. */
    @SuppressWarnings("deprecation")
    private static InetAddress gateway() {
        try {
            WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            if (w == null || !w.isWifiEnabled()) return null;
            int g = w.getDhcpInfo().gateway;
            if (g == 0) return null;
            return InetAddress.getByAddress(new byte[]{(byte) g, (byte) (g >> 8), (byte) (g >> 16), (byte) (g >> 24)});
        } catch (Exception e) {
            return null;
        }
    }

    private static long napSentAt = Long.MIN_VALUE, accSentAt = Long.MIN_VALUE;

    /** A PXM1 packet with one extra record appended (or a packet with just that record). */
    static byte[] withRecord(byte[] packet, byte[] record) {
        if (record == null) return packet;
        byte[] base = packet != null ? packet : new byte[]{'P', 'X', 'M', '1'};
        byte[] p = java.util.Arrays.copyOf(base, base.length + record.length);
        System.arraycopy(record, 0, p, base.length, record.length);
        return p;
    }

    private static void run() {
        DatagramSocket socket = null;
        InetAddress to = null;
        long lookedAt = 0;
        long[] sentAt = new long[IDS.length];
        java.util.Arrays.fill(sentAt, Long.MIN_VALUE);
        while (true) {
            try {
                long now = System.nanoTime();
                // The gateway changes only when the Wi-Fi does: look it up again every 5 s.
                if (now - lookedAt > 5_000_000_000L) { to = gateway(); lookedAt = now; }
                if (to != null) {
                    Batch batch;
                    long t = System.nanoTime();
                    synchronized (data) { batch = packet(data, at, sentAt, t, epasExitSoundStarted); }
                    // 1.45 «sigue a NAP»: NAP's shadow request rides along (NapSombra.SHARE_ID); the PREX app shows it.
                    long napAt = ai.flow.common.NapSombra.shareAtNs();
                    byte[] nap = ai.flow.common.NapSombra.ENABLED ? ai.flow.common.NapSombra.shareRecord(t, napSentAt) : null;
                    byte[] bytes = withRecord(batch == null ? null : batch.bytes, nap);
                    // 2.20: el estado del crucero adaptativo, cada 0,5 s (la app enciende su botón ACC con él).
                    if (accSentAt == Long.MIN_VALUE || now - accSentAt >= 500_000_000L) {   // 2.29: sin lo primero, la resta se desborda y no salía nunca
                        byte[] acc = ai.flow.common.nap.NapLoop.accRecord();
                        if (acc != null) { bytes = withRecord(bytes, acc); accSentAt = now; }
                    }
                    if (bytes != null) {
                        if (socket == null) socket = new DatagramSocket();
                        socket.send(new DatagramPacket(bytes, bytes.length, to, PORT));
                        if (batch != null) batch.markSent(sentAt);
                        if (nap != null) napSentAt = napAt;
                    }
                }
            } catch (Exception e) {
                // No route (Wi-Fi just dropped) or anything else: try again on the next tick, never stop the panda.
                if (socket != null) { socket.close(); socket = null; }
                lookedAt = 0;
            }
            try { Thread.sleep(PERIOD_MS); } catch (InterruptedException e) { return; }
        }
    }
}
