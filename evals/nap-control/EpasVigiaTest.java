import ai.flow.common.nap.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Vigilante de la EPAS sobre CAN real. Uso: EpasVigiaTest <can.csv[.gz]> [informe]. El CSV es el de PandaRecorder (t,bus,id,datos).
 *  Con «informe» solo cuenta cuándo suelta el vigilante en un viaje entero. */
public final class EpasVigiaTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }
    static final class F { double t; int a; byte[] d; }

    static List<F> read(String f) throws Exception {
        InputStream in = new FileInputStream(f); if (f.endsWith(".gz")) in = new GZIPInputStream(in);
        BufferedReader r = new BufferedReader(new InputStreamReader(in)); List<F> l = new ArrayList<>(); String s;
        while ((s = r.readLine()) != null) {
            if (s.isEmpty() || s.charAt(0) == '#') continue;
            String[] p = s.trim().split(",");
            if (p.length < 4 || !p[1].equals("0")) continue;
            F x = new F();
            try { x.t = Double.parseDouble(p[0]); x.a = Integer.parseInt(p[2], 16); x.d = new byte[p[3].length() / 2];
                for (int i = 0; i < x.d.length; i++) x.d[i] = (byte) Integer.parseInt(p[3].substring(2 * i, 2 * i + 2), 16); }
            catch (NumberFormatException e) { continue; }
            if (x.a == 0x214) continue;
            l.add(x);   // 0x488 (lo que mandó la app) solo se usa para saber si pedía giro de verdad
        }
        return l;
    }

    /** modo 0: tal cual; 1: la trama «manos 3» llega junto con la siguiente; 2: EPAS sin parche (siempre inhibida, error 4). */
    static List<String> run(List<F> l, boolean vigila, int modo, double[] fin) {
        NapControl c = new NapControl(); c.vigilaEpas = vigila; List<String> out = new ArrayList<>();
        double t0 = l.get(0).t; int i = 0; boolean was = false; double eng = -1, real = -1;
        for (long k = 1; i < l.size(); k++) {
            double t = t0 + k * 0.01; List<Integer> a = new ArrayList<>(); List<byte[]> d = new ArrayList<>();
            while (i < l.size() && l.get(i).t <= t) {
                F x = l.get(i++); byte[] b = x.d;
                if (x.a == 0x488) { if ((b[2] & 0xC0) != 0x40) real = -1; else if (real < 0) real = t; continue; }
                if (x.a == 0x370 && b.length == 8) {
                    if (modo == 1 && (b[4] & 0xC0) == 0xC0) continue;
                    if (modo == 2) { b = b.clone(); b[2] = (byte) ((b[2] & 0x0F) | 0x40); b[4] &= 0x3F; b[6] &= 0x1F; }
                }
                a.add(x.a); d.add(b);
            }
            int n = a.size(); int[] ad = new int[n], bu = new int[n]; for (int j = 0; j < n; j++) ad[j] = a.get(j);
            c.step(k * 10_000_000L, ad, d.toArray(new byte[0][]), bu, n, 100_000 + k * 10, 0);
            if (c.enabled && !was) { eng = t; out.add(String.format(Locale.ROOT, "%.2f engancha", t)); }
            if (!c.enabled && was) out.add(String.format(Locale.ROOT, "%.2f suelta tras %.2f s", t, t - eng));
            if (c.epasSueltaErr >= 0) { out.add(String.format(Locale.ROOT, "%.2f VIGILANTE error %d tras %.2f s%s", t, c.epasSueltaErr, t - eng, real >= 0 && t - real >= 0.4 ? " REAL" : "")); c.epasSueltaErr = -1; }
            was = c.enabled;
        }
        fin[0] = was ? 1 : 0;
        return out;
    }

    public static void main(String[] a) throws Exception {
        List<F> l = read(a[0]); double[] fin = new double[1];
        if (a.length > 1) {
            List<String> o = run(l, true, 0, fin); int e = 0; for (String s : o) { if (s.contains("engancha")) e++; if (s.contains("REAL")) System.out.println("   " + s); }
            System.out.println(a[0] + ": " + e + " enganches"); return;
        }
        List<String> o = run(l, false, 1, fin); check(fin[0] == 1 && o.size() == 1, "sin vigilante, el fallo real se repite: NAP sigue enganchado " + o);
        o = run(l, true, 1, fin); check(fin[0] == 0 && o.stream().anyMatch(s -> s.contains("VIGILANTE error 3")), "con vigilante suelta " + o);
        o = run(l, true, 0, fin); check(fin[0] == 0 && o.stream().noneMatch(s -> s.contains("VIG")), "si se ve la trama de manos, suelta NAP solo, como siempre " + o);
        o = run(l, true, 2, fin); check(fin[0] == 0 && o.stream().anyMatch(s -> s.contains("VIGILANTE error 4")), "EPAS sin parche: suelta enseguida " + o);
    }
}
