package ai.flow.common.nap;

/** La trama imitada sale 40–60 ms DESPUÉS de recibir la trama real de la palanca, sea cual sea la fase de la palanca
 *  frente al ciclo de 100 Hz, y nunca en el hueco de NAP. Antes salía en un hueco fijo (frame % 10) y, cuando la fase
 *  quedaba a menos de 1 ms de la trama real, el coche se quedaba con la real (10 de 24). */
public final class PalancaFrescaTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "MAL  ") + what); if (!ok) System.exit(1); }
    public static void main(String[] a) {
        for (int fase = 0; fase < 10; fase++) {
            NapControl c = new NapControl();
            int ciclos = 0, conHueco = 0, mal = 0, enNap = 0; boolean tuvo = false;
            long ultimaReal = -1;
            for (int i = 0; i < 1000; i++) {
                if (c.frame % 10 == fase) { if (ultimaReal >= 0) { ciclos++; if (tuvo) conHueco++; } c.stwFrame = c.frame; ultimaReal = c.frame; tuvo = false; }
                c.frame++;                                                                            // step() avanza frame
                if (c.palancaFresca()) {
                    long ms = (c.frame - ultimaReal) * 10;
                    if (ms < 40 || ms > 60) mal++;
                    if (c.frame % 10 == 1) enNap++;
                    tuvo = true;
                }
            }
            check(mal == 0 && enNap == 0 && conHueco == ciclos,
                  "fase " + fase + ": " + conHueco + " de " + ciclos + " ciclos con hueco, todos a 40–60 ms de la real y fuera del de NAP");
        }
        NapControl c = new NapControl(); c.frame = 500;
        check(!c.palancaFresca(), "sin trama real de la palanca: nunca se imita");
        // 2.23: NAP nuevo al despertar = NapControl nuevo con frame desde 0. Con el toqueFrame del NAP anterior no tocaba.
        NapControl n = new NapControl(); n.diCruiseState = NapDbc.DI_cruiseState_ENABLED; n.cruiseSetKph = 100; n.vEgo = 98 / 3.6;
        n.msgStw[1] = 1; n.frame = 2000; n.stwFrame = 1995;
        while (n.frame % 10 == 1) { n.frame++; n.stwFrame++; }
        check(!NapLoop.puedeTocar(n, -1, 10_000_000_000L, Long.MIN_VALUE, 150_000, NapLoop.TOQUE_RAPIDO_FRAMES, 150_000),
              "con las marcas del NAP anterior (150 000) el nuevo (frame 2000) no podía tocar");
        check(NapLoop.puedeTocar(n, -1, 10_000_000_000L, Long.MIN_VALUE, -1_000_000L, NapLoop.TOQUE_RAPIDO_FRAMES, -1_000_000L),
              "con las marcas olvidadas (olvidarToques) sí");
    }
}
