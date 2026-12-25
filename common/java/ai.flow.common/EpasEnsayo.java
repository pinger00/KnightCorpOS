package ai.flow.common;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * El ensayo (versión pública): el grabador de verdad, con la lectura de este coche, contra una EPAS simulada dentro del
 * teléfono. No abre el USB ni toca la panda. Hace tres cosas: parchear entero; cortar el cable a la mitad de la
 * escritura; y recuperar después con RESTAURAR. Al final compara lo escrito byte a byte.
 * No demuestra que la EPAS real se recupere de un corte: demuestra que esta copia, este programa y este teléfono sí.
 * */
public final class EpasEnsayo {
    private EpasEnsayo() { }

    static final class Corte extends Exception { Corte() { super("cable cortado (ensayo)"); } }

    /** EPAS de mentira: UDS sobre ISO-TP en 0x730/0x738, como la de evals (grabar_referencia.py). */
    static final class Simulada implements EpasPanda.Usb {
        static final int INI = (int) EpasFlasher.FW_START_ADDR, BLOQUE = 0x102;
        static final byte[] SEMILLA = {0x3a, 0x7c, (byte) 0x91, (byte) 0xe2};
        final byte[] mem;
        final ByteArrayOutputStream cargador = new ByteArrayOutputStream();
        int cortarEn = -1, bloques, modo;
        private byte[] cola = new byte[0], tx = new byte[0], rx;
        private int rxLargo, rxTiene;
        private boolean abierta, pendiente = true, cortado;
        private long destino; private int hecho;

        Simulada(byte[] mem) { this.mem = mem.clone(); }

        void conecta() { cortarEn = -1; cortado = false; cola = new byte[0]; tx = new byte[0]; rx = null; abierta = false; }

        private void vivo() throws Corte { if (cortado) throw new Corte(); }
        public void controlWrite(int r, int v, int i, byte[] d) throws Exception { vivo(); if (r == 0xdc) modo = v; }
        public byte[] controlRead(int r, int v, int i, int n) throws Exception {
            vivo();
            if (r == 0xdd) return new byte[]{EpasPanda.HEALTH_PACKET_VERSION, EpasPanda.CAN_PACKET_VERSION, EpasPanda.CAN_HEALTH_PACKET_VERSION};
            if (r == 0xc1) return new byte[]{7};
            byte[] b = new byte[n];
            if (r == 0xd2) b[36] = (byte) modo;
            return b;
        }
        public byte[] bulkRead(int e, int n, int ms) throws Exception {
            vivo();
            byte[] r = Arrays.copyOf(cola, Math.min(n, cola.length));
            cola = Arrays.copyOfRange(cola, r.length, cola.length);
            return r;
        }
        public int bulkWrite(int e, byte[] d, int ms) throws Exception {
            vivo();
            List<EpasPanda.Frame> f = new java.util.ArrayList<>();
            if (EpasPanda.unpack(d, f).length != 0) throw new IllegalStateException("trama a medias");
            for (EpasPanda.Frame x : f) if (x.address == 0x730 && x.bus == 0) trama(x.data);
            return d.length;
        }

        private void manda(byte[] d) {
            byte[] p = EpasPanda.pack(new long[]{0x738}, new byte[][]{Arrays.copyOf(d, 8)}, new int[]{0}, false).get(0);
            cola = EpasUds.IsoTp.cat(cola, p);
        }
        private void responde(int... b) { byte[] r = new byte[b.length]; for (int i = 0; i < r.length; i++) r[i] = (byte) b[i]; responde(r); }
        private void responde(byte[] r) {
            if (r.length <= 7) { manda(EpasUds.IsoTp.cat(new byte[]{(byte) r.length}, r)); return; }
            manda(EpasUds.IsoTp.cat(new byte[]{(byte) (0x10 | r.length >> 8), (byte) r.length}, Arrays.copyOf(r, 6)));
            tx = Arrays.copyOfRange(r, 6, r.length);
        }
        private void trama(byte[] d) throws Exception {
            int t = (d[0] & 255) >> 4;
            if (t == 0) peticion(Arrays.copyOfRange(d, 1, 1 + (d[0] & 15)));
            else if (t == 1) {
                rxLargo = (d[0] & 15) << 8 | d[1] & 255; rx = new byte[rxLargo];
                System.arraycopy(d, 2, rx, 0, rxTiene = 6); manda(new byte[]{0x30, 0, 0});
            } else if (t == 2 && rx != null) {
                int n = Math.min(7, rxLargo - rxTiene);
                System.arraycopy(d, 1, rx, rxTiene, n); rxTiene += n;
                if (rxTiene == rxLargo) { byte[] r = rx; rx = null; peticion(r); }
            } else if (t == 3)
                for (int k = 1; tx.length > 0; k++) {
                    manda(EpasUds.IsoTp.cat(new byte[]{(byte) (0x20 | k & 15)}, Arrays.copyOf(tx, Math.min(7, tx.length))));
                    tx = Arrays.copyOfRange(tx, Math.min(7, tx.length), tx.length);
                }
        }
        private static long be(byte[] b, int i, int n) { long v = 0; for (int k = 0; k < n; k++) v = v << 8 | b[i + k] & 255; return v; }
        private void exigeAbierta() { if (!abierta) throw new IllegalStateException("EPAS simulada: petición sin permiso"); }

