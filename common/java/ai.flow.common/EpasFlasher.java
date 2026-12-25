package ai.flow.common;

import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/**
 * NAP's scripts/nap/flash_epas.py (e99f4dc, SHA256 5f3517c7…) in Java, function for function. Same steps, same UDS
 * requests, same checks; the USB transfers it makes are checked against NAP's Python transfer by transfer, against a
 * simulated EPAS (evals/epas/run.sh).
 *
 * It TRANSMITS to the car (UDS to the EPAS at 0x730) and can write its firmware. Only through PrexPilot's EPAS screen,
 * with the same guards as the Termux version (EpasGuard).
 * */
public final class EpasFlasher {
    public static final String FW_MD5SUM = "9e51ddd80606fbdaaf604c73c8dde0d1";
    public static final long FW_START_ADDR = 0x7000, FW_END_ADDR = 0x45FFF;
    public static final int FW_SIZE = (int) (FW_END_ADDR - FW_START_ADDR + 1);
    static final long BOOTLOADER_ADDR = 0x3ff7000;
    static final long DEFAULT_CAN_ADDR = 0x730;
    static final int DEFAULT_CAN_BUS = 0;
    public static final String BOOTLOADER_MD5SUM = "09cdd03705692725290942f4065c2706";
    static final int BOOTLOADER_SIZE = 15550;
    public static final String FW_NAME = "epas-firmware-0x7000-0x45fff.bin";

    public enum Mode { EXTRACT_ONLY, PATCH, RESTORE }

    /** Sleeps the script makes (2 s for pandad, 0.1 s after flushing); replaceable in tests. */
    public interface Sleeper { void sleep(double s) throws InterruptedException; }
    public Sleeper sleeper = s -> Thread.sleep((long) (s * 1000));

    private final Consumer<String> out;
    private final File firmwareDir, bootloader;

    /** firmwareDir holds the cached image (fw_fn) and the modified one; bootloader is NAP's binary. */
    public EpasFlasher(File firmwareDir, File bootloader, Consumer<String> out) {
        this.firmwareDir = firmwareDir; this.bootloader = bootloader; this.out = out;
    }

    void p(String m) { out.accept(m); }

    void progressBar(int current, int total, String prefix) {
        double pct = total > 0 ? (double) current / total : 0;
        int filled = (int) (40 * pct);
        char[] bar = new char[40];
        Arrays.fill(bar, 0, filled, '#'); Arrays.fill(bar, filled, 40, '-');
        p(String.format(java.util.Locale.ROOT, "  %s[%s] %.1f%%", prefix, new String(bar), pct * 100));
    }

