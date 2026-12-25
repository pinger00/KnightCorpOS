package ai.flow.common.nap;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Cadena del crucero adaptativo con datos reales: CAN grabado → NapControl; coche de delante del crucero.csv del mismo
 *  viaje → NapCrucero; las mismas condiciones de NapLoop.cruceroTick (sin manos aparte); la trama que saldría pasa por
 *  NapUsbGuard. Cuenta los toques que se habrían mandado y dónde. Uso: csv_can crucero.csv wall0_ms t0_s */
public class ReplayCadena {
    public static void main(String[] a) throws Exception { correr(a[0], a[1], Long.parseLong(a[2]), Double.parseDouble(a[3]), true); }

    /** 2.17: casos de «el conductor acelera» (crucero ENABLED, fijada 80): {v km/h, par Nm} → ¿cuenta como pie? */
    public static boolean[] casosAcelera() {
        double[][] c = {{84, -25}, {86, -12}, {80.5, 50}, {84, 45}, {95, 60}, {84, 10}};
        boolean[] r = new boolean[c.length];
        for (int i = 0; i < c.length; i++) {
            NapControl n = new NapControl(); n.diCruiseState = NapDbc.DI_cruiseState_ENABLED; n.cruiseSetKph = 80;
            n.vEgo = c[i][0] / 3.6; n.motorTorqueNm = c[i][1]; r[i] = n.kcAcelera();
        }
        return r;
    }
    /** {bajar, subir, rechazadas por la guarda, las que el pedal virtual habría bloqueado} */
    public static int[] correr(String can, String cru, long wall0, double t0, boolean ver) throws Exception {
        List<double[]> leads = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(cru))) {
            r.readLine(); String l;
            while ((l = r.readLine()) != null) {
                String[] p = l.split(",");
                if (p.length < 8) continue;
                leads.add(new double[]{Double.parseDouble(p[0]), "1".equals(p[5]) ? .9 : 0, Double.parseDouble(p[6]), Double.parseDouble(p[7]) / 3.6});
            }
        }
        NapControl c = new NapControl(); NapCrucero k = new NapCrucero(); k.activar(true);
        int[] ad = new int[4096], bu = new int[4096]; byte[][] da = new byte[4096][]; int n = 0;
        double lote = 0; int li = 0; long toqueFrame = -1_000_000, kcNs = Long.MIN_VALUE;
        int baja = 0, sube = 0, guardaRechaza = 0, bloqueosAcel = 0, conDelanteSigue = 0; int prevBtn = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(can))) {
            String l;
            while ((l = r.readLine()) != null) {
                if (l.isEmpty() || l.charAt(0) == '#' || l.startsWith("t_s")) continue;
                String[] p = l.split(",");
                if (p.length < 4) continue;
                double t = Double.parseDouble(p[0]);
                if (t - lote >= 0.01 && n > 0) {
                    c.step((long) (lote * 1e9), ad, da, bu, n, (long) (lote * 1000), 0.0); n = 0;
                    long now = (long) (lote * 1e9); double wall = wall0 + (lote - t0) * 1000;
                    while (li < leads.size() && leads.get(li)[0] <= wall) {
                        double[] x = leads.get(li++);
                        if (wall - x[0] < 600) k.lead(now, x[1], x[2], x[3], c.vEgo);
                    }
                    int b = c.cruiseButtons;
                    if (b != 0 && b != prevBtn) kcNs = now; prevBtn = b;
                    k.tick(now, c.cruiseOn(), c.cruiseSetKph, c.vEgo, 0, true);
                    int toque = k.toque(c.cruiseSetKph);
                    if (k.estado == NapCrucero.SIGUE) conDelanteSigue++;
                    boolean puede = NapLoop.puedeTocar(c, toque, now, kcNs, toqueFrame, NapLoop.TOQUE_CADA_FRAMES, -1_000_000L);
                    if (puede && c.gasPressed) bloqueosAcel++;   // la 2.09 miraba gasPressed: estas no habrían salido
                    if (puede) {
                        toqueFrame = c.frame();
                        NapControl.Tx tx = toque < 0 ? c.decelRequest() : c.accelRequest();
                        List<NapControl.Tx> f = NapUsbGuard.sinPalancaSinBoton(Collections.singletonList(tx));
                        boolean pasa = !f.isEmpty();
                        if (pasa) try { NapUsbGuard.checkFrames(f); } catch (Exception e) { pasa = false; }
                        if (!pasa) guardaRechaza++;
                        if (toque < 0) baja++; else sube++;
                        if (ver && (baja + sube <= 12 || (baja + sube) % 25 == 0))
                            System.out.printf("%s %s fijada %.0f v %.1f pedida %.1f delante %.0f m a %.0f km/h · trama %s%s%n",
                                    new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date((long) wall)), toque < 0 ? "BAJA" : "sube",
                                    c.cruiseSetKph, c.vEgo * 3.6, k.pedida, k.x, k.vl * 3.6, hex(tx.dat), pasa ? "" : " RECHAZADA por la guarda");
                    }
                }
                if (n == 0) lote = t;
                if (n < 4096) { ad[n] = Integer.parseInt(p[2], 16); bu[n] = Integer.parseInt(p[1]);
                    String h = p[3]; byte[] d = new byte[h.length() / 2];
                    for (int i = 0; i < d.length; i++) d[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
                    da[n] = d; n++; }
            }
        }
        if (ver) System.out.printf("toques: %d para bajar, %d para subir; rechazados por la guarda %d; decisiones que el pedal virtual habría bloqueado %d; ciclos siguiendo %d%n",
                baja, sube, guardaRechaza, bloqueosAcel, conDelanteSigue);
        return new int[]{baja, sube, guardaRechaza, bloqueosAcel};
    }
    static String hex(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x", x)); return s.toString(); }
}
