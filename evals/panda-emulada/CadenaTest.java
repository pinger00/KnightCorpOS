package ai.flow.common;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import ai.flow.common.nap.NapArming;

/** El grabador de la dirección, tal cual, a través de una Red Panda emulada que ejecuta su programa de verdad (con su filtro de
 *  seguridad y sus tres CAN), hasta la dirección simulada de EpasEnsayo. Con tráfico de coche por medio.
 *  Uso: CadenaTest <panda.py> <arranque.bin> <lectura original> <cargador> <carpeta vacía> */
public class CadenaTest {
    static BufferedReader in; static Writer out; static long ordenes, tramas; static final Random azar = new Random(11);
    static String di(String s) throws IOException { ordenes++; out.write(s + "\n"); out.flush(); String r = in.readLine(); if (r == null || r.startsWith("PARADA") || r.startsWith("no entiendo")) throw new AssertionError(s.split(" ")[0] + " → " + r); return r; }
    static byte[] deHex(String h) { byte[] b = new byte[h.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16); return b; }
    static void vale(boolean b, String q) { if (!b) throw new AssertionError(q); System.out.println("  bien: " + q); }

    static class Cable implements EpasPanda.Usb {
        final EpasEnsayo.Simulada epas; boolean cortado; final boolean trafico; Set<String> vistas = new TreeSet<>(); boolean duda; int tocadas; final byte[][] modos = {null};
        Cable(EpasEnsayo.Simulada e, boolean t) { epas = e; trafico = t; }
        String va(String s) throws Exception { if (cortado) throw new IOException("cable"); String r = di(s); if (r.equals("io")) throw new IOException("cable"); return r.substring(1); }
        public void controlWrite(int r, int v, int i, byte[] d) throws Exception { va("cw " + r + " " + v + " " + i); }
        public byte[] controlRead(int r, int v, int i, int n) throws Exception { return deHex(va("cr " + r + " " + v + " " + i + " " + n)); }
        public byte[] bulkRead(int e, int n, int ms) throws Exception { if (trafico && azar.nextInt(3) == 0) ruido(); return deHex(va("leecan")); }
        public int bulkWrite(int e, byte[] d, int ms) throws Exception { alCoche(va("can " + EpasFlasher.hex(d))); return d.length; }
        void ruido() throws Exception { StringBuilder s = new StringBuilder("mete"); for (int k = 0; k < 6; k++) s.append(String.format(" %d%03x%016x", azar.nextInt(3), 0x100 + azar.nextInt(0x500), azar.nextLong())); alCoche(va(s.toString())); }
        /** Lo que la panda ha puesto en el cable le llega a la dirección; lo que ella contesta entra por el CAN de la panda. */
        void alCoche(String s) throws Exception {
            for (String t : s.trim().split(" ")) { if (t.isEmpty()) continue; tramas++; vistas.add(t.substring(0, 4));
                if (!t.startsWith("0730")) continue;
                // «duda»: al acabar de escribir, la EPAS acepta el programa (31 01 dc 03) pero lo que se relee no cuadra
                if (duda && t.substring(4).startsWith("043101dc03")) { epas.mem[(int) (EpasFlasher.VERIFY_ADDR[0] - EpasFlasher.FW_START_ADDR)] ^= 1; tocadas++; }
                try { epas.bulkWrite(3, EpasPanda.pack(new long[]{0x730}, new byte[][]{deHex(t.substring(4))}, new int[]{0}, false).get(0), 10); } catch (EpasEnsayo.Corte c) { cortado = true; throw c; }
                for (byte[] r; (r = epas.bulkRead(1, 16384, 0)).length > 0; ) { List<EpasPanda.Frame> l = new ArrayList<>(); EpasPanda.unpack(r, l); StringBuilder m = new StringBuilder("mete"); for (EpasPanda.Frame f : l) m.append(" 0738").append(EpasFlasher.hex(f.data)); alCoche(va(m.toString())); } }
        }
    }