    public static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }

    public static String md5(byte[] b) throws Exception { return hex(MessageDigest.getInstance("MD5").digest(b)); }

    // ---------------- get_security_access_key ----------------
    public static byte[] securityAccessKey(byte[] seed) {
        long key = 0xc541a9L;
        byte[] s4 = Arrays.copyOf(seed, Math.max(4, seed.length));
        long mask = ((s4[0] & 255L) | (s4[1] & 255L) << 8 | (s4[2] & 255L) << 16 | (s4[3] & 255L) << 24) | 0x20000000L;
        for (int i = 0; i < 32; i++) {
            long msb = key & 1 ^ mask & 1;
            mask >>= 1; key >>= 1;
            if (msb != 0) key = (key | msb << 0x17) ^ 0x109028;
        }
        mask = 0x55f222f9L;
        for (int i = 0; i < 32; i++) {
            long msb = key & 1 ^ mask & 1;
            mask >>= 1; key >>= 1;
            if (msb != 0) key = (key | msb << 0x17) ^ 0x109028;
        }
        return new byte[]{(byte) ((key & 0xff0) >> 4), (byte) ((key & 0xf000) >> 8 | (key & 0xf00000) >> 20),
                (byte) ((key & 0xf0000) >> 16 | (key & 0xf) << 4)};
    }

    // ---------------- wait_for_ecu ----------------
    void waitForEcu(EpasUds uds) throws Exception {
        p("  Waiting for ECU .");
        double prev = uds.timeout;
        uds.timeout = 0.1;
        for (int i = 0; i < 10; i++) {
            try {
                uds.testerPresent();
                uds.timeout = prev;
                return;
            } catch (EpasUds.MessageTimeoutError e) {
                p(".");
            }
        }
        uds.timeout = prev;
        throw new Exception("ECU did not respond after reboot!");
    }

    void unlock(EpasUds uds) throws Exception {
        p("Requesting security access seed...");
        byte[] seed = uds.securityAccess(0x01, new byte[0]);
        p("  Seed: 0x" + hex(seed));
        p("Sending security access key...");
        byte[] key = securityAccessKey(seed);
        p("  Key: 0x" + hex(key));
        uds.securityAccess(0x02, key);
    }

    // ---------------- extract_firmware ----------------
    byte[] extractFirmware(EpasUds uds, long start, long end) throws Exception {
        p("Starting extended diagnostic session...");
        uds.diagnosticSessionControl(0x03);
        unlock(uds);
        p("Extracting firmware...");
        int total = (int) (end - start + 1), chunk = 128;
        int totalChunks = (total + chunk - 1) / chunk, reportEvery = Math.max(1, totalChunks / 20), done = 0;
        java.io.ByteArrayOutputStream fw = new java.io.ByteArrayOutputStream(total);
        for (long addr = start; addr <= end; addr += chunk) {
            byte[] dat = uds.readMemoryByAddress(addr, chunk);
            if (dat.length != chunk) throw new Exception("Expected " + chunk + " bytes but got " + dat.length + " at addr 0x" + Long.toHexString(addr));
            fw.write(dat);
            done++;
            if (done % reportEvery == 0 || done == totalChunks) progressBar(done, totalChunks, "Extract: ");
        }
        p("  Extracted " + fw.size() + " bytes");
        return fw.toByteArray();
    }

    static long le32(byte[] b, int i) { return (b[i] & 255L) | (b[i + 1] & 255L) << 8 | (b[i + 2] & 255L) << 16 | (b[i + 3] & 255L) << 24; }

    // ---------------- update_checksums ----------------
    byte[] updateChecksums(byte[] fw, long offset, boolean restore) throws Exception {
        fw = fw.clone();
        for (long addr : new long[]{0x79c0, 0x79d0}) {
            int idx = (int) (addr - offset);
            if (idx < 0) throw new Exception("Checksum address is before firmware start");
            long start = le32(fw, idx), end = le32(fw, idx + 4);
            if (start < offset || end < start) throw new Exception("Invalid checksum range");
            if (end - offset >= fw.length) throw new Exception("Checksum end addr is outside firmware range");
            CRC32 c = new CRC32();
            c.update(fw, (int) (start - offset), (int) (end - start + 1));
            long crc = c.getValue();
            byte[] ck = {(byte) crc, (byte) (crc >> 8), (byte) (crc >> 16), (byte) (crc >> 24)};
            if (!restore) {
                boolean changed = !Arrays.equals(ck, Arrays.copyOfRange(fw, idx + 8, idx + 12));
                p(String.format("  0x%x-0x%x: CRC32=0x%x (%s)", start, end, crc, changed ? "CHANGED" : "unchanged"));
            }
            System.arraycopy(ck, 0, fw, idx + 8, 4);
        }
        return fw;
    }

    // ---------------- patch_firmware ----------------
    static final long[] MOD_ADDR = {0x031750, 0x031892, 0x031974};
    static final byte[][] MOD_OLD = {{(byte) 0x80, (byte) 0xff, 0x74, 0x2b}, {(byte) 0x80, (byte) 0xff, 0x32, 0x2a}, {(byte) 0x80, (byte) 0xff, 0x50, 0x29}};
    static final byte[] MOD_NEW = {0x20, 0x56, 0x01, 0x00};

    byte[] patchFirmware(byte[] fw, long offset, boolean restore) throws Exception {
        fw = fw.clone();
        for (int k = 0; k < MOD_ADDR.length; k++) {
            int idx = (int) (MOD_ADDR[k] - offset);
            if (idx < 0) throw new Exception("Patch address is before firmware start");
            byte[] oldVal = MOD_OLD[k], newVal = MOD_NEW;
            byte[] cur = Arrays.copyOfRange(fw, idx, idx + oldVal.length);
            if (restore) {
                if (!Arrays.equals(cur, newVal)) continue;
                byte[] t = oldVal; oldVal = newVal; newVal = t;
            } else {
                p(String.format("  0x%x: 0x%s -> 0x%s", MOD_ADDR[k], hex(cur), hex(newVal)));
                if (oldVal.length != newVal.length) throw new Exception("Patch size mismatch");
                if (!Arrays.equals(cur, oldVal)) throw new Exception(String.format("Unexpected firmware content at 0x%x: 0x%s != 0x%s", MOD_ADDR[k], hex(cur), hex(oldVal)));
            }
            System.arraycopy(newVal, 0, fw, idx, newVal.length);
        }
        return fw;
    }

    // ---------------- flash_bootloader ----------------
    void flashBootloader(EpasUds uds, byte[] fw, long start) throws Exception {
        int len = fw.length;
        String m = md5(fw);
        p("  Size: " + len + " bytes"); p("  MD5:  " + m);
        if (len != BOOTLOADER_SIZE || !m.equals(BOOTLOADER_MD5SUM)) throw new Exception("Bootloader integrity check failed!");
        p("Starting programming session...");
        uds.diagnosticSessionControl(0x02);
        waitForEcu(uds);
        unlock(uds);
        p("Requesting download...");
        long block = uds.requestDownload(start, len);
        p("Transferring bootloader...");
        p("  Block size: " + block);
        int chunk = (int) (block - 2);
        if (chunk <= 0) throw new Exception("Invalid block size " + block + " returned by ECU");
        int cnt = 0, totalChunks = (len + chunk - 1) / chunk, reportEvery = Math.max(1, totalChunks / 10);
        for (int i = 0; i < len; i += chunk) {
            cnt++;
            uds.transferData(cnt & 0xFF, Arrays.copyOfRange(fw, i, Math.min(len, i + chunk)));
            if (cnt % reportEvery == 0 || i + chunk >= len) progressBar(cnt, totalChunks, "Bootloader: ");
        }
        p("Requesting transfer exit...");
        uds.requestTransferExit();
        p("Entering bootloader...");
        uds.routineControl(0x01, 0x0301, EpasUds.be(start, 4));
        p("  Bootloader flashed successfully");
    }

    // ---------------- flash_firmware ----------------
    void flashFirmware(EpasUds uds, byte[] fw, long start, long end) throws Exception {
        int len = (int) (end - start + 1);
        if (len != fw.length) throw new Exception("Firmware size mismatch");
        p("Erasing memory...");
        uds.routineControl(0x01, 0xFF00, EpasUds.IsoTp.cat(EpasUds.be(start, 4), EpasUds.be(len, 4)));
        p("Requesting download...");
        long block = uds.requestDownload(start, len);
        p("Transferring firmware...");
        p("  Block size: " + block);
        int chunk = (int) (block - 2);
        if (chunk <= 0) throw new Exception("Invalid block size " + block + " returned by ECU");
        int cnt = 0, totalChunks = (len + chunk - 1) / chunk, reportEvery = Math.max(1, totalChunks / 20);
        for (int i = 0; i < len; i += chunk) {
            cnt++;
            uds.transferData(cnt & 0xFF, Arrays.copyOfRange(fw, i, Math.min(len, i + chunk)));
            if (cnt % reportEvery == 0 || i + chunk >= len) progressBar(cnt, totalChunks, "Firmware: ");
        }
        p("Requesting transfer exit...");
        uds.requestTransferExit();
        p("Resetting ECU...");
        waitForEcu(uds);
        try { uds.ecuReset(0x01 | 0x80); } catch (EpasUds.MessageTimeoutError e) { /* suppress-response bit: expected */ }
        waitForEcu(uds);
        p("Starting extended diagnostic session...");
        uds.diagnosticSessionControl(0x03);
        unlock(uds);
        p("Checking dependencies...");
        uds.routineControl(0x01, 0xDC03, new byte[0]);
        p("  Firmware flashed successfully!");
    }

    // ---------------- verify_write (read-back) ----------------
    /** Addresses the patch changed: the 3 patch sites (MOD_NEW) and the 2 checksum words (written at addr+8). */
    static final long[] VERIFY_ADDR = {MOD_ADDR[0], MOD_ADDR[1], MOD_ADDR[2], 0x79c0 + 8, 0x79d0 + 8};

    /** After STEP 5, read back exactly the bytes we just changed and confirm the EPAS now holds them. Reuses the
     *  session STEP 5 left open (extended diagnostic, unlocked): no new session/unlock. NAP does not do this; it is
     *  an added safety check. Five single-frame reads of 4 bytes.
     *  It NEVER throws and NEVER triggers a write: returns true only when every byte matches; on a mismatch, or when
     *  the EPAS does not answer the read, it records verifyWarning and returns false, and run() stops and asks for a
     *  human instead of ordering a re-flash on ambiguous evidence. */
    boolean verifyWrite(EpasUds uds, byte[] fw) {
        p("Reading back the patched bytes...");
        try {
            for (long addr : VERIFY_ADDR) {
                int idx = (int) (addr - FW_START_ADDR);
                byte[] want = Arrays.copyOfRange(fw, idx, idx + 4);
                byte[] got = uds.readMemoryByAddress(addr, 4);
                if (!Arrays.equals(got, want)) {
                    verifyWarning = String.format("el read-back NO cuadra en 0x%x: la EPAS tiene 0x%s, se escribió 0x%s", addr, hex(got), hex(want));
                    p("  " + verifyWarning);
                    return false;
                }
                p(String.format("  0x%x: 0x%s OK", addr, hex(want)));
            }
        } catch (Throwable e) {
            verifyWarning = "no he podido releer para verificar (" + e + ")";
            p("  " + verifyWarning);
            return false;
        }
        p("  Read-back OK: la EPAS tiene los bytes escritos");
        return true;
    }

    // ---------------- main ----------------
    /** The panda part of main(), after the risk acknowledgement (EpasGuard decides that). Returns the script's code. */
    /** Code when the operation ended but the panda could not be confirmed back in SILENT. */
    public static final int FINAL_STATE_UNCONFIRMED = 2;
    /** Code when STEP 5 finished and the EPAS accepted the firmware (dependency check OK), but STEP 6's read-back could
     *  not confirm it (bytes differ, or the EPAS did not answer the read). This NEVER orders a write by itself — it
     *  stops and asks for a human. Not to be confused with a mid-write failure (1). */
    public static final int WRITE_UNVERIFIED = 3;

    /** One outcome, one instruction: 0 = done and the panda confirmed in SILENT; 1 = the operation failed
     *  (panda's state reported apart); 2 = the operation finished but SILENT could not be confirmed. */
    public int run(EpasPanda.Usb usb, Mode mode) {
        successText = null;
        verifyWarning = null;
        epasWriteStarted = false;
        int rc = runSteps(usb, mode);
        boolean silent = false;
        String why = "no hubo conexión con la panda";
        if (lastPanda != null) {
            try {
                lastPanda.setSafetyMode(EpasPanda.SAFETY_SILENT);
                silent = lastPanda.confirmSilent();
                if (!silent) why = "la panda no confirma SILENT";
            } catch (Throwable e) { why = String.valueOf(e); }
            lastPanda = null;
        }
        if (rc == 0 && silent) {
            p(successText);
            p("\nPanda de vuelta en SILENT (comprobado).");
            return 0;
        }
        if (rc == 0) {
            p("\nLA OPERACIÓN TERMINÓ, PERO LA PANDA NO CONFIRMA SILENT (" + why + ").");
            p("Desenchufa la panda del teléfono y avisa antes de nada más.");
            return FINAL_STATE_UNCONFIRMED;
        }
        if (rc == WRITE_UNVERIFIED) {
            // The write finished and the EPAS accepted it (STEP 5's dependency check passed), but the read-back
            // could not confirm it. Do NOT order another write: a re-flash on ambiguous evidence is itself what
            // could brick the unit. Stop, keep everything as it is, hand it to a human.
            p("\nLA ESCRITURA TERMINÓ Y LA EPAS ACEPTÓ EL FIRMWARE (dependencias OK), PERO NO LO HE PODIDO CONFIRMAR RELEYENDO:");
            p("  " + verifyWarning);
            p("NO reinicies el coche ni desconectes nada. Párate aquí y pide ayuda a alguien que conozca la EPAS antes de escribir nada más.");
            p("Tienes la copia de hoy por si decidís RESTAURAR, pero no a ciegas.");
            p(silent ? "Panda de vuelta en SILENT (comprobado)." : "Además la panda no confirma SILENT (" + why + ").");
            return WRITE_UNVERIFIED;
        }
        p("\nFALLÓ LA OPERACIÓN" + (silent ? " (panda de vuelta en SILENT, comprobado)." : " y la panda no confirma SILENT (" + why + ")."));
        // Distinguir el fallo ANTES de escribir (EPAS intacta) del fallo con la escritura ya empezada.
        if (mode == Mode.EXTRACT_ONLY || !epasWriteStarted)
            p("No se escribió nada en la EPAS: está intacta. Puedes repetir " + (mode == Mode.EXTRACT_ONLY ? "LEER" : "la operación") + ".");
        else
            p("La EPAS quedó A MEDIAS (la escritura ya había empezado). NO apagues el coche ni desconectes nada. Recuperación: RESTAURAR con la copia de hoy.");
        return rc;
    }

    private String successText;

    private EpasPanda lastPanda;

    /** True once a write to the EPAS may have begun (from STEP 4 on): a failure after this needs RESTAURAR, before it
     *  the EPAS is untouched. Reset at the start of every run(). */
    private boolean epasWriteStarted;

    /** Set by verifyWrite (STEP 6) when the read-back could not confirm the write; read by run() for WRITE_UNVERIFIED. */
    private String verifyWarning;

    int runSteps(EpasPanda.Usb usb, Mode mode) {
        p("EPAS FIRMWARE FLASHER (NAP flash_epas.py, Java)");
        File fwFn = new File(firmwareDir, FW_NAME);
        if (mode != Mode.EXTRACT_ONLY && !bootloader.exists()) { p("\nERROR: Bootloader not found at: " + bootloader); return 1; }
        EpasPanda panda = null;
        try {
            p("\nWaiting for pandad to release Panda USB...");
            sleeper.sleep(2);
            p("Connecting to Panda...");
            panda = new EpasPanda(usb);
            panda.init();
            for (String w : panda.warnings) p(w);
            p("  Connected");
            panda.setSafetyMode(EpasPanda.SAFETY_ELM327);
            p("  Safety mode: ELM327 (UDS)");
            p("  Flushing CAN buffers...");
            panda.canClear(0xFFFF);
            sleeper.sleep(0.1);
            panda.canRecv();
            EpasUds uds = new EpasUds(panda, DEFAULT_CAN_ADDR, DEFAULT_CAN_BUS, 1);
            p(String.format("  UDS client: addr=0x%03X, bus=%d", DEFAULT_CAN_ADDR, DEFAULT_CAN_BUS));

            p("\nSTEP 1: Extract Firmware");
            byte[] fw;
            if (mode == Mode.EXTRACT_ONLY) {
                fw = extract(uds, fwFn);
            } else if (mode == Mode.RESTORE) {
                // Recovery must NEVER read from the EPAS (it may be half-written/corrupt). It requires a saved
                // original; STEP 2 then rejects it if its MD5 is not the compatible stock image. No re-extract.
                if (!fwFn.exists()) { p("\nERROR: no hay copia del original para restaurar; en RESTAURAR no se lee de la EPAS."); return 1; }
                p("  Loading saved original: " + fwFn);
                fw = Files.readAllBytes(fwFn.toPath());
            } else {   // PATCH: NAP's behaviour (EpasGuard.requireTodaysRead already ensures today's valid read exists)
                if (!fwFn.exists()) {
                    fw = extract(uds, fwFn);
                } else {
                    p("  Loading cached firmware: " + fwFn);
                    fw = Files.readAllBytes(fwFn.toPath());
                    String m = md5(fw);
                    if (!m.equals(FW_MD5SUM) || fw.length != FW_SIZE) {
                        p("  Cached firmware invalid (md5=" + m + "), re-extracting...");
                        fw = extract(uds, fwFn);
                    }
                }
            }
            p("\nSTEP 2: Verify Firmware");
            String m = md5(fw);
            p("  Size: " + fw.length + " bytes (expected " + FW_SIZE + ")");
            p("  MD5:  " + m);
            if (fw.length != FW_SIZE) { p("\nERROR: Firmware size mismatch!"); return 1; }
            if (!m.equals(FW_MD5SUM)) { p("\nERROR: Firmware checksum mismatch!"); p("  Expected: " + FW_MD5SUM); p("  Got:      " + m); return 1; }
            p("  Firmware verified OK");
            if (mode == Mode.EXTRACT_ONLY) { successText = "\nEXTRACT COMPLETE\nBackup saved to: " + fwFn; return 0; }

            p("\nSTEP 3: Prepare Firmware Payload");
            if (mode == Mode.RESTORE) p("Restore mode enabled: flashing stock firmware image.");
            else {
                p("Applying patches...");
                fw = patchFirmware(fw, FW_START_ADDR, false);
                p("Updating checksums...");
                fw = updateChecksums(fw, FW_START_ADDR, false);
                File mod = new File(firmwareDir, FW_MD5SUM + ".modified.bin");
                p("  Saving modified firmware: " + mod);
                Files.write(mod.toPath(), fw);
            }
            p("\nSTEP 4: Flash Bootloader");
            if (mode == Mode.RESTORE) epasWriteStarted = true;   // It may come half-written from an earlier try: never "intact".
            p("Reading bootloader...");
            byte[] boot = Files.readAllBytes(bootloader.toPath());   // Local file: nothing has been sent to the EPAS yet.
            if (boot.length != BOOTLOADER_SIZE || !md5(boot).equals(BOOTLOADER_MD5SUM)) throw new Exception("Bootloader integrity check failed!");
            epasWriteStarted = true;   // From here a write may have reached the EPAS (point of no return).
            flashBootloader(uds, boot, BOOTLOADER_ADDR);
            p("\nSTEP 5: Flash Firmware");
            flashFirmware(uds, fw, FW_START_ADDR, FW_END_ADDR);
            p("\nSTEP 6: Verify written bytes (read-back)");
            if (!verifyWrite(uds, fw)) return WRITE_UNVERIFIED;
            // Announced by run() only once the panda is confirmed back in SILENT.
            successText = "\nEPAS FLASH COMPLETE!\n" + (mode == Mode.RESTORE ? "The stock EPAS firmware image has been restored."
                    : "The EPAS firmware has been patched for openpilot steering control.") + "\nPlease restart the vehicle to apply changes.";
            return 0;
        } catch (Throwable e) {
            p("\nERROR: " + e);
            return 1;
        } finally {
            lastPanda = panda;   // run() returns it to SILENT and confirms; a failure there is reported, not hidden
        }
    }

    byte[] extract(EpasUds uds, File fwFn) throws Exception {
        byte[] fw = extractFirmware(uds, FW_START_ADDR, FW_END_ADDR);
        fw = patchFirmware(fw, FW_START_ADDR, true);
        fw = updateChecksums(fw, FW_START_ADDR, true);
        p("  Saving backup: " + fwFn);
        fwFn.getParentFile().mkdirs();
        Files.write(fwFn.toPath(), fw);
        return fw;
    }
}
