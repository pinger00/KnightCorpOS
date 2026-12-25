package ai.flow.common;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The guards around NAP's flasher in PrexPilot (public version). Every check stops with «PARO: …» before anything is
 * sent to the car. Which car, in which order and the rehearsal: EpasCoche, EpasPasos and EpasEnsayo.
 *  - the panda: the one its owner registered in «Conocer mi coche», NAP's firmware, SILENT with controls_allowed 0, at least 12.5 V (read-only transfers);
 *  - writing (patch, restore) only with a read of THIS car's EPAS made TODAY on this phone, kept in two places;
 *  - before a read, any cached image is moved aside, so the script must read the car.
 */
public final class EpasGuard {
    public static final String PANDA_GIT = "282fae70";                         // NAP firmware: the only one tried in a car
    public static final double MIN_VOLTS = 12.5;

    public static final class Stop extends Exception { public Stop(String m) { super("PARO: " + m); } }

    /** Health v18 (59 bytes) fields as panda/python health(): voltage u32 @4, controls_allowed u8 @34, safety_mode u8 @36. */
    public static String checkPanda(String expected, String serial, String version, byte[] versions, byte[] health) throws Stop {
        if (expected == null || !expected.matches("[0-9a-f]{24}")) throw new Stop("no hay ninguna panda registrada");
        if (!expected.equals(serial)) throw new Stop("esta panda no es la registrada (termina en " + (serial == null ? "?" : serial.substring(Math.max(0, serial.length() - 4))) + ")");
        if (version == null || !version.contains(PANDA_GIT)) throw new Stop("el firmware de la panda no es el de NAP (" + PANDA_GIT + "): " + version);
        if (versions == null || versions.length < 3 || (versions[0] & 255) != EpasPanda.HEALTH_PACKET_VERSION
                || (versions[1] & 255) != EpasPanda.CAN_PACKET_VERSION)
            throw new Stop("versiones de paquete de la panda inesperadas");
        if (health == null || health.length < 59) throw new Stop("la panda no dio su estado completo");
        long mv = (health[4] & 255L) | (health[5] & 255L) << 8 | (health[6] & 255L) << 16 | (health[7] & 255L) << 24;
        int controls = health[34] & 255, mode = health[36] & 255;
        double v = mv / 1000.0;
        String s = String.format(Locale.ROOT, "firmware %s, modo %d, controls_allowed %d, %.2f V", version.trim(), mode, controls, v);
        if (mode != 0 || controls != 0) throw new Stop("la panda no está en SILENT con controls_allowed 0 (" + s + ")");
        if (v < MIN_VOLTS) throw new Stop(String.format(Locale.ROOT, "%.2f V < %.1f V (coche encendido o cargador de 12 V)", v, MIN_VOLTS));
        return s;
    }

    /** Volts from a health v18 packet (u32 mV @4), or a Stop if it is short. */
    public static double volts(byte[] health) throws Stop {
        if (health == null || health.length < 59) throw new Stop("la panda no dio su estado completo");
        long mv = (health[4] & 255L) | (health[5] & 255L) << 8 | (health[6] & 255L) << 16 | (health[7] & 255L) << 24;
        return mv / 1000.0;
    }

