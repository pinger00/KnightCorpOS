import ai.flow.common.nap.NapCrucero;
import ai.flow.common.nap.NapCurvas;

/** El crucero que actúa. Lo nuestro no mueve el tope del conductor; al irse el de delante se vuelve al tope; el conductor manda. */
public class CruceroActuaTest {
    static int fallos;
    static void ok(boolean c, String m) { System.out.println((c ? "ok   " : "FALLA ") + m); if (!c) fallos++; }
    public static void main(String[] a) {
        NapCrucero k = new NapCrucero(); k.activar(true);
        long t = 0, dt = 10_000_000L; double set = 100, v = 100 / 3.6;
        // 20 s detrás de uno a 70 km/h a 40 m: la fijada baja a toques de 1 km/h, uno por segundo.
        for (int i = 0; i < 2000; i++, t += dt) {
            if (i % 5 == 0) k.lead(t, .9, 40, 70 / 3.6, v);
            k.tick(t, true, set, v, 0, true);
            if (i % 100 == 0) set += k.toque(set);
        }
        ok(k.marcada == 100, "el tope sigue en 100 aunque la fijada haya bajado a " + set);
        ok(set < 90, "la fijada ha bajado (" + set + ")");
        // Se va: vuelve a subir hasta el tope, sin pasarlo.
        for (int i = 0; i < 6000; i++, t += dt) { if (i % 5 == 0) k.lead(t, 0, 0, 0, v); k.tick(t, true, set, v, 0, true); if (i % 100 == 0) set += k.toque(set); }
        ok(set >= 98 && set <= 100, "vuelve al tope sin pasarlo (" + set + ")");
        // El conductor baja con su palanca: el tope baja con él.
        set = 95; k.tick(t, true, set, v, -1, true); t += dt;
        ok(k.marcada == 95, "el conductor baja a 95: tope 95 (" + k.marcada + ")");
        for (int i = 0; i < 1000; i++, t += dt) { if (i % 5 == 0) k.lead(t, 0, 0, 0, v); k.tick(t, true, set, v, 0, true); if (i % 100 == 0) set += k.toque(set); }
        ok(set <= 95, "no sube por encima de lo que bajó el conductor (" + set + ")");
        // La fijada cambia unos ms después del toque del conductor; el tope debe seguirla mientras dura su toque.
        NapCrucero e = new NapCrucero(); e.activar(true); long t3 = 0; double s3 = 100;
        for (int i = 0; i < 300; i++, t3 += dt) { if (i % 5 == 0) e.lead(t3, 0, 0, 0, v); e.tick(t3, true, s3, v, 0, true); }
        e.tick(t3, true, 100, v, -1, true); t3 += dt;            // flanco: el coche aún dice 100
        for (int i = 0; i < 150; i++, t3 += dt) { if (i % 5 == 0) e.lead(t3, 0, 0, 0, v); e.tick(t3, true, 97, v, -1, true); }   // ventana de 1,5 s
        ok(e.marcada == 97, "el conductor baja a 97 con la palanca: el tope le sigue (" + e.marcada + ")");
        ok(e.toque(97) == 0, "y no le devuelve la velocidad");
        // Frena (crucero fuera) y reanuda a la fijada que dejó el adaptativo: el tope sigue siendo el suyo.
        NapCrucero r = new NapCrucero(); r.activar(true); long t4 = 0;
        for (int i = 0; i < 100; i++, t4 += dt) { if (i % 5 == 0) r.lead(t4, 0, 0, 0, v); r.tick(t4, true, 100, v, 0, true); }
        for (int i = 0; i < 100; i++, t4 += dt) { if (i % 5 == 0) r.lead(t4, 0, 0, 0, v); r.tick(t4, true, 85, v, 0, true); }   // el adaptativo la bajó
        r.tick(t4, false, 85, v, 0, true); t4 += dt;               // frena
        for (int i = 0; i < 100; i++, t4 += dt) { if (i % 5 == 0) r.lead(t4, 0, 0, 0, v); r.tick(t4, true, 85, v, 0, true); }   // reanuda
        ok(r.marcada == 100, "reanuda a 85 tras frenar: el tope sigue en 100 (" + r.marcada + ")");
        r.tick(t4, false, 85, v, 0, true); t4 += dt;
        for (int i = 0; i < 100; i++, t4 += dt) { if (i % 5 == 0) r.lead(t4, 0, 0, 0, v); r.tick(t4, true, 70, v, 0, true); }   // fija otra
        ok(r.marcada == 70, "fija 70 a mano: el tope es 70 (" + r.marcada + ")");
        // Sin imágenes de la cámara no se toca nada.
        long t2 = t + 3_000_000_000L; k.tick(t2, true, 80, v, 0, true);
        ok(k.toque(80) == 0, "sin cámara: ningún toque");
        // Sin actuar (solo mira) la marcada es siempre la fijada real.
        NapCrucero m = new NapCrucero(); m.activar(true); m.lead(0, .9, 40, 70 / 3.6, v);
        m.tick(0, true, 88, v, 0, false); ok(m.marcada == 88, "solo mira: marcada = fijada");
        // Nunca por debajo del mínimo del crucero.
        NapCrucero b = new NapCrucero(); b.activar(true); double s2 = 40; t = 0;
        for (int i = 0; i < 3000; i++, t += dt) { if (i % 5 == 0) b.lead(t, .9, 10, 5 / 3.6, 40 / 3.6); b.tick(t, true, s2, 40 / 3.6, 0, true); if (i % 100 == 0) s2 += b.toque(s2); }
        ok(s2 >= NapCrucero.MIN_KPH, "no baja de " + NapCrucero.MIN_KPH + " (" + s2 + ")");
        // Ritmo según lo que falta: lejos del objetivo, falta ≥ 3; en el objetivo, 0.
        NapCrucero f = new NapCrucero(); f.activar(true); t = 0;
        for (int i = 0; i < 300; i++, t += dt) { if (i % 5 == 0) f.lead(t, .9, 15, 40 / 3.6, 60 / 3.6); f.tick(t, true, 60, 60 / 3.6, 0, true); }
        ok(f.toque(60) < 0 && f.falta(60) >= 3, "a 60 con el de delante a 40 cerca: baja y falta " + Math.round(f.falta(60)));
        ok(f.falta(f.marcada) >= 0 && new NapCrucero().falta(60) == 0, "apagado: falta 0");
        // Curvas en sombra: recta → sin límite; curva de radio 25 m a 12 m/s → unos 25-30 km/h.
        float[] recta = new float[33 * 15], curva = new float[33 * 15];
        for (int i = 0; i < 33; i++) { double ti = 10 * Math.pow(i / 32.0, 2); recta[i * 15] = curva[i * 15] = (float) (12 * ti); recta[i * 15 + 3] = curva[i * 15 + 3] = 12; curva[i * 15 + 14] = 12f / 25; }
        ok(NapCurvas.limiteKmh(recta) > 900, "curvas: recta sin límite (" + Math.round(NapCurvas.limiteKmh(recta)) + ")");
        double lc = NapCurvas.limiteKmh(curva);
        ok(lc > 24 && lc < 31, "curvas: radio 25 m → " + Math.round(lc) + " km/h");
        System.out.println(fallos == 0 ? "CruceroActuaTest OK" : "CruceroActuaTest FALLA " + fallos);
        if (fallos != 0) System.exit(1);
    }
}
