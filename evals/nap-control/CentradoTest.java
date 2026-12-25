package ai.flow.common.nap;

/** Centrado: la comprobación tras reset/calibra solo cuenta recta en marcha con NAP y líneas claras, y dice BIEN o
 * REVISAR por la mediana (±15 cm). Las cuentas con líneas reales: mediana −3 cm, ancho 3,35 m. */
public final class CentradoTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "MAL  ") + what); if (!ok) System.exit(1); }
    static String vuelta(NapCentrado c, double centro, boolean nap, double v, double vol, float p, long[] t) {
        String r = null;
        for (int i = 0; i < 400 && r == null; i++) {
            t[0] += 500;
            r = c.add(t[0], (float) (centro - 1.7), (float) (centro + 1.7), p, p, v, nap, vol, 0.12, null);
        }
        return r;
    }
    public static void main(String[] a) {
        long[] t = {0};
        NapCentrado c = new NapCentrado();
        String ini = vuelta(c, 0.05, true, 110, 0.2, 0.95f, t);
        check(ini != null && ini.contains("tras inicio") && ini.endsWith("BIEN"), "comprueba al empezar el viaje: " + ini);
        String mar = vuelta(c, 0.05, true, 110, 0.2, 0.95f, t);
        check(mar != null && mar.contains("en marcha") && mar.contains("30 s") && mar.endsWith("BIEN"), "después sigue midiendo en marcha: " + mar);
        check(vuelta(c, -0.17, true, 110, 0.2, 0.95f, t).endsWith("BIEN"), "17 cm una sola vez: espera a otra ventana");
        check(vuelta(c, 0.17, true, 110, 0.2, 0.95f, t).endsWith("BIEN"), "17 cm al otro lado no cuenta como repetido");
        check(vuelta(c, 0.17, true, 110, 0.2, 0.95f, t).endsWith("REVISAR"), "17 cm dos veces al mismo lado: REVISAR");
        String mal = vuelta(c, -0.25, true, 110, 0.2, 0.95f, t);
        check(mal.endsWith("REVISAR"), "25 cm en marcha: REVISAR a la primera: " + mal);
        NapCentrado k = new NapCentrado(); long k0 = 50_000_000;
        check(k.decide(mal, false, false, k0) == null && k.decide(mal, true, true, k0) == null, "en marcha, apagado o calibrando: nada");
        check("calibra".equals(k.decide(mal, true, false, k0)) && k.decide(mar, true, false, k0 + 1) == null
                && "para".equals(k.decide(mal, true, false, k0 + 60_000)) && k.decide(mal, true, false, k0 + 120_000) == null, "en marcha: calibra una vez, avisa una vez y calla, aunque entre medias salga BIEN");
        check("calibra".equals(k.decide(mal, true, false, k0 + 7 * 3_600_000L)), "en marcha: 6 h después vuelve a empezar");
        for (int i = 0; i < 40; i++) { t[0] += 500; c.add(t[0], -2.2f, 1.2f, .95f, .95f, 110, true, .2, .1, null); }
        t[0] += 10 * 60_000;
        String cad = vuelta(c, 0.0, true, 110, 0.2, 0.95f, t);
        check(cad.contains("p10 +0") || cad.contains("p10 -0"), "las muestras de hace 10 min caducan: " + cad);
        c.motivo = "reset"; c.n = 0;
        String r = vuelta(c, 0.05, true, 110, 0.2, 0.95f, t);
        check(r != null && r.contains("tras reset") && r.contains("+5 cm") && r.endsWith("BIEN"), "centrado: " + r);
        check(vuelta(c, 0.05, true, 110, 0.2, 0.95f, t).contains("en marcha"), "una comprobación por reset, luego en marcha");
        c.motivo = "calibra"; c.n = 0;
        r = vuelta(c, -0.25, true, 110, 0.2, 0.95f, t);
        check(r != null && r.contains("-25 cm") && r.endsWith("REVISAR"), "descentrado: " + r);
        long m = t[0];
        check(c.decide(r, false, false, m) == null, "sin modo automático no calibra");
        check(c.decide(ini, true, false, m) == null, "BIEN no calibra");
        check("calibra".equals(c.decide(r, true, false, m)), "REVISAR con modo automático calibra");
        check(c.decide(r, true, true, m + 1000) == null, "con una calibración en marcha no lanza otra");
        check("calibra".equals(c.decide(r, true, false, m + 600_000)), "sigue mal tras calibrar: calibra otra vez (2ª)");
        check("para".equals(c.decide(r, true, false, m + 1_200_000)), "tras 2 que no lo arreglan: para y lo apunta");
        check(c.decide(r, true, false, m + 1_800_000) == null, "y no insiste");
        check(c.decide(ini, true, false, m + 2_400_000) == null && "calibra".equals(c.decide(r, true, false, m + 3_000_000)), "un BIEN vuelve a empezar la cuenta");
        check("calibra".equals(c.decide(r, true, false, m + 3_000_000 + 7 * 3_600_000L)), "6 h después también");
        c.motivo = "calibra"; c.n = 0;
        check(vuelta(c, 0.0, false, 110, 0.2, 0.95f, t) == null, "sin NAP no cuenta");
        check(vuelta(c, 0.0, true, 60, 0.2, 0.95f, t) == null, "a 60 km/h no cuenta");
        check(vuelta(c, 0.0, true, 110, 3.0, 0.95f, t) == null, "en curva (volante 3°) no cuenta");
        c.motivo = NapCentrado.MARCHA; c.n = 0;
        check(vuelta(c, 0.0, true, 110, 1.8, 0.95f, t) != null && vuelta(c, 0.0, true, 110, 2.2, 0.95f, t) == null, "en marcha admite 1,8° de volante y no 2,2°");
        c.motivo = "calibra"; c.n = 0;
        check(vuelta(c, 0.0, true, 110, 0.2, 0.4f, t) == null, "con líneas dudosas no cuenta");
        long t0 = t[0];
        String r2 = null; int n = 0;
        for (int i = 0; i < 2000 && r2 == null; i++) { t[0] += 100; n++; r2 = c.add(t[0], -1.7f, 1.7f, .95f, .95f, 110, true, .2, .1, null); }
        check(r2 != null && (t[0] - t0) >= 59_000, "a 10 muestras/s solo usa 2 por segundo: " + (t[0] - t0) / 1000 + " s");
        // 2.28: con solo el automático encendido (sin el botón de grabar, ya quitado) también se mide.
        NapCentrado.activar(false); NapCentrado.activarAuto(false);
        check(!NapCentrado.activo(), "todo apagado: no mide");
        NapCentrado.activarAuto(true);
        check(NapCentrado.activo() && NapCentrado.auto(), "solo el automático: mide");
        NapCentrado.activarAuto(false);
    }
}
