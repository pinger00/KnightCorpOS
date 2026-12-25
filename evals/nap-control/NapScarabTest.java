import ai.flow.common.ModeloElegido;
import ai.flow.common.nap.*;
import java.io.*;
import java.util.*;

/** Con Scarab elegido, todo igual que con el actual. Lazo entero con el CAN real:20 (doble tirón a 47 km/h a los ~36 s) y
 *  una panda simulada. Modo «engancha»: despierta, y el doble tirón engancha y manda la dirección. Modo «espera» (con
 *  -Dprex.nap.dormir.s=8 y crucero adaptativo): la cámara sigue despierta pero la panda se calla a los 8 s sin
 *  enganchar, y el doble tirón la vuelve a preparar con aviso en pantalla. */
public final class NapScarabTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "MAL  ") + what); if (!ok) System.exit(1); }
    static final class Io implements NapDriver.PandaIo {
        final List<String> log = Collections.synchronizedList(new ArrayList<>()); volatile int angulo, total, palanca;
        public void setSafety(int m, int p) { log.add("dc " + m + " " + p); }
        public void setAlternativeExperience(int v) { }
        public void heartbeat(boolean e) { }
        public void send(List<NapControl.Tx> f) { for (NapControl.Tx t : f) { total++; if (t.addr == 0x488 && (t.dat[2] & 0xC0) == 0x40) angulo++; if (t.addr == 0x45) palanca++; } }
    }
    public static void main(String[] a) throws Exception {
        check(ModeloElegido.SCARAB, "Scarab elegido");
        List<Object[]> can = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(a[0]))) { String l; while ((l = r.readLine()) != null) {
            String[] f = l.split(","); byte[] b = new byte[f[3].length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(f[3].substring(2 * i, 2 * i + 2), 16);
            can.add(new Object[]{Double.parseDouble(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2], 16), b}); } }
        boolean espera = a[1].equals("espera");
        Io io = new Io(); NapLoop.get(); NapLoop.pandaAttached(io, "S1");
        float[] p = new float[1151];
        Thread t = new Thread(() -> { while (true) { NapLoop.plan(System.nanoTime(), p); try { Thread.sleep(95); } catch (InterruptedException e) { return; } } }); t.setDaemon(true); t.start();
        Thread.sleep(1500);
        if (espera) NapLoop.setCrucero(true, "prueba"); else NapLoop.remoteWake("prueba");
        long t0 = System.nanoTime(); boolean was = false, callada = false, rearmada = false; String aviso = null; double vEng = -1;
        for (Object[] f : can) {
            double s = (Double) f[0];
            while (System.nanoTime() - t0 < s * 1e9) Thread.sleep(0, 200_000);
            NapLoop.frame((Integer) f[1], (Integer) f[2], (byte[]) f[3]);
            NapLoop.Car c = NapLoop.car(); if (c == null) continue;
            boolean h = NapLoop.holding();
            if (h != was) { was = h; System.out.printf(Locale.ROOT, "   %.1f s %s a %.0f km/h%n", s, h ? "ENGANCHA" : "suelta", c.vEgo * 3.6); if (h) vEng = c.vEgo * 3.6; }
            if (espera && !callada && s > 5 && !NapLoop.driving() && io.log.size() > 1) { callada = true; System.out.printf(Locale.ROOT, "   %.1f s panda callada, cámara: %s, registro %s%n", s, NapLoop.wakeName(), io.log); }
            if (espera && callada && !rearmada && NapLoop.driving()) { rearmada = true; String[] al = NapLoop.alert(); aviso = al == null ? null : al[0] + " / " + al[1]; System.out.printf(Locale.ROOT, "   %.1f s doble tirón: transmite otra vez; aviso %s%n", s, aviso); }
        }
        System.out.printf(Locale.ROOT, "   tramas: dirección activa %d, palanca imitada %d, total %d%n", io.angulo, io.palanca, io.total);
        if (!espera) {
            check(vEng > 40 && vEng < 50, "engancha con el doble tirón a " + Math.round(vEng) + " km/h, sin límite de 65");
            check(io.angulo > 20, "y manda la dirección (" + io.angulo + " tramas)");
            check(io.palanca <= 2, "imita la palanca " + io.palanca + " veces (con 6 el crucero da fallo)");
        } else {
            check(callada && NapLoop.wakeName().equals("listo"), "sin enganchar: la panda se calla y la cámara sigue para el crucero");
            check(rearmada && aviso != null && aviso.startsWith("PrexPilot preparado"), "el doble tirón la vuelve a preparar, con aviso");
            check(io.angulo == 0, "nunca manda dirección sin enganchar");
        }
        System.exit(0);
    }
}
