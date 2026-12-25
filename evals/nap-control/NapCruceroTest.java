import ai.flow.common.nap.*;
import java.io.*;
import java.net.InetAddress;
import java.util.*;

/** NapCrucero (solo mira): reglas, y coche virtual que obedece sobre los tramos reales del conductor (exportar.py). */
public final class NapCruceroTest {
    static int n;
    static void check(boolean b, String s) { if (!b) throw new AssertionError("FALLA " + s); n++; System.out.println("ok  " + s); }
    static final long MS = 1_000_000L;
    static long now;
    /** s segundos: imágenes a 10/s y lazo a 100/s. */
    static void run(NapCrucero c, double s, double p, double x, double vl, boolean cam, boolean on, double set, double v) {
        for (int i = 0; i < s * 100; i++) {
            now += 10 * MS;
            if (cam && i % 10 == 0) c.lead(now, p, x, vl, v);
            c.tick(now, on, set, v);
            if (c.pedida > c.marcada + 1e-9) throw new AssertionError("pide más de lo marcado");
        }
    }
    static InetAddress gwPrueba() throws Exception { return InetAddress.getByName("192.168.43.1"); }
    static InetAddress otroPrueba() throws Exception { return InetAddress.getByName("192.168.43.9"); }
    public static void main(String[] a) throws Exception {
        double v = 100 / 3.6;
        NapCrucero c = new NapCrucero();
        run(c, 1, .9, 30, 20, true, true, 100, v);
        check(!c.activo() && c.texto() == null && c.pedida == 0, "apagado al arrancar: no calcula nada");
        c.activar(true);
        run(c, 1, 0, 0, 0, true, false, 100, v); check(c.estado == NapCrucero.SIN_CRUCERO, "sin crucero del coche: pide que marques tu velocidad");
        run(c, 2, 0, 0, 0, true, true, 100, v); check(c.estado == NapCrucero.LIBRE && c.pedida == 100, "carretera libre: la velocidad del conductor");
        run(c, 8, .9, 54, 80 / 3.6, true, true, 100, v); check(c.estado == NapCrucero.SIGUE && c.pedida > 75 && c.pedida < 95, "coche a 80 delante: baja a " + Math.round(c.pedida));
        double baja = c.pedida;
        run(c, 1.5, 0, 0, 0, true, true, 100, v); check(Math.abs(c.pedida - baja) < 1e-9, "la cámara lo pierde 1,5 s: no sube");
        run(c, 8, 0, 0, 0, true, true, 100, v); check(c.estado == NapCrucero.LIBRE && c.pedida == 100, "se va: vuelve a los 100 del conductor, ni uno más");
        run(c, 8, .9, 54, 80 / 3.6, true, true, 100, v);
        run(c, .1, .9, 54, 80 / 3.6, true, true, 120, v); check(c.marcada == 120 && c.pedida < 95, "el conductor sube a 120 con coche delante: nuevo tope, sin acelerar contra él");
        run(c, .1, .9, 54, 80 / 3.6, true, true, 70, v); check(c.pedida <= 70, "el conductor baja a 70: manda el conductor");
        // Se desactiva igual que ahora; la velocidad solo se controla con el crucero puesto (la dirección va aparte).
        run(c, .01, .9, 54, 80 / 3.6, true, false, 70, v); check(c.estado == NapCrucero.SIN_CRUCERO && c.pedida == 0 && c.marcada == 0, "el conductor quita el crucero (freno o palanca): deja de pedir en el mismo ciclo");
        run(c, 5, .9, 54, 80 / 3.6, true, false, 70, v); check(c.pedida == 0, "sin crucero puesto no pide nada aunque haya coche delante");
        run(c, .01, 0, 0, 0, true, true, 70, v); check(c.marcada == 70, "lo vuelve a poner: cuenta la velocidad marcada ahora");
        run(c, 3, 0, 0, 0, false, true, 70, v); check(c.estado == NapCrucero.SIN_CAMARA, "sin imágenes: lo dice y no sigue a nadie");
        c.activar(false); c.activar(true);
        run(c, 3, .9, 25, 40 / 3.6, true, true, 100, v); check(c.estado == NapCrucero.FRENA, "se acerca demasiado deprisa: «frenarías tú»");
        run(c, 2, Double.NaN, Double.NaN, Double.NaN, true, true, 100, v); check(!Double.isNaN(c.pedida), "salida rota del modelo: ignorada");
        // Distancia elegible. Mismo coche a 60 m y 90 km/h: larga pide menos que media, y media que corta.
        double[] pide = new double[4];
        for (int nv = 1; nv <= 3; nv++) { check(NapCrucero.distancia(nv), "distancia " + NapCrucero.DISTANCIAS[nv - 1] + " aceptada");
            c.activar(false); c.activar(true); run(c, 2, 0, 0, 0, true, true, 110, v); run(c, 10, .9, 60, 90 / 3.6, true, true, 110, v); pide[nv] = c.pedida; }
        check(pide[3] < pide[2] && pide[2] < pide[1], String.format(java.util.Locale.ROOT, "a 60 m de uno a 90: corta %.0f, media %.0f, larga %.0f km/h", pide[1], pide[2], pide[3]));
        check(!NapCrucero.distancia(0) && !NapCrucero.distancia(4) && NapCrucero.distancia() == 3, "otro número no cambia la distancia");
        NapCrucero.distancia(2);
        check(NapPrepare.distancia("PXW1distancia3".getBytes(), 14, gwPrueba(), gwPrueba()) == 3 && NapPrepare.distancia("PXW1distancia3".getBytes(), 14, otroPrueba(), gwPrueba()) == 0
              && NapPrepare.distancia("PXW1distancia9".getBytes(), 14, gwPrueba(), gwPrueba()) == 0, "«PXW1distancia1..3» solo desde el móvil de PREX");
        // Alguien se mete en el hueco; primero mirar a qué velocidad va.
        double yo103 = 103 / 3.6;
        c.activar(false); c.activar(true); run(c, 2, 0, 0, 0, true, true, 104, yo103);
        run(c, 1.5, .9, 21, 107 / 3.6, true, true, 104, yo103); check(c.estado != NapCrucero.FRENA, "se mete a 21 m a 107 (yo 103): se aleja, no es «frena tú» (" + c.nombre() + ")");
        c.activar(false); c.activar(true); run(c, 2, 0, 0, 0, true, true, 104, yo103);
        run(c, 1.5, .9, 21, 98 / 3.6, true, true, 104, yo103); check(c.estado == NapCrucero.FRENA, "se mete a 21 m a 98 (yo 103): más lento y cerca, «frena tú»");
        c.activar(false); c.activar(true);
        run(c, 1, 0, 0, 0, true, true, 100, v); c.lead(now += 10 * MS, .9, 12, 5, v); c.tick(now, true, 100, v);
        check(!c.delante, "una sola imagen suelta con un coche: no cuenta");

        // Recuperar antes si hay hueco y el de delante se va; cerca, lo de siempre.
        double yo70 = 70 / 3.6;
        c.activar(false); c.activar(true); run(c, 2, 0, 0, 0, true, true, 100, yo70); run(c, 12, .9, 32, 70 / 3.6, true, true, 100, yo70);
        double bajo = c.pedida; check(bajo < 70, "a 32 m de uno a 70: pide menos que él (" + Math.round(bajo) + ")");
        run(c, 4, .9, 35, 78 / 3.6, true, true, 100, yo70); check(c.pedida >= 75.5 && c.pedida <= 78, "hueco de 1,8 s y el de delante a 78: recupera hasta " + Math.round(c.pedida));
        c.activar(false); c.activar(true); run(c, 2, 0, 0, 0, true, true, 100, yo70); run(c, 12, .9, 24, 78 / 3.6, true, true, 100, yo70);
        check(c.pedida < 74.5, "a 1,2 s, aunque se vaya: sigue dejando hueco (" + Math.round(c.pedida) + ")");

        InetAddress gw = InetAddress.getByName("192.168.43.1"), otro = InetAddress.getByName("192.168.43.9");
        byte[] on = NapPrepare.CRUCERO_ON, off = NapPrepare.CRUCERO_OFF;
        check(NapPrepare.accept(on, on, on.length, gw, gw) && !NapPrepare.accept(on, off, off.length, gw, gw) && !NapPrepare.accept(on, on.length, gw, gw)
                && !NapPrepare.accept(on, on, on.length, otro, gw), "orden de voz: activar y desactivar no se confunden, y solo desde el móvil del conductor");

        // Coche virtual que obedece: hace lo pedido solo con retención; luego 25 s libres.
        Map<Integer, List<double[]>> T = new TreeMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(new FileInputStream(a[0]))))) {
            String l; while ((l = r.readLine()) != null) { String[] q = l.split(","); double[] d = new double[q.length]; for (int i = 0; i < d.length; i++) d[i] = Double.parseDouble(q[i]);
                T.computeIfAbsent((int) d[0], k -> new ArrayList<>()).add(d); }
        }
        Random rnd = new Random(Long.getLong("semilla", 1)); int frena = 0, choque = 0, noVuelve = 0, cambios = 0; double min = 0, pasos = 0;
        List<Double> huecos = new ArrayList<>(), vuelta = new ArrayList<>();
        for (List<double[]> L : T.values()) {
            NapCrucero k = new NapCrucero(); k.activar(true); now += 1000 * MS;
            double vmax = 0; for (double[] d : L) vmax = Math.max(vmax, d[4]);
            double set = Math.round(vmax * 3.6), u = L.get(0)[4], dx = L.get(0)[2], hueco = 99; boolean fr = false; double ant = set; int dir = 0; double freno = -1, tt = 0, kc = 0, yo = 0; boolean ver = System.getProperty("ver") != null && T.get(Integer.parseInt(System.getProperty("ver"))) == L;
            for (double[] d : L) {
                kc += d[4] * .1; dx = kc + d[2] - yo;   // posición real del de delante (la medida), no su velocidad integrada
                if (ver) System.out.printf(Locale.ROOT, "%.1f dist %.0f (filtro %.0f) vl %.0f yo %.0f kc %.0f pide %.0f %s%n", tt, dx, k.x, d[3] * 3.6, u * 3.6, d[4] * 3.6, k.pedida, k.nombre());
                k.lead(now, .9, dx + rnd.nextGaussian() * (dx < 40 ? 2 : 3.5), d[3], u);
                for (int i = 0; i < 10; i++) { now += 10 * MS; k.tick(now, true, set, u);
                    if (k.pedida > set) throw new AssertionError("pide más de lo marcado"); }
                int nd = (int) Math.signum(k.pedida - ant); if (nd != 0 && dir != 0 && nd != dir) cambios++; if (nd != 0) dir = nd;
                pasos += Math.abs(k.pedida - ant); ant = k.pedida;
                tt += .1; if (freno < 0 && k.estado == NapCrucero.FRENA) { freno = tt; fr = true; }
                if (freno > 0 && tt > freno + 1.5) { u = Math.max(0, u - .5); yo += u * .1; hueco = Math.min(hueco, dx / Math.max(u, 1)); if (u < d[3]) break; continue; }   // The driver frena 1,5 s después (5 m/s²)
                double acc = Math.max(-ret(u * 3.6), Math.min(.8, (k.pedida / 3.6 - u) / .8)); u = Math.max(0, u + acc * .1);
                yo += u * .1; min += .1 / 60; hueco = Math.min(hueco, dx / Math.max(u, 1));
                
                if (u < 30 / 3.6) break;
            }
            if (fr) frena++; if (hueco < .3) choque++; if (fr) System.out.printf(Locale.ROOT, "    tramo " + L.get(0)[0] + " frenas tú: aviso a los %.0f s, hueco mínimo %.1f s%n", freno, hueco); huecos.add(hueco);
            double t = 0; for (; t < 40 && k.pedida < set; t += .1) { k.lead(now, 0, 0, 0, u); for (int i = 0; i < 10; i++) { now += 10 * MS; k.tick(now, true, set, u); } }
            if (k.pedida != set) noVuelve++; vuelta.add(t);
        }
        Collections.sort(huecos); Collections.sort(vuelta);
        System.out.printf(Locale.ROOT, "    %d tramos, %.0f min: hace falta el freno del conductor en %d; hueco mínimo mediano %.1f s, peor %.1f s; < 0,3 s en %d; vuelve a lo marcado en %.0f s (mediana) y %.0f s (peor); %.0f km/h de toques por minuto, %.1f cambios de sentido por minuto%n",
                T.size(), min, frena, huecos.get(huecos.size() / 2), huecos.get(0), choque, vuelta.get(vuelta.size() / 2), vuelta.get(vuelta.size() - 1), pasos / min, cambios / min);
        check(noVuelve == 0, "siempre vuelve a la velocidad del conductor");
        check(frena <= 10 && choque == 0, "frenando tú 1,5 s después del aviso, nunca a menos de 0,3 s del de delante");
        System.out.println(n + " ok");
    }
    static double ret(double k) { double[] v = {0, 5, 10, 30, 70, 90, 130}, r = {0, .4, 1.1, 1.4, 1.4, .5, .5}; for (int i = 1; i < 7; i++) if (k <= v[i]) return r[i - 1] + (r[i] - r[i - 1]) * (k - v[i - 1]) / (v[i] - v[i - 1]); return .5; }
}
