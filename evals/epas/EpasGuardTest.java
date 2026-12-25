import ai.flow.common.EpasFlasher;
import ai.flow.common.EpasGuard;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** EpasGuard: the same stops as the Termux launcher (test_parche_movil.py). */
public final class EpasGuardTest {
    static byte[] health(int mv, int controls, int mode) {
        byte[] h = new byte[59];
        h[4] = (byte) mv; h[5] = (byte) (mv >> 8); h[6] = (byte) (mv >> 16); h[34] = (byte) controls; h[36] = (byte) mode;
        return h;
    }
    static void stops(Runnable r, String text) {
        try { r.run(); } catch (RuntimeException e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            if (!String.valueOf(c.getMessage()).contains(text)) throw new AssertionError("esperaba «" + text + "», salió: " + c.getMessage());
            System.out.println("ok  " + c.getMessage()); return;
        }
        throw new AssertionError("no paró: " + text);
    }
    interface T { void run() throws Exception; }
    static Runnable w(T t) { return () -> { try { t.run(); } catch (Exception e) { throw new RuntimeException(e); } }; }

    public static void main(String[] a) throws Exception {
        String s = "0123456789abcdef01234567", v = "DEV-282fae70-DEBUG";
        byte[] ver = {18, 4, 5};
        System.out.println("ok  " + EpasGuard.checkPanda(s, s, v, ver, health(13600, 0, 0)));
        stops(w(() -> EpasGuard.checkPanda(s, "otra", v, ver, health(13600, 0, 0))), "no es la registrada");
        stops(w(() -> EpasGuard.checkPanda("", s, v, ver, health(13600, 0, 0))), "ninguna panda registrada");
        stops(w(() -> EpasGuard.checkPanda(s, null, v, ver, health(13600, 0, 0))), "no es la registrada");
        stops(w(() -> EpasGuard.checkPanda(s, s, "DEV-2b70e283-DEBUG", ver, health(13600, 0, 0))), "no es el de NAP");
        stops(w(() -> EpasGuard.checkPanda(s, s, v, new byte[]{16, 4, 5}, health(13600, 0, 0))), "versiones");
        stops(w(() -> EpasGuard.checkPanda(s, s, v, ver, health(13600, 0, 3))), "SILENT");
        stops(w(() -> EpasGuard.checkPanda(s, s, v, ver, health(13600, 1, 0))), "SILENT");
        stops(w(() -> EpasGuard.checkPanda(s, s, v, ver, health(12100, 0, 0))), "12.5 V");

        // The final 12 V gate right before a write.
        System.out.println("ok  " + EpasGuard.requireVolts(health(13600, 0, 0)));
        stops(w(() -> EpasGuard.requireVolts(health(12100, 0, 0))), "justo antes de escribir");
        stops(w(() -> EpasGuard.requireVolts(new byte[10])), "estado completo");

        File dir = Files.createTempDirectory("epas-guard-").toFile(), sd = new File(dir, "sd"), home = new File(dir, "home");
        stops(w(() -> EpasGuard.requireTodaysRead(dir)), "primero LEER");
        File fw = new File(dir, EpasFlasher.FW_NAME);
        Files.write(fw.toPath(), new byte[]{1, 2, 3});
        EpasGuard.beforeRead(dir);
        if (fw.exists() || !new File(dir, EpasFlasher.FW_NAME + ".anterior").exists()) throw new AssertionError("no apartó la caché");
        System.out.println("ok  caché apartada antes de leer");
        long t0 = System.currentTimeMillis();
        Files.copy(new File(a[0]).toPath(), fw.toPath(), StandardCopyOption.REPLACE_EXISTING);   // what the script reads
        System.out.println("ok  copias: " + EpasGuard.afterRead(dir, new File[]{home, sd}, t0).size());
        System.out.println("ok  " + EpasGuard.requireTodaysRead(dir));
        File stamp = new File(dir, "extraccion-hoy.txt");
        java.util.List<String> good = Files.readAllLines(stamp.toPath());
        for (String[] bad : new String[][]{{"", ""}, {good.get(2), good.get(2)}, {}}) {
            java.util.List<String> l = new java.util.ArrayList<>(good.subList(0, 2)); java.util.Collections.addAll(l, bad);
            Files.write(stamp.toPath(), l);
            stops(w(() -> EpasGuard.requireTodaysRead(dir)), "dos copias de seguridad distintas");
        }
        Files.write(stamp.toPath(), good);
        // Recovery with yesterday's original, cache gone and no read today.
        Files.write(stamp.toPath(), java.util.Arrays.asList("2026-11-30", good.get(1), good.get(2), good.get(3)));
        fw.delete();
        stops(w(() -> EpasGuard.requireTodaysRead(dir)), "no es de hoy");
        System.out.println("ok  " + EpasGuard.requireRestorable(dir, new File[]{home, sd}));
        if (!EpasFlasher.FW_MD5SUM.equals(EpasGuard.digest("MD5", fw))) throw new AssertionError("no repuso el original");
        System.out.println("ok  restaurar con la copia de ayer: permitido (escribir un parche nuevo: no)");
        File empty = Files.createTempDirectory("epas-vacio-").toFile();
        stops(w(() -> EpasGuard.requireRestorable(empty, new File[]{new File(empty, "x")})), "ninguna copia verificada");
        File bad = Files.createTempDirectory("epas-malo-").toFile(); File bd = new File(bad, "c"); bd.mkdirs();
        Files.write(new File(bd, "20261130-000000-" + EpasFlasher.FW_MD5SUM + ".bin").toPath(), new byte[]{1, 2, 3});  // name lies
        stops(w(() -> EpasGuard.requireRestorable(bad, new File[]{bd})), "ninguna copia verificada");
        // A new read withdraws the authorisation; only a good read gives it again.
        Files.write(stamp.toPath(), good);
        EpasGuard.beforeRead(dir);
        stops(w(() -> EpasGuard.requireTodaysRead(dir)), "primero LEER");
        System.out.println("ok  una lectura nueva anula la autorización anterior hasta terminar bien");
        Files.copy(new File(a[0]).toPath(), fw.toPath(), StandardCopyOption.REPLACE_EXISTING);
        Files.write(stamp.toPath(), good);
        new File(sd.listFiles()[0].getPath()).delete();
        stops(w(() -> EpasGuard.requireTodaysRead(dir)), "copia de seguridad");
        System.out.println("TODO OK");
    }
}
