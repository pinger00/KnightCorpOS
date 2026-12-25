import ai.flow.common.nap.NapControl;
import ai.flow.common.nap.NapHands;
import ai.flow.common.nap.NapUsbGuard;
import java.util.Collections;

/** Punto 4: manos sin monitor: < 0,3 Nm → 30 s pantalla, 45 s sonido, 60 s bajar el crucero sin soltar. */
public final class NapHandsTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }
    static final long MS = 1_000_000L, S = 1000 * MS;
    public static void main(String[] a) throws Exception {
        NapHands h = new NapHands();
        long t = 0;
        // 100 Hz, enganchado, crucero a 100 km/h, sin manos (0,1 Nm)
        int[] evAt = new int[100]; int presses = 0; long firstPress = -1, lastPress = -1;
        for (; t <= 70 * S; t += 10 * MS) {
            int ev = h.tick(t, true, t == 0 ? 0.6 : 0.1, true, 100, 80);
            if (ev != 0) evAt[ev] = (int) (t / S);
            if (h.downDue) { h.pressed(t); presses++; if (firstPress < 0) firstPress = t; lastPress = t; }
        }
        check(evAt[NapHands.EV_MANOS_PANTALLA] == 30, "30 s sin manos: pantalla");
        check(evAt[NapHands.EV_MANOS_VOZ] == 45, "45 s: sonido");
        check(evAt[NapHands.EV_MANOS_BAJA] == 60, "60 s: empieza a bajar el crucero");
        check(firstPress == 60 * S && presses == 6 && lastPress == 70 * S, "una pulsación cada 2 s desde los 60 s (" + presses + " en 10 s)");
        check(h.tick(t, true, -0.35, true, 100, 80) == NapHands.EV_MANOS_OK && h.level == NapHands.NADA, "0,35 Nm (cualquier sentido): manos de vuelta, todo a cero");
        // las manos a ratos reinician la cuenta
        NapHands r = new NapHands(); boolean any = false;
        for (long u = 0; u <= 120 * S; u += 10 * MS) { double tq = (u % (25 * S)) < 100 * MS ? 0.5 : 0.05; if (r.tick(u, true, tq, true, 100, 80) != 0) any = true; }
        check(!any, "un toque de ≥ 0,3 Nm cada 25 s: nunca avisa");
        // crucero ya a 40 km/h: no baja más
        NapHands m = new NapHands(); int pm = 0;
        for (long u = 0; u <= 70 * S; u += 10 * MS) { m.tick(u, true, u == 0 ? 1 : 0, true, 40, 80); if (m.downDue) { m.pressed(u); pm++; } }
        check(pm == 0 && m.level == NapHands.BAJANDO, "crucero a 40 km/h: aviso pero no baja más");
        NapHands o = new NapHands(); int po = 0;
        for (long u = 0; u <= 70 * S; u += 10 * MS) { o.tick(u, true, u == 0 ? 1 : 0, false, 100, 80); if (o.downDue) { o.pressed(u); po++; } }
        check(po == 0, "sin crucero activo: no pulsa");
        // sin dirección de NAP: nada, y al soltar se cierra el aviso
        NapHands n = new NapHands(); int en = 0;
        for (long u = 0; u <= 70 * S; u += 10 * MS) if (n.tick(u, false, 0, true, 100, 80) != 0) en++;
        check(m.lowering == false && o.lowering == false, "si no se puede bajar, no dice que baja");
        // Parado: nunca avisa; parar cierra un aviso; al arrancar cuenta de cero
        NapHands q = new NapHands(); int eq = 0;
        for (long u = 0; u <= 120 * S; u += 10 * MS) if (q.tick(u, true, 0, true, 100, 0) != 0) eq++;
        check(eq == 0, "parado 2 min sin manos: nunca avisa");
        int primero = -1;
        for (long u = 120 * S; u <= 160 * S; u += 10 * MS) { int ev = q.tick(u, true, 0, true, 100, 50); if (ev != 0 && primero < 0) primero = (int) ((u - 120 * S) / S); }
        check(primero == 30 || primero == 29, "al arrancar, 30 s desde cero (" + primero + ")");
        check(q.tick(160 * S + MS, true, 0, true, 100, 3) == NapHands.EV_MANOS_OK && q.level == NapHands.NADA, "frenar hasta parar cierra el aviso");
        // crucero que se activa pasados los 60 s: entonces sí anuncia y baja
        NapHands z = new NapHands(); int baja = -1;
        for (long u = 0; u <= 80 * S; u += 10 * MS) { int ev = z.tick(u, true, u == 0 ? 1 : 0, u >= 70 * S, 100, 80); if (ev == NapHands.EV_MANOS_BAJA) baja = (int) (u / S); if (z.downDue) z.pressed(u); }
        check(baja == 70 && z.presses == 6, "crucero activado a los 70 s: anuncia y baja entonces");
        check(en == 0, "NAP sin dirección activa: nunca avisa");
        check(h.tick(t + 1, true, 0, true, 100, 80) == 0, "tras volver las manos empieza de cero");
        // la trama: palanca abajo con el formato de NAP y permitida por el filtro de la app
        NapControl c = new NapControl();
        NapControl.Tx tx = c.decelRequest();
        check(tx.addr == 0x45 && tx.bus == 0 && (tx.dat[0] & 0x3F) == 32, "trama 0x45 bus 0 con SpdCtrlLvr_Stat = 32 (DN_1ST)");
        NapUsbGuard.checkFrames(Collections.singletonList(tx));
        check(true, "NapUsbGuard la deja pasar");
        System.out.println("TODO OK");
    }
}
