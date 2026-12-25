import ai.flow.common.EpasFlasher;
import ai.flow.common.EpasPanda;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.List;

/** EpasFlasher (Java) against NAP's flash_epas.py (Python) transfer by transfer: the reference transcript was
 *  recorded with the real script and a simulated EPAS (parche-movil/referencia/grabar_referencia.py). Every control
 *  transfer and every bulk write must be the same, in the same order; the EPAS's answers are replayed. */
public final class EpasReplayTest {
    static class Replay implements EpasPanda.Usb {
        final ArrayDeque<String> lines; final StringBuilder rx = new StringBuilder(); byte[] rxBuf = new byte[0];
        int writes;
        Replay(List<String> l) { lines = new ArrayDeque<>(l); }
        static String hx(byte[] b) { return b.length == 0 ? "-" : EpasFlasher.hex(b); }
        static byte[] unhex(String s) { if (s.equals("-")) return new byte[0]; byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
        String next(String got) {
            String exp = lines.poll();
            if (!got.equals(exp)) throw new AssertionError("transferencia " + writes + " distinta:\n  NAP:  " + exp + "\n  Java: " + got);
            writes++;
            while (!lines.isEmpty() && lines.peek().startsWith("Q ")) {
                byte[] q = unhex(lines.poll().substring(2));
                byte[] n = java.util.Arrays.copyOf(rxBuf, rxBuf.length + q.length);
                System.arraycopy(q, 0, n, rxBuf.length, q.length);
                rxBuf = n;
            }
            return exp;
        }
        public void controlWrite(int req, int val, int idx, byte[] data) { next(String.format("W c %x %x %x %s", req, val, idx, hx(data))); }
        int confirmReads; byte confirmMode;
        public byte[] controlRead(int req, int val, int idx, int len) {
            // After NAP's last transfer (SILENT), Java reads health once to confirm SILENT: not part of NAP's script.
            if (lines.isEmpty() && req == 0xd2) { confirmReads++; byte[] h = new byte[59]; h[36] = confirmMode; return h; }
            String head = String.format("R c %x %x %x %x ", req, val, idx, len);
            String exp = lines.peek();
            if (exp == null || !exp.startsWith(head)) throw new AssertionError("lectura distinta:\n  NAP:  " + exp + "\n  Java: " + head);
            return unhex(next(exp).substring(head.length()));
        }
        public int bulkWrite(int ep, byte[] data, int timeoutMs) { next(String.format("W b %x %s", ep, hx(data))); return data.length; }
        // -Dfrag.seed=N: deliver what the EPAS sent in random pieces (cut mid-frame), with empty reads and transfer
        // errors in between. NAP's Python got it whole; the writes must still be identical.
        final java.util.Random frag = Long.getLong("frag.seed") == null ? null : new java.util.Random(Long.getLong("frag.seed"));
        public byte[] bulkRead(int ep, int len, int timeoutMs) {
            if (frag != null) {
                int k = frag.nextInt(10);
                if (k == 0) return null;                       // transfer error / timeout
                if (k == 1 || rxBuf.length == 0) return new byte[0];
                int n = Math.min(Math.min(len, rxBuf.length), 1 + frag.nextInt(40));
                byte[] r = java.util.Arrays.copyOf(rxBuf, n);
                rxBuf = java.util.Arrays.copyOfRange(rxBuf, n, rxBuf.length);
                return r;
            }
            int n = Math.min(len, rxBuf.length);
            byte[] r = java.util.Arrays.copyOf(rxBuf, n);
            rxBuf = java.util.Arrays.copyOfRange(rxBuf, n, rxBuf.length);
            return r;
        }
    }

    /** Cuenta los mensajes CAN fuera del grabador; con corta > 0, el cable falla en ese y ya no vuelve. */
    static class Solo extends Replay {
        final int[] can; final int corta; boolean llega;
        Solo(List<String> l, int[] can, int corta) { super(l.subList(0, l.size() - 1)); this.can = can; this.corta = corta; }
        @Override public void controlWrite(int req, int val, int idx, byte[] data) {
            if (corta > 0 && can[0] >= corta) throw new IllegalStateException("cable");
            if (!lines.isEmpty() && lines.peek().startsWith("W c")) super.controlWrite(req, val, idx, data);
        }
        @Override public int bulkWrite(int ep, byte[] data, int timeoutMs) {
            can[0]++;
            if (corta > 0 && can[0] >= corta) { if (llega && can[0] == corta) super.bulkWrite(ep, data, timeoutMs); throw new IllegalStateException("cable"); }
            return super.bulkWrite(ep, data, timeoutMs);
        }
    }
    static String corre(File stock, File cargador, Replay r, String mode, int codigo) throws Exception {
        File dir = Files.createTempDirectory("epas-java-").toFile(); StringBuilder log = new StringBuilder();
        Files.copy(stock.toPath(), new File(dir, EpasFlasher.FW_NAME).toPath());
        EpasFlasher f = new EpasFlasher(dir, cargador, s -> log.append(s).append('\n')); f.sleeper = s -> { };
        int got = f.run(r, mode.equals("parchear") ? EpasFlasher.Mode.PATCH : EpasFlasher.Mode.RESTORE);
        if (got != codigo) throw new AssertionError(mode + ": código " + got + "\n" + log);
        return log.toString();
    }

