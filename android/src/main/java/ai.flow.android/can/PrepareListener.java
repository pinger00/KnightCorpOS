package ai.flow.android.can;

import android.content.Context;
import android.net.wifi.WifiManager;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/** «Prepara auto» por voz: PREX lo entiende y la app de PREX del móvil del conductor manda "PXW1prepara" por UDP a este
 *  P30 (PandaMotorReceiver.prepare). Se acepta solo del punto de acceso (ese móvil) y solo despierta cámara y modelo,
 *  igual que el primer doble tirón: enganchar sigue siendo el doble tirón (NAP). */
public final class PrepareListener {
    public static final int PORT = 47109;
    private static Thread thread;

    private PrepareListener() { }

    public static synchronized void start(Context context) {
        if (thread != null || !ai.flow.common.nap.NapLoop.ENABLED) return;
        Context app = context.getApplicationContext();
        ai.flow.common.nap.NapMirada.gateway = () -> gateway(app);   // La mirada va al móvil del conductor (punto de acceso)
        thread = new Thread(() -> run(app), "prex-prepara");
        thread.setDaemon(true);
        thread.start();
    }

    @SuppressWarnings("deprecation")
    private static InetAddress gateway(Context app) {
        try {
            WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            int g = w == null ? 0 : w.getDhcpInfo().gateway;
            return g == 0 ? null : InetAddress.getByAddress(new byte[]{(byte) g, (byte) (g >> 8), (byte) (g >> 16), (byte) (g >> 24)});
        } catch (Exception e) { return null; }
    }

    private static void run(Context app) {
        byte[] buf = new byte[64];
        while (true) {
            try (DatagramSocket s = new DatagramSocket(null)) {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(PORT));
                while (true) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    s.receive(p);
                    InetAddress gw = gateway(app);
                    if (ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.CRUCERO_ON, p.getData(), p.getLength(), p.getAddress(), gw)) ai.flow.common.nap.NapLoop.setCrucero(true, "voz (PREX)");
                    else if (ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.CRUCERO_OFF, p.getData(), p.getLength(), p.getAddress(), gw)) ai.flow.common.nap.NapLoop.setCrucero(false, "voz (PREX)");
                    else if (ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.VOLANTE_RESET, p.getData(), p.getLength(), p.getAddress(), gw)) ai.flow.common.nap.NapLoop.restaurarParamsd("voz (PREX)");
                    else if (ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.VOLANTE_CALIBRA, p.getData(), p.getLength(), p.getAddress(), gw)) ai.flow.common.nap.NapLoop.calibrarVolante("voz (PREX)");
                    else if (ai.flow.common.nap.NapPrepare.accept(p.getData(), p.getLength(), p.getAddress(), gw)) ai.flow.common.nap.NapLoop.remoteWake("voz (PREX)");
                    else if (ai.flow.common.nap.NapPrepare.distancia(p.getData(), p.getLength(), p.getAddress(), gw) > 0) ai.flow.common.nap.NapLoop.setDistancia(ai.flow.common.nap.NapPrepare.distancia(p.getData(), p.getLength(), p.getAddress(), gw), "voz (PREX)");
                    else { String perfil = ai.flow.common.nap.NapPrepare.perfil(p.getData(), p.getLength(), p.getAddress(), gw); if (perfil != null) NapVoice.cambiar(app, perfil); }
                }
            } catch (Exception e) {
                System.out.println("PREXNAPCONTROL escucha de «prepara» parada: " + e + "; reintento en 5 s");
                try { Thread.sleep(5000); } catch (InterruptedException ie) { return; }
            }
        }
    }
}
