import ai.flow.common.nap.*;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Punto 1 (envío por USB): armado, lista blanca y el ciclo despertar → CONDUCIR → dormir → SILENT con una panda
 *  falsa, con el lazo real (NapLoop) en tiempo real. */
public final class NapConducirTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }

    static final class FakeIo implements NapDriver.PandaIo {
        final List<String> log = new ArrayList<>(); int beats, sent; boolean failSend;
        public synchronized void setSafety(int m, int p) { log.add("dc " + m + " " + p); }
        public synchronized void setAlternativeExperience(int v) { log.add("df " + v); }
        public synchronized void heartbeat(boolean e) throws Exception { if (failSend) throw new Exception("USB roto"); beats++; }
        public synchronized void send(List<NapControl.Tx> f) throws Exception { if (failSend) throw new Exception("USB roto"); sent += f.size(); }
        synchronized String last() { return log.isEmpty() ? "" : log.get(log.size() - 1); }
    }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("nap-conducir").toFile();
        File rec = new File(dir, "epas-parcheada"), arm = new File(dir, "nap-conducir");
        System.setProperty("prex.epas.parcheada", rec.getPath());
        System.setProperty("prex.nap.conducir", arm.getPath());
        System.setProperty("prex.nap.dormir.s", "3");
        System.setProperty("prex.napcontrol.dir", new File(dir, "reg").getPath());

        // --- armado
        check(NapArming.blocked(rec, arm, "S1") != null, "sin parche: no transmite");
        Files.write(rec.toPath(), NapArming.record("S1", "2026-12-05").getBytes());
        check(NapArming.blocked(rec, arm, "S1").contains("sin armar"), "parcheada pero sin armar: no transmite");
        arm.createNewFile();
        check(NapArming.blocked(rec, arm, "S1") == null, "parcheada + armada + misma panda: transmite");
        check(NapArming.blocked(rec, arm, "S2") != null && NapArming.blocked(rec, arm, null) != null, "otra panda (o sin serie): no transmite");
        Files.write(rec.toPath(), "basura".getBytes());
        check(NapArming.blocked(rec, arm, "S1") != null, "registro del parche no válido: no transmite");
        Files.write(rec.toPath(), NapArming.record("S1", "2026-12-05").getBytes());

        // --- lista blanca
        boolean threw;
        NapUsbGuard.checkControl(0xDC, 3, 1); NapUsbGuard.checkControl(0xDC, 37, 0); NapUsbGuard.checkControl(0xDC, 0, 0);
        NapUsbGuard.checkControl(0xDF, 0, 0); NapUsbGuard.checkControl(0xF3, 1, 0); NapUsbGuard.checkControl(0xF3, 0, 0);
        int[][] bad = {{0xDC, 17, 0}, {0xDC, 37, 1}, {0xDC, 3, 0}, {0xDF, 1, 0}, {0xDB, 1, 0}, {0xE0, 0, 0}, {0xF8, 1, 0}};
        int rejected = 0;
        for (int[] b : bad) { try { NapUsbGuard.checkControl(b[0], b[1], b[2]); } catch (SecurityException e) { rejected++; } }
        check(rejected == bad.length, "peticiones de control fuera de pandad (otro modo, flasheo, sin comprobaciones…): rechazadas");
        check(NapUsbGuard.frameAllowed(0x488, 0, 4) && NapUsbGuard.frameAllowed(0x214, 0, 3) && NapUsbGuard.frameAllowed(0x45, 0, 8)
                && !NapUsbGuard.frameAllowed(0x488, 1, 4) && !NapUsbGuard.frameAllowed(0x2B9, 0, 8) && !NapUsbGuard.frameAllowed(0x551, 0, 8)
                && !NapUsbGuard.frameAllowed(0x45, 2, 8), "tramas: solo 0x488/0x214/0x45 por el bus 0");

        // --- el lazo de verdad con una panda falsa
        FakeIo io = new FakeIo();
        NapLoop.pandaAttached(io, "S1");
        NapLoop.get();
        float[] plan = new float[ai.flow.common.NapLateral.IDX_N * ai.flow.common.NapLateral.PLAN_WIDTH];
        Thread plans = new Thread(() -> { while (true) { NapLoop.plan(System.nanoTime(), plan); try { Thread.sleep(50); } catch (InterruptedException e) { return; } } });
        plans.setDaemon(true); plans.start();
        Thread.sleep(2500);
        check(io.log.isEmpty() && io.beats == 0, "dormido (aunque haya planes): la panda ni se toca");
        NapLoop.remoteWake("prueba");
        Thread.sleep(3000);
        check(io.log.isEmpty(), "despertando: aún nada a la panda");
        Thread.sleep(3500);
        check(io.log.size() >= 3 && io.log.subList(0, 3).equals(java.util.Arrays.asList("dc 3 1", "df 0", "dc 37 0")) && NapLoop.driving(),
                "listo: ELM327(1) → alternative experience 0 → teslaPreap(37,0), como pandad: " + io.log);
        int b0 = io.beats; Thread.sleep(1000);
        check(io.beats - b0 >= 8 && io.beats - b0 <= 12, "heartbeat a 10 Hz (" + (io.beats - b0) + " en 1 s)");
        Thread.sleep(3500);
        check(io.last().equals("dc 0 0") && !NapLoop.driving(), "3 s sin enganchar (prueba) → dormido → SILENT: " + io.log);
        int b1 = io.beats; Thread.sleep(1000);
        check(io.beats == b1, "dormido: sin heartbeat de NAP (vuelve el del lector)");

        // sin armar: despierta pero no transmite
        arm.delete();
        int n0 = io.log.size();
        NapLoop.remoteWake("prueba sin armar");
        Thread.sleep(6500);
        check(io.log.size() == n0 && !NapLoop.driving() && NapLoop.armText().contains("sin armar"), "despierto pero sin armar: nada a la panda (" + NapLoop.armText() + ")");
        Thread.sleep(3500);

        // fallo de USB: SILENT y no reintenta
        arm.createNewFile();
        NapLoop.remoteWake("prueba fallo");
        Thread.sleep(6500);
        check(NapLoop.driving(), "armado otra vez: transmite");
        io.failSend = true;
        Thread.sleep(500);
        check(!NapLoop.driving() && io.last().equals("dc 0 0"), "fallo de USB → SILENT al momento");
        io.failSend = false;
        int n1 = io.log.size(), b2 = io.beats; Thread.sleep(1500);
        boolean onlySilent = true;
        for (String x : io.log.subList(n1, io.log.size())) if (!x.equals("dc 0 0")) onlySilent = false;
        check(onlySilent && io.beats == b2 && !NapLoop.driving(), "tras el fallo no se reintenta: solo SILENT, ningún heartbeat (hasta volver a despertar)");
        System.out.println("TODO OK");
        System.exit(0);
    }
}
