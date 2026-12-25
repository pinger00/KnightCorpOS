import ai.flow.common.nap.NapControl;
import ai.flow.common.nap.NapDriver;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/** NapDriver con una panda falsa sobre un viaje real: orden de configuración como pandad, heartbeat a 10 Hz con
 *  engaged, tramas por ciclo, SILENT al parar y tras un error de USB, y nada en SOMBRA. */
public final class NapDriverTest {
    static final class Fake implements NapDriver.PandaIo {
        final List<String> log = new ArrayList<>(); int sends, hb, hbEngaged; int failAtSend = -1;
        public void setSafety(int m, int p) { log.add("safety " + m + "," + p); }
        public void setAlternativeExperience(int v) { log.add("altexp " + v); }
        public void heartbeat(boolean e) { hb++; if (e) hbEngaged++; }
        public void send(List<NapControl.Tx> f) throws Exception { if (sends++ == failAtSend) throw new java.io.IOException("USB fuera"); }
    }
    static void check(boolean c, String m) { if (!c) throw new AssertionError(m); System.out.println("ok  " + m); }

    static Fake run(String dir, NapDriver.Mode mode, int failAt, long stopAtCycle) throws Exception {
        Fake f = new Fake(); f.failAtSend = failAt;
        NapDriver d = new NapDriver(f, mode);
        BufferedReader ent = new BufferedReader(new FileReader(dir + "/entradas.csv"));
        int[] addr = new int[4096], bus = new int[4096]; byte[][] dat = new byte[4096][]; int n = 0; long cyc = 0; String l;
        while ((l = ent.readLine()) != null) {
            String[] p = l.split(",");
            if (p[0].equals("H")) continue;
            if (!p[0].equals("A") && !p[0].equals("C")) { bus[n] = Integer.parseInt(p[1]); addr[n] = Integer.parseInt(p[2], 16); dat[n] = NapControlParityTest.unhex(p[3]); n++; continue; }
            d.tick(Long.parseLong(p[1]), addr, dat, bus, n, Long.parseLong(p[2]), Double.parseDouble(p[3]), 0); n = 0;
            if (++cyc == stopAtCycle) { d.stop(); d.stop(); }
        }
        f.log.add("ciclos " + cyc + " fault " + d.fault);
        return f;
    }

    public static void main(String[] a) throws Exception {
        String dir = a[0];
        Fake s = run(dir, NapDriver.Mode.SOMBRA, -1, -1);
        check(s.log.size() == 1 && s.sends == 0 && s.hb == 0, "SOMBRA: ninguna orden a la panda");
        Fake c = run(dir, NapDriver.Mode.CONDUCIR, -1, -1);
        check(c.log.get(0).equals("safety 3,1") && c.log.get(1).equals("altexp 0") && c.log.get(2).equals("safety 37,0"),
              "CONDUCIR: ELM327(1) → alternative experience 0 → teslaPreap(37,0), como pandad");
        long cyc = Long.parseLong(c.log.get(c.log.size() - 1).split(" ")[1]);
        check(c.hb == (cyc + 9) / 10, "heartbeat a 10 Hz: " + c.hb + " en " + cyc + " ciclos");
        check(c.hbEngaged > 0 && c.hbEngaged < c.hb, "heartbeat engaged solo mientras NAP está enganchado (" + c.hbEngaged + ")");
        Fake st = run(dir, NapDriver.Mode.CONDUCIR, -1, 50000);
        check(st.log.contains("safety 0,0") && st.sends <= 50000, "parar → SILENT y no se transmite más (" + st.sends + " envíos)");
        Fake e = run(dir, NapDriver.Mode.CONDUCIR, 1000, -1);
        check(e.sends == 1001 && e.log.get(3).equals("safety 0,0") && e.log.get(4).contains("USB fuera"),
              "error de USB → SILENT al momento y nunca se reintenta");
        System.out.println("TODO OK");
    }
}