    public static void main(String[] a) throws Exception {
        String ref = a[0], nap = a[1];
        File bl = new File(nap, "scripts/nap/firmware/epas-bootloader-0x3ff7000-0x3ffacbd.bin");
        File stock = new File(nap, "../../deps/nap-openpilot/scripts/nap/firmware/" + EpasFlasher.FW_NAME);
        for (String mode : new String[]{"leer", "parchear", "restaurar"}) {
            List<String> l = Files.readAllLines(Paths.get(ref, mode + ".txt"));
            int rc = Integer.parseInt(l.remove(l.size() - 1).substring(2));
            // On a successful write the Java flasher adds STEP 6 (read-back of the patched bytes), which NAP has not.
            // Splice that reference in before the final SILENT so the replay still matches transfer by transfer.
            // releer.txt = reads of the patched image; releer-stock.txt = reads of the stock image (RESTORE).
            if (rc == 0 && !mode.equals("leer")) {
                File rb = new File(ref, mode.equals("parchear") ? "releer.txt" : "releer-stock.txt");
                if (rb.exists()) {
                    String silent = l.remove(l.size() - 1);   // the final SILENT "W c dc 0 0 -"
                    l.addAll(Files.readAllLines(rb.toPath()));
                    l.add(silent);
                }
            }
            File dir = Files.createTempDirectory("epas-java-").toFile();
            if (!mode.equals("leer")) Files.copy(stock.toPath(), new File(dir, EpasFlasher.FW_NAME).toPath(), StandardCopyOption.REPLACE_EXISTING);
            StringBuilder log = new StringBuilder();
            EpasFlasher f = new EpasFlasher(dir, bl, s -> log.append(s).append('\n'));
            f.sleeper = s -> { };
            Replay r = new Replay(l);
            int got = f.run(r, mode.equals("leer") ? EpasFlasher.Mode.EXTRACT_ONLY : mode.equals("parchear") ? EpasFlasher.Mode.PATCH : EpasFlasher.Mode.RESTORE);
            if (got != rc) throw new AssertionError(mode + ": código " + got + " (NAP " + rc + ")\n" + log.substring(Math.max(0, log.length() - 1500)));
            if (r.confirmReads != 1) throw new AssertionError(mode + ": confirmación de SILENT " + r.confirmReads);
            if (!r.lines.isEmpty()) throw new AssertionError(mode + ": faltan " + r.lines.size() + " transferencias de NAP, la primera: " + r.lines.peek());
            String extra = "";
            File fwc = new File(dir, EpasFlasher.FW_NAME), modc = new File(dir, EpasFlasher.FW_MD5SUM + ".modified.bin");
            if (mode.equals("leer") && fwc.exists()) extra = ", copia leída MD5 " + EpasFlasher.md5(Files.readAllBytes(new File(dir, EpasFlasher.FW_NAME).toPath()));
            if (mode.equals("parchear") && modc.exists()) extra = ", imagen parcheada MD5 " + EpasFlasher.md5(Files.readAllBytes(new File(dir, EpasFlasher.FW_MD5SUM + ".modified.bin").toPath()));
            System.out.printf("%s: %d transferencias idénticas a NAP, código %d%s%n", mode, r.writes, got, extra);
        }
        // (EpasCleanupAudit): if the panda does not confirm SILENT at the end, the result is not 0.
        List<String> l = Files.readAllLines(Paths.get(ref, "leer.txt"));
        int napRc = Integer.parseInt(l.remove(l.size() - 1).substring(2));
        if (napRc == 0) {
            Replay r = new Replay(l); r.confirmMode = 3;
            EpasFlasher f = new EpasFlasher(Files.createTempDirectory("epas-java-").toFile(), bl, s -> { });
            f.sleeper = s -> { };
            int got = f.run(r, EpasFlasher.Mode.EXTRACT_ONLY);
            if (got != EpasFlasher.FINAL_STATE_UNCONFIRMED) throw new AssertionError("panda sin SILENT al final: código " + got);
            System.out.println("ok  panda sin SILENT al final: código " + got + " (estado sin confirmar), no 0");
        }
        // Sin un cargador bueno (alterado, cortado, ilegible o ausente) no sale ni un mensaje CAN, ni al parchear ni al restaurar, y
        // el aviso dice solo lo que se sabe: que este intento no ha escrito nada. Los envíos se cuentan fuera del grabador.
        File dir0 = Files.createTempDirectory("epas-java-").toFile(); byte[] bb = Files.readAllBytes(bl.toPath());
        File corto = new File(dir0, "cortado.bin"), alterado = new File(dir0, "alterado.bin"), ilegible = new File(dir0, "ilegible.bin");
        Files.write(corto.toPath(), java.util.Arrays.copyOf(bb, 900)); bb[100] ^= 1; Files.write(alterado.toPath(), bb); ilegible.mkdir();
        for (File malo : new File[]{alterado, corto, ilegible, new File(dir0, "ausente.bin")})
            for (String mode : new String[]{"parchear", "restaurar"}) {
                int[] can = {0}; Solo r = new Solo(Files.readAllLines(Paths.get(ref, mode + ".txt")), can, -1);
                String log = corre(stock, malo, r, mode, 1);
                if (can[0] != 0) throw new AssertionError(mode + " con cargador " + malo.getName() + ": " + can[0] + " envíos CAN");
                if (!log.contains("no se ha escrito nada") || log.contains("A MEDIAS") || log.contains("intacta")) throw new AssertionError(mode + " con cargador " + malo.getName() + ":\n" + log);
            }
        System.out.println("ok  cargador alterado, cortado, ilegible o ausente: ni un mensaje CAN, al parchear y al restaurar");
        // El primer mensaje CAN es la frontera: si se intenta, aunque no se sepa si llegó, la EPAS se da por escrita.
        for (String mode : new String[]{"parchear", "restaurar"})
            for (boolean llega : new boolean[]{false, true}) {
                int[] can = {0}; Solo r = new Solo(Files.readAllLines(Paths.get(ref, mode + ".txt")), can, 1); r.llega = llega;
                String log = corre(stock, bl, r, mode, 1);
                if (can[0] < 1 || !log.contains("A MEDIAS") || log.contains("no se ha escrito nada")) throw new AssertionError(mode + ": corte en el primer mensaje CAN:\n" + log);
            }
        System.out.println("ok  corte en el primer mensaje CAN, entregado o no: se da por escrita");
        // STEP 6 must catch a byte that did not land. releer-malo.txt has the first patched word wrong, so
        // the read-back aborts on the first of the five reads → código 1 and "A MEDIAS" (RESTAURAR).
        File rbMalo = new File(ref, "releer-malo.txt");
        if (rbMalo.exists()) {
            List<String> lp = Files.readAllLines(Paths.get(ref, "parchear.txt"));
            lp.remove(lp.size() - 1);                         // E
            String silent = lp.remove(lp.size() - 1);         // SILENT
            lp.addAll(Files.readAllLines(rbMalo.toPath()).subList(0, 2));   // only the first read happens before abort
            lp.add(silent);
            File dir = Files.createTempDirectory("epas-java-").toFile();
            Files.copy(stock.toPath(), new File(dir, EpasFlasher.FW_NAME).toPath(), StandardCopyOption.REPLACE_EXISTING);
            StringBuilder log = new StringBuilder();
            EpasFlasher f = new EpasFlasher(dir, bl, s -> log.append(s).append('\n'));
            f.sleeper = s -> { };
            Replay r = new Replay(lp);
            int got = f.run(r, EpasFlasher.Mode.PATCH);
            if (got != EpasFlasher.WRITE_UNVERIFIED) throw new AssertionError("read-back malo: código " + got + " (esperaba " + EpasFlasher.WRITE_UNVERIFIED + ")\n" + log.substring(Math.max(0, log.length() - 1200)));
            String txt = log.toString();
            if (!txt.contains("NO cuadra")) throw new AssertionError("read-back malo: no dijo que el read-back no cuadra");
            if (txt.contains("A MEDIAS")) throw new AssertionError("read-back malo: NO debe ordenar RESTAURAR a ciegas (dijo «A MEDIAS»)");
            if (!txt.contains("pide ayuda")) throw new AssertionError("read-back malo: no manda parar y pedir ayuda");
            if (!r.lines.isEmpty()) throw new AssertionError("read-back malo: quedan " + r.lines.size() + " transferencias");
            System.out.println("ok  read-back detecta un byte distinto: código " + got + " (para y manda pedir ayuda, sin auto-RESTAURAR)");
        }
        System.out.println("TODO OK");
    }
}
