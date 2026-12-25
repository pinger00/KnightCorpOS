package ai.flow.common;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;

/** Opt-in, one-client diagnostic exporter. It cannot receive control or CAN commands. */
public final class ShadowUsbBench {
    private static final int PORT = 49183;
    private static volatile ShadowUsbBench serving;

    private final ArrayBlockingQueue<Supplier<String>> messages = new ArrayBlockingQueue<>(64);
    private volatile boolean streaming;
    private volatile boolean overflow;

    private final BooleanSupplier playNotice;
    private boolean watching;
    private boolean warned;

    private ShadowUsbBench(BooleanSupplier playNotice) {
        this.playNotice = playNotice;
    }

    public static void start(String token, BooleanSupplier playNotice) {
        if (token == null || !token.matches("[0-9a-f]{32}") || serving != null) return;
        ShadowUsbBench bench = new ShadowUsbBench(playNotice);
        serving = bench;
        Thread worker = new Thread(() -> bench.serve(token), "prex-usb-shadow");
        worker.setDaemon(true);
        worker.start();
    }

    public static boolean configured() {
        return serving != null;
    }

    public static boolean active() {
        ShadowUsbBench bench = serving;
        return bench != null && bench.streaming && !bench.overflow;
    }

    public static void offer(Supplier<String> message) {
        ShadowUsbBench bench = serving;
        if (bench != null && bench.streaming && !bench.overflow && !bench.messages.offer(message)) {
            bench.overflow = true;
        }
    }

    private void serve(String token) {
        try (ServerSocket server = new ServerSocket(PORT, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(30_000);
            try (Socket client = server.accept()) {
                client.setSoTimeout(3000);
                client.setTcpNoDelay(true);
                InputStream in = client.getInputStream();
                if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.US_ASCII),
                        readLine(in).getBytes(StandardCharsets.US_ASCII))) return;
                String nonce = readLine(in);
                long received = System.nanoTime();
                if (!nonce.matches("[0-9a-f]{32}")) return;
                BufferedOutputStream out = new BufferedOutputStream(client.getOutputStream());
                write(out, clockReply(nonce, received));
                client.setSoTimeout(9000);
                streaming = true;
                Thread probes = new Thread(() -> readProbes(in), "prex-usb-clock");
                probes.setDaemon(true);
                probes.start();
                // No time limit: the session lasts until the PC closes it, a clock probe is missing for 9 s,
                // or the queue overflows. Each case ends streaming and needs a new session.
                while (streaming && !overflow) {
                    Supplier<String> item = messages.poll(50, TimeUnit.MILLISECONDS);
                    if (item != null) write(out, item.get());
                }
            }
        } catch (IOException | InterruptedException failure) {
            System.out.println("PREX USB sombra: " + failure.getClass().getSimpleName());
        } finally {
            streaming = false;
            warnIfWatching();
            serving = null;
        }
    }

    private void readProbes(InputStream in) {
        try {
            while (streaming) {
                String nonce = readLine(in);
                long received = System.nanoTime();
                if ("shadow-watch".equals(nonce)) {
                    startWatching();
                    continue;
                }
                if ("shadow-cut".equals(nonce)) {
                    boolean played = warnIfWatching();
                    if (!messages.offer(() -> "{\"kind\":\"shadow_cue\",\"played\":" + played + "}")) {
                        overflow = true;
                        break;
                    }
                    continue;
                }
                if (!nonce.matches("[0-9a-f]{32}")) break;
                if (!messages.offer(() -> clockReply(nonce, received))) {
                    overflow = true;
                    break;
                }
            }
        } catch (IOException ignored) {
            // Closing the peer or missing a clock probe closes this one-shot bench.
        } finally {
            streaming = false;
        }
    }

    private synchronized void startWatching() {
        if (streaming && !warned) watching = true;
    }

    private synchronized boolean warnIfWatching() {
        if (!watching || warned) return false;
        warned = true;
        boolean played = playNotice.getAsBoolean();
        System.out.println("PREX USB sombra: playback=" + played);
        return played;
    }

    private static String clockReply(String nonce, long received) {
        return "{\"kind\":\"clock\",\"nonce\":\"" + nonce + "\",\"received_ns\":" + received
                + ",\"sent_ns\":" + System.nanoTime() + "}";
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            int value = in.read();
            if (value == '\n') return line.toString();
            if (value < 0 || value > 127) throw new IOException("Entrada USB inválida");
            line.append((char) value);
        }
        throw new IOException("Entrada USB demasiado larga");
    }

    private static void write(BufferedOutputStream out, String message) throws IOException {
        out.write(message.getBytes(StandardCharsets.UTF_8));
        out.write('\n');
        out.flush();
    }
}