    public static void main(String[] a) throws Exception {
        Process pr = new ProcessBuilder("python3", a[0], "linea", a[1], "nap").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in = new BufferedReader(new InputStreamReader(pr.getInputStream())); out = new OutputStreamWriter(pr.getOutputStream());
        byte[] orig = Files.readAllBytes(new File(a[2]).toPath()); File dir = new File(a[4]); dir.mkdirs(); Files.write(new File(dir, EpasFlasher.FW_NAME).toPath(), orig);
        StringBuilder log = new StringBuilder(); EpasFlasher f = new EpasFlasher(dir, new File(a[3]), s -> log.append(s).append('\n')); f.sleeper = s -> { };
        byte[] esperado = f.updateChecksums(f.patchFirmware(orig.clone(), EpasFlasher.FW_START_ADDR, false), EpasFlasher.FW_START_ADDR, false);
        try {
            EpasEnsayo.Simulada e = new EpasEnsayo.Simulada(orig); Cable c = new Cable(e, false);
            c.controlWrite(0xdc, 0, 0, new byte[0]); String m0 = di("cuentas"); alPropio(c, 0x730); vale(c.vistas.isEmpty(), "en silencio, el programa real de la panda no deja salir nada (" + m0 + ")");
            c.controlWrite(0xdc, 3, 0, new byte[0]); alPropio(c, 0x488); vale(c.vistas.isEmpty(), "en modo diagnóstico tampoco deja salir una orden de volante (0x488)");
            alPropio(c, 0x730); vale(c.vistas.equals(new TreeSet<>(Arrays.asList("0730"))), "en modo diagnóstico sí sale 0x730, y solo por el bus 0");
            for (boolean t : new boolean[]{false, true}) {
                String q = t ? " con tráfico de coche" : "";
                e = new EpasEnsayo.Simulada(orig); c = new Cable(e, t); long t0 = System.currentTimeMillis(); vale(f.run(c, EpasFlasher.Mode.PATCH) == 0, "parche entero" + q + " (" + (System.currentTimeMillis() - t0) / 1000 + " s)");
                vale(Arrays.equals(e.mem, esperado), "lo escrito es lo esperado, byte a byte" + q); vale(c.vistas.equals(new TreeSet<>(Arrays.asList("0730"))), "la panda solo ha mandado 0x730 por el bus 0 " + c.vistas); vale(new EpasPanda(c).confirmSilent(), "la panda queda en silencio");
            }
            e = new EpasEnsayo.Simulada(orig); e.cortarEn = 500; c = new Cable(e, true); vale(f.run(c, EpasFlasher.Mode.PATCH) != 0 && !Arrays.equals(e.mem, esperado) && !Arrays.equals(e.mem, orig), "cable cortado a la mitad: detectado");
            di("nueva nap"); e.conecta(); c = new Cable(e, true); vale(f.run(c, EpasFlasher.Mode.RESTORE) == 0 && Arrays.equals(e.mem, orig), "RESTAURAR deja el original");
            // --- volver al original desde una dirección parcheada, revisada y con el permiso puesto; el final queda en duda.
            // Las mismas llamadas y en el mismo orden que EpasActivity.run/apunta (se comprueba abajo contra su código).
            String serie = "0123456789abcdef01234567", coche = "c".repeat(64);
            for (boolean arreglo : new boolean[]{false, true}) {
                File d = new File(dir, "pasos-" + arreglo); d.mkdirs(); File registro = new File(d, "epas-parcheada"), permiso = new File(d, "nap-conducir");
                EpasPasos p = new EpasPasos(d, new File(d, "recibo")); p.escribiendo(coche); p.acabado("bien"); p.revisado();
                Files.write(registro.toPath(), NapArming.record(serie, "hoy").getBytes()); Files.write(permiso.toPath(), "ARMADO\n".getBytes());
                if (NapArming.blocked(registro, permiso, serie) != null || !p.siguiente().equals("ARMAR")) throw new AssertionError("el punto de partida no es una dirección parcheada y armada");
                di("nueva nap"); e = new EpasEnsayo.Simulada(esperado); c = new Cable(e, true); c.duda = true;
                p.puedeRestaurar(coche); if (arreglo) p.desarmar(permiso); p.escribiendo(coche);
                int rc = f.run(c, EpasFlasher.Mode.RESTORE); if (rc == 0) p.acabado("original"); else if (rc == EpasFlasher.WRITE_UNVERIFIED || rc == EpasFlasher.FINAL_STATE_UNCONFIRMED) p.acabado("duda");
                String b = NapArming.blocked(registro, permiso, serie);
                if (rc != EpasFlasher.WRITE_UNVERIFIED || c.tocadas != 1 || !p.siguiente().equals("TALLER")) throw new AssertionError("no se ha simulado la duda: " + rc + " " + c.tocadas + " " + p.siguiente());
                if (arreglo) vale(b != null, "volver al original con final en duda: TALLER, y NAP no puede transmitir (" + b + ")");
                else vale(b == null, "sin el arreglo se reproduce el fallo: TALLER, pero NAP podría transmitir");
            }
            String act = new String(Files.readAllBytes(new File("android/src/main/java/ai.flow.android/can/EpasActivity.java").toPath()), "UTF-8");
            vale(act.replaceAll("\\s+", " ").contains("say(pasos.desarmar(ai.flow.common.nap.NapArming.ARM_FLAG)); pasos.escribiendo(huella); rc = f.run(usb, EpasFlasher.Mode.RESTORE); apunta(pasos, rc, \"original\");"), "la app desarma justo antes de volver al original");
            System.out.println("TODO OK (" + ordenes + " órdenes USB, " + tramas + " tramas CAN; mudo/velocidad/perdidos " + di("cuentas") + ")");
        } catch (Throwable t) { System.out.println(log.substring(Math.max(0, log.length() - 1500))); throw t; } finally { pr.destroy(); }
    }
    static void alPropio(Cable c, int dir) throws Exception { c.bulkWrite(3, EpasPanda.pack(new long[]{dir}, new byte[][]{{2, 0x3E, 0, 0, 0, 0, 0, 0}}, new int[]{0}, true).get(0), 10); while (c.bulkRead(1, 16384, 0).length > 0) { } }
}