        private void peticion(byte[] r) throws Exception {
            int s = r[0] & 255;
            switch (s) {
                case 0x3E: responde(0x7E, 0); break;
                case 0x10: abierta = false; responde(0x50, r[1], 0, 0x32, 1, 0xF4); break;
                case 0x27:
                    if (r[1] % 2 != 0) responde(EpasUds.IsoTp.cat(new byte[]{0x67, r[1]}, SEMILLA));
                    else if (abierta = Arrays.equals(EpasFlasher.securityAccessKey(SEMILLA), Arrays.copyOfRange(r, 2, r.length))) responde(0x67, r[1]);
                    else responde(0x7F, 0x27, 0x35);
                    break;
                case 0x23: {
                    exigeAbierta(); int a = (int) be(r, 2, 4) - INI, n = r[6] & 255;
                    responde(EpasUds.IsoTp.cat(new byte[]{0x63}, Arrays.copyOfRange(mem, a, a + n))); break;
                }
                case 0x31:
                    if (pendiente) { pendiente = false; responde(0x7F, 0x31, 0x78); }
                    if (r[2] == (byte) 0xFF && r[3] == 0) {
                        exigeAbierta(); int a = (int) be(r, 4, 4) - INI, n = (int) be(r, 8, 4);
                        Arrays.fill(mem, a, a + n, (byte) 0xFF);           // borrada de verdad: un corte aquí la deja a medias
                    }
                    responde(0x71, r[1], r[2], r[3]); break;
                case 0x34: exigeAbierta(); destino = be(r, 3, 4); hecho = 0; responde(0x74, 0x20, BLOQUE >> 8, BLOQUE & 255); break;
                case 0x36: {
                    int n = r.length - 2;
                    if (destino == EpasFlasher.BOOTLOADER_ADDR) cargador.write(r, 2, n);
                    else {
                        if (bloques++ == cortarEn) { cortado = true; throw new Corte(); }
                        System.arraycopy(r, 2, mem, (int) destino - INI + hecho, n);
                    }
                    hecho += n; responde(0x76, r[1]); break;
                }
                case 0x37: responde(0x77); break;
                case 0x11: abierta = false; if ((r[1] & 0x80) == 0) responde(0x51, r[1]); break;
                default: responde(0x7F, s, 0x11);
            }
        }
    }

    private static void exige(boolean ok, String que) throws EpasGuard.Stop { if (!ok) throw new EpasGuard.Stop("ensayo: " + que); }

    /** original = la lectura de hoy de este coche; trabajo = carpeta vacía que se puede borrar después. */
    public static void hacer(byte[] original, File cargador, File trabajo, Consumer<String> di) throws Exception {
        exige(original.length == EpasFlasher.FW_SIZE && EpasFlasher.FW_MD5SUM.equals(EpasFlasher.md5(original)), "la lectura no es la versión compatible");
        trabajo.mkdirs();
        Files.write(new File(trabajo, EpasFlasher.FW_NAME).toPath(), original);
        StringBuilder log = new StringBuilder();
        EpasFlasher f = new EpasFlasher(trabajo, cargador, s -> log.append(s).append('\n'));
        f.sleeper = s -> { };
        try {
            byte[] esperado = f.updateChecksums(f.patchFirmware(original.clone(), EpasFlasher.FW_START_ADDR, false), EpasFlasher.FW_START_ADDR, false);
            int cambian = 0;
            for (int i = 0; i < original.length; i++) if (original[i] != esperado[i]) cambian++;
            di.accept("  el parche cambia " + cambian + " bytes de " + original.length);
            Simulada a = new Simulada(original);
            exige(f.run(a, EpasFlasher.Mode.PATCH) == 0, "el parche no terminó");
            exige(Arrays.equals(a.mem, esperado), "lo escrito no es lo esperado");
            exige(a.modo == EpasPanda.SAFETY_SILENT, "la panda no quedó en silencio");
            di.accept("  1 de 3  parche entero: bien");
            Simulada b = new Simulada(original);
            b.cortarEn = original.length / (Simulada.BLOQUE - 2) / 2;
            exige(f.run(b, EpasFlasher.Mode.PATCH) != 0, "un corte a la mitad se dio por bueno");
            exige(!Arrays.equals(b.mem, original) && !Arrays.equals(b.mem, esperado), "el corte no dejó la EPAS simulada a medias");
            di.accept("  2 de 3  cable cortado a la mitad: detectado");
            b.conecta();
            exige(f.run(b, EpasFlasher.Mode.RESTORE) == 0, "RESTAURAR no terminó tras el corte");
            exige(Arrays.equals(b.mem, original), "RESTAURAR no dejó el original");
            di.accept("  3 de 3  recuperada con la copia de este coche: bien");
        } catch (EpasGuard.Stop e) {
            di.accept(log.substring(Math.max(0, log.length() - 1200)));
            throw e;
        } finally {
            File[] l = trabajo.listFiles();
            if (l != null) for (File x : l) x.delete();
            trabajo.delete();
        }
    }
}
