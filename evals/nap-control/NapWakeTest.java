import ai.flow.common.nap.NapWake;

/** NapWake: dormido hasta el doble tirón, listo tras 5 s sanos, duerme tras 2 min sin enganchar. */
public final class NapWakeTest {
    static final long S = 1_000_000_000L, T = 10_000_000L;
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }
    /** Avanza de t0 a t1 en ciclos de 10 ms; devuelve el último evento distinto de ninguno y su hora. */
    static long[] run(NapWake w, long t0, long t1, int pulls, boolean healthy, boolean en) {
        long[] last = {NapWake.EV_NINGUNO, -1};
        for (long t = t0; t < t1; t += T) { int e = w.tick(t, pulls, healthy, en); if (e != NapWake.EV_NINGUNO) { last[0] = e; last[1] = t; } }
        return last;
    }
    public static void main(String[] a) {
        NapWake w = new NapWake(false);
        check(!w.modelWanted() && run(w, 0, 60 * S, 0, true, false)[0] == NapWake.EV_NINGUNO, "arranca dormido y no despierta solo (ni con planes)");
        check(w.tick(60 * S, 1, false, false) == NapWake.EV_DESPIERTA && w.modelWanted(), "el doble tirón despierta");
        long[] r = run(w, 60 * S + T, 62 * S, 1, false, false);
        check(r[0] == NapWake.EV_NINGUNO && w.state() == NapWake.DESPERTANDO, "sin planes sanos sigue despertando");
        run(w, 62 * S, 64 * S, 1, true, false); run(w, 64 * S, 64 * S + 5 * T, 1, false, false);   // 2 s sanos y un bache
        r = run(w, 64 * S + 5 * T, 72 * S, 1, true, false);
        check(r[0] == NapWake.EV_LISTO && r[1] == 64 * S + 5 * T + 5 * S, "listo tras 5 s SEGUIDOS sanos (el bache reinicia la cuenta)");
        r = run(w, 72 * S, 300 * S, 1, true, true);
        check(r[0] == NapWake.EV_NINGUNO && w.modelWanted(), "enganchado no se duerme nunca");
        r = run(w, 300 * S, 500 * S, 1, true, false);
        check(r[0] == NapWake.EV_DUERME && r[1] == 420 * S - T && !w.modelWanted(), "suelto 2 min (desde el último ciclo enganchado) → duerme");
        check(w.tick(501 * S, 2, false, false) == NapWake.EV_DESPIERTA, "otro doble tirón lo vuelve a despertar");
        r = run(w, 501 * S + T, 540 * S, 2, false, false);
        check(r[0] == NapWake.EV_NO_LISTO && r[1] == 531 * S && !w.modelWanted(), "30 s sin planes sanos → aviso de fallo y duerme");
        w.tick(600 * S, 3, false, false); run(w, 600 * S + T, 606 * S, 3, true, false);
        check(w.state() == NapWake.LISTO, "listo otra vez");
        run(w, 606 * S, 700 * S, 3, true, false); w.tick(700 * S, 4, true, false);
        r = run(w, 700 * S + T, 800 * S, 4, true, false);
        check(r[0] == NapWake.EV_NINGUNO && w.modelWanted(), "un doble tirón estando listo reinicia los 2 min");
        NapWake s = new NapWake(true);
        check(s.modelWanted() && run(s, 0, 1000 * S, 0, false, false)[0] == NapWake.EV_NINGUNO, "con sombra: siempre despierto, sin eventos");
        NapWake b = new NapWake(false);
        b.setAlways(true, 0);
        check(b.modelWanted() && run(b, 0, 300 * S, 0, false, false)[0] == NapWake.EV_NINGUNO, "botón SOMBRA: despierta ya y no se duerme");
        b.setAlways(false, 300 * S);
        long[] q = run(b, 300 * S, 500 * S, 0, true, false);
        check(q[0] == NapWake.EV_DUERME && q[1] == 420 * S, "quitar la sombra: se duerme a los 2 min si no se engancha");
        try {
            java.net.InetAddress gw = java.net.InetAddress.getByName("192.168.43.1"), other = java.net.InetAddress.getByName("192.168.43.7");
            byte[] m = ai.flow.common.nap.NapPrepare.MSG, bad = m.clone(); bad[5] ^= 1;
            check(ai.flow.common.nap.NapPrepare.accept(m, m.length, gw, gw), "«prepara» del punto de acceso: aceptado");
            check(!ai.flow.common.nap.NapPrepare.accept(m, m.length, other, gw), "«prepara» de otro equipo de la wifi: ignorado");
            check(!ai.flow.common.nap.NapPrepare.accept(m, m.length, gw, null), "sin wifi (sin punto de acceso): ignorado");
            check(!ai.flow.common.nap.NapPrepare.accept(bad, bad.length, gw, gw) && !ai.flow.common.nap.NapPrepare.accept(m, m.length - 1, gw, gw), "mensaje alterado o cortado: ignorado");
        } catch (java.net.UnknownHostException e) { throw new RuntimeException(e); }
        System.out.println("TODO OK");
    }
}
