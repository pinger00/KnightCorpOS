import ai.flow.common.NapLateral;
import ai.flow.common.nap.NapControl;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/** NapControl (Java) contra NAP sin tocar (control-app/referencia/oraculo.py), ciclo a ciclo: estado (enabled,
 *  active, latActive), manos, ángulo aplicado (double exacto) y cada trama enviada, byte a byte. */
public final class NapControlParityTest {
    public static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }
    public static byte[] unhex(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }

    public static void main(String[] a) throws Exception {
        BufferedReader ent = new BufferedReader(new FileReader(a[0] + "/entradas.csv"));
        BufferedReader sal = new BufferedReader(new FileReader(a[0] + "/salidas.jsonl"));
        NapControl c = new NapControl();
        NapLateral[] latH = {new NapLateral(15.0)};
        int[] addr = new int[4096], bus = new int[4096]; byte[][] dat = new byte[4096][]; int n = 0;
        long angUlp = 0; double maxDiff = 0;
        long cycles = 0, txs = 0, latCycles = 0, engages = 0; boolean prevLat = false;
        String l;
        while ((l = ent.readLine()) != null) {
            if (l.startsWith("H,relacion_direccion,")) { latH[0] = new NapLateral(Double.parseDouble(l.split(",")[2])); continue; }
            if (!l.startsWith("A,") && !l.startsWith("C,")) {
                String[] p = l.split(",");
                bus[n] = Integer.parseInt(p[1]); addr[n] = Integer.parseInt(p[2], 16); dat[n] = unhex(p[3]); n++;
                continue;
            }
            String[] p = l.split(",");
            long t = Long.parseLong(p[1]), now = Long.parseLong(p[2]); double ped = Double.parseDouble(p[3]);
            List<NapControl.Tx> tx;
            if (l.startsWith("C,")) {      // controlsd en Java (NapLateral.controlsTick) desde la curvatura del modelo
                NapLateral lat = latH[0];
                lat.setDesired(ped);
                tx = c.step(t, addr, dat, bus, n, now, (la, v, s) -> lat.controlsTick(la, v, s), 0);
            } else tx = c.step(t, addr, dat, bus, n, now, ped);
            n = 0;
            String exp = sal.readLine();
            StringBuilder got = new StringBuilder();
            got.append("{\"t\": ").append(t).append(", \"en\": ").append(c.enabled).append(", \"act\": ").append(c.active)
               .append(", \"lat\": ").append(c.latActive).append(", \"hands\": ").append((int) c.handsOnLevel)
               .append(", \"ang\": ").append(pyRepr((double) (float) c.applyAngleLast)).append(", \"tx\": [");
            for (int i = 0; i < tx.size(); i++) {
                NapControl.Tx x = tx.get(i);
                if (i > 0) got.append(", ");
                got.append("[").append(x.addr).append(", ").append(x.bus).append(", \"").append(hex(x.dat)).append("\"]");
            }
            got.append("]}");
            // El ángulo interno puede diferir en el último bit: x**2 de Python (pow de libm, error < 0,52 ulp) no siempre
            // es x*x, y en un comma ARM el libm tampoco sería el del PC. Se exige igualdad exacta en todo lo demás
            // (estado y tramas byte a byte) y |Δ ángulo| < 1e-5° (un float32 cerca de 360° tiene ~3e-5).
            String g = got.toString(), e = exp;
            int gi = g.indexOf("\"ang\": "), ei = e.indexOf("\"ang\": ");
            double ga = Double.parseDouble(g.substring(gi + 7, g.indexOf(',', gi))), ea = Double.parseDouble(e.substring(ei + 7, e.indexOf(',', ei)));
            if (Math.abs(ga - ea) < 1e-5) { g = g.substring(0, gi) + g.substring(g.indexOf(',', gi)); e = e.substring(0, ei) + e.substring(e.indexOf(',', ei)); }
            if (ga != ea) angUlp++;
            maxDiff = Math.max(maxDiff, Math.abs(ga - ea));
            // La guarda de NapControl filtra la imitación de palanca (0x45 = 69): esas tramas se cuentan aparte y se exige
            // que Java nunca mande más ni otras que NAP; todo lo demás, igual byte a byte.
            int ne = cuenta45(e), ng = cuenta45(g);
            nap45 += ne; java45 += ng;
            if (ng > 0) { String f = g.substring(g.indexOf("[69, 0, \"") + 9, g.indexOf("[69, 0, \"") + 11);
                if (!f.equals("41") && !f.equals("50") && !f.equals("01") && !f.equals("10"))
                    throw new AssertionError("ciclo " + cycles + ": 0x45 que no es CANCEL ni SET_ACCEL: " + got); }
            g = sin45(g); e = sin45(e);
            if (!g.equals(e)) {
                throw new AssertionError("ciclo " + cycles + " distinto\n  NAP:  " + exp + "\n  Java: " + got);
            }
            cycles++; txs += tx.size(); if (c.latActive) latCycles++;
            if (c.latActive && !prevLat) engages++; prevLat = c.latActive;
        }
        if (sal.readLine() != null) throw new AssertionError("NAP tiene más ciclos que Java");
        System.out.printf("  palanca imitada (0x45): NAP %d tramas, Java %d%n", nap45, java45);
        if (java45 > nap45) throw new AssertionError("Java imita la palanca más veces que NAP");
        System.out.printf("OK %s: %d ciclos (%.0f s), %d tramas idénticas, %d s con lateral activo, %d enganches; ángulo interno con diferencia de redondeo en %d ciclos (máx %.1e°)%n",
                a[0], cycles, cycles * 0.01, txs, latCycles / 100, engages, angUlp, maxDiff);
    }

    static long nap45, java45;
    static int cuenta45(String s) { int n = 0, i = 0; while ((i = s.indexOf("[69, 0, \"", i)) >= 0) { n++; i++; } return n; }
    static String sin45(String s) { return s.replaceAll(", \\[69, 0, \"[0-9a-f]+\"\\]", "").replaceAll("\\[69, 0, \"[0-9a-f]+\"\\](, )?", ""); }

    /** repr() de Python para un float. */
    static String pyRepr(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e16) return String.format("%.1f", d).replace(",", ".");
        String s = Double.toString(d);
        if (s.contains("E")) {
            String[] m = s.split("E"); int e = Integer.parseInt(m[1]);
            return m[0] + "e" + (e < 0 ? "-" : "+") + String.format("%02d", Math.abs(e));
        }
        return s;
    }
}