    /** A final 12 V gate read right before a write (PARCHEAR/RESTAURAR), closer to the point of no return than
     *  checkPanda at the start. Stops if below MIN_VOLTS; nothing has been written when it stops. */
    public static String requireVolts(byte[] health) throws Stop {
        double v = volts(health);
        if (v < MIN_VOLTS) throw new Stop(String.format(Locale.ROOT, "%.2f V < %.1f V justo antes de escribir (coche encendido o cargador de 12 V)", v, MIN_VOLTS));
        return String.format(Locale.ROOT, "%.2f V justo antes de escribir", v);
    }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()); }

    public static String digest(String alg, File f) throws Exception {
        return EpasFlasher.hex(MessageDigest.getInstance(alg).digest(Files.readAllBytes(f.toPath())));
    }

    /** Before --extract-only: the script must read the car, not a cached image; and a new read withdraws the last
     *  authorisation to write, so only a read that ends well (afterRead) gives it again. */
    public static void beforeRead(File fwDir) throws Exception {
        File fw = new File(fwDir, EpasFlasher.FW_NAME);
        if (fw.exists()) Files.move(fw.toPath(), new File(fwDir, EpasFlasher.FW_NAME + ".anterior").toPath(), StandardCopyOption.REPLACE_EXISTING);
        File stamp = new File(fwDir, "extraccion-hoy.txt");
        if (stamp.exists()) Files.move(stamp.toPath(), new File(fwDir, "extraccion-hoy.txt.anterior").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** RESTORE (recovery) does not need a read today: the EPAS may no longer answer one. It needs this car's original,
     *  verified (MD5 of the compatible stock image), from the cache or from any kept copy, never a patched image. */
    public static String requireRestorable(File fwDir, File[] backupDirs) throws Exception {
        File fw = new File(fwDir, EpasFlasher.FW_NAME);
        if (fw.isFile() && EpasFlasher.FW_MD5SUM.equals(digest("MD5", fw))) return "original en caché, MD5 " + EpasFlasher.FW_MD5SUM;
        for (File d : backupDirs) {
            File[] l = d.listFiles((dir, n) -> n.endsWith("-" + EpasFlasher.FW_MD5SUM + ".bin"));
            if (l == null) continue;
            java.util.Arrays.sort(l);
            for (int i = l.length - 1; i >= 0; i--)
                if (EpasFlasher.FW_MD5SUM.equals(digest("MD5", l[i]))) {
                    Files.copy(l[i].toPath(), fw.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return "original recuperado de la copia " + l[i] + ", MD5 " + EpasFlasher.FW_MD5SUM;
                }
        }
        throw new Stop("no hay ninguna copia verificada del original para restaurar");
    }

    /** After a successful read: two verified copies and today's stamp. Returns the copies. */
    public static List<File> afterRead(File fwDir, File[] backupDirs, long startedMs) throws Exception {
        File fw = new File(fwDir, EpasFlasher.FW_NAME);
        if (!fw.isFile() || fw.lastModified() < startedMs - 2000) throw new Stop("el script no dejó una lectura nueva de la EPAS");
        String md5 = digest("MD5", fw), sha = digest("SHA-256", fw);
        String now = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        List<File> copies = new ArrayList<>();
        for (File d : backupDirs) {
            d.mkdirs();
            File dst = new File(d, now + "-" + md5 + ".bin");
            Files.copy(fw.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (!digest("SHA-256", dst).equals(sha)) throw new Stop("la copia " + dst + " no coincide");
            copies.add(dst);
        }
        StringBuilder st = new StringBuilder(today()).append('\n').append(sha).append('\n');
        for (File c : copies) st.append(c.getAbsolutePath()).append('\n');
        Files.write(new File(fwDir, "extraccion-hoy.txt").toPath(), st.toString().getBytes(StandardCharsets.UTF_8));
        return copies;
    }

    /** Before patch or restore: today's read of this car, compatible, and both copies present and identical. */
    public static String requireTodaysRead(File fwDir) throws Exception {
        File stamp = new File(fwDir, "extraccion-hoy.txt");
        if (!stamp.isFile()) throw new Stop("primero LEER hoy (no hay lectura de la EPAS de este coche)");
        List<String> l = Files.readAllLines(stamp.toPath(), StandardCharsets.UTF_8);
        if (l.size() < 2 || !today().equals(l.get(0))) throw new Stop("la lectura de la EPAS no es de hoy; repetir LEER");
        File fw = new File(fwDir, EpasFlasher.FW_NAME);
        if (!fw.isFile() || !EpasFlasher.FW_MD5SUM.equals(digest("MD5", fw)) || !l.get(1).equals(digest("SHA-256", fw)))
            throw new Stop("la copia de la EPAS no es la leída hoy o no es la compatible");
        // Two verified copies at two different files, not empty lines or the same file twice.
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String c : l.subList(2, l.size())) {
            if (c.trim().isEmpty()) continue;
            File f = new File(c);
            if (!f.isFile() || !l.get(1).equals(digest("SHA-256", f))) throw new Stop("falta o no coincide la copia de seguridad " + c);
            seen.add(f.getCanonicalPath());
        }
        if (seen.size() < 2) throw new Stop("hacen falta dos copias de seguridad distintas de la EPAS (hay " + seen.size() + ")");
        return "lectura de hoy, MD5 " + EpasFlasher.FW_MD5SUM + ", " + seen.size() + " copias distintas";
    }
}
