import ai.flow.common.nap.NapControl;
import ai.flow.common.nap.NapThermal;

/** Punto 3: avisos de calor y de planes antes de que NAP suelte, y suelta limpia (SYS_FAULT = overheat de NAP). */
public final class NapThermalTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }
    public static void main(String[] a) {
        NapThermal t = new NapThermal();
        long s = 1_000_000_000L, now = 0;
        check(t.sys() == 0 && t.tick(now, true, 20) == 0, "sin lecturas: nada (el arranque no espera a la batería)");
        t.temperature(38, 0);
        check(t.sys() == 0 && t.tick(now, true, 20) == 0, "38 °C: nada");
        t.temperature(42.9, 0);
        check(t.tick(now, true, 20) == 0, "42,9 °C: nada (la política antigua ya habría bajado a 10 fps)");
        t.temperature(43, 0);
        check(t.tick(now, false, 20) == 0, "43 °C sin enganchar: sin aviso");
        check(t.tick(now, true, 20) == NapThermal.EV_AVISO_CALOR && t.tick(now, true, 20) == 0, "43 °C enganchado: un aviso, una sola vez");
        check(t.sys() == 0, "43 °C: NAP sigue");
        t.temperature(42.5, 0); t.temperature(43.2, 0);
        check(t.tick(now, true, 20) == 0, "histéresis: 42,5 → 43,2 no repite el aviso");
        t.temperature(41.9, 0); t.temperature(43, 0);
        check(t.tick(now, true, 20) == NapThermal.EV_AVISO_CALOR, "por debajo de 42 se rearma");
        t.temperature(44, 0);
        check(t.sys() == NapControl.SYS_FAULT, "44 °C: evento de sistema (no deja enganchar; enganchado avisa 3 s y suelta)");
        check(t.tick(now, true, 20) == NapThermal.EV_SOLTAR_CALOR && t.tick(now, true, 20) == 0, "44 °C: aviso de soltar, una vez");
        t.temperature(42, 0);
        check(t.sys() == NapControl.SYS_FAULT, "42 °C tras 44: sigue sin dejar enganchar (sale por debajo de 41, como la pausa)");
        t.temperature(40.9, 0);
        check(t.sys() == 0, "40,9 °C: vuelve a dejar enganchar");
        t.temperature(35, 3);
        check(t.sys() == NapControl.SYS_FAULT, "Android severo (3) a 35 °C: suelta");
        t.temperature(35, 2);
        check(t.sys() == 0, "Android moderado (2): sigue");
        t.temperature(Double.NaN, 0);
        check(t.sys() == NapControl.SYS_FAULT, "batería ilegible: cuenta como caliente");
        t.temperature(35, 0);
        // planes: ≤ 17 durante 2 s seguidos con NAP enganchado
        NapThermal p = new NapThermal(); p.temperature(35, 0);
        for (long k = 0; k < 200; k++) if (p.tick(k * 10_000_000L, true, 17) != 0) throw new AssertionError("aviso antes de 2 s"); System.out.println("ok  17 planes/s durante 1,99 s: nada");
        check(p.tick(2 * s, true, 17) == NapThermal.EV_AVISO_PLANES, "17 planes/s durante 2 s: aviso antes de que NAP suelte (< 16)");
        check(p.tick(3 * s, true, 16) == 0, "una sola vez por episodio");
        p.tick(4 * s, true, 18); p.tick(5 * s, true, 17);
        check(p.tick(7 * s, true, 17) == NapThermal.EV_AVISO_PLANES, "tras recuperarse (18) vuelve a avisar");
        check(p.tick(8 * s, false, 10) == 0, "sin enganchar: nunca");
        System.out.println("TODO OK");
    }
}
