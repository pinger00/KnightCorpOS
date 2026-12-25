package ai.flow.android.can;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.io.File;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import ai.flow.common.EpasCoche;
import ai.flow.common.EpasEnsayo;
import ai.flow.common.EpasFlasher;
import ai.flow.common.EpasGuard;
import ai.flow.common.EpasPanda;
import ai.flow.common.EpasPasos;
import ai.flow.common.PandaPrograma;

/**
 * «PrexPilot EPAS», public version: NAP's EPAS flasher inside the app, as a guided sequence (EpasPasos). Its own
 * launcher icon and process. Before every step that uses the panda it listens until the car says who it is (EpasCoche).
 *
 *   PANDA      on the desk: puts NAP's program on the owner's Red Panda, or comma's back (PandaPrograma). No car.
 *   COMPROBAR  read-only: the owner's panda, NAP firmware, SILENT, >= 12.5 V, which car. Sends nothing to the car.
 *   LEER       NAP's --extract-only: reads THIS car's EPAS (UDS: this transmits) and keeps two copies.
 *   ENSAYO     the real flasher on a simulated EPAS with today's read, a cut half way included. No panda, no car.
 *   PARCHEAR   writes the patched firmware. Only with every step done today on this car and panda, and confirming.
 *   RESTAURAR  writes the original back, from any verified copy of this car's original (recovery), confirming.
 *
 * While this screen is open, /sdcard/flowpilot/epas-en-curso tells PandaRecorder (driving process) not to take the
 * panda; on opening, the driving process is closed so it lets the USB go.
 */
public class EpasActivity extends Activity {
    static final String LOCK = "/sdcard/flowpilot/epas-en-curso";
    static final String ENABLE_FLAG = "/sdcard/flowpilot/epas-pantalla";
    /** The lock only counts while fresh: this screen renews it every 30 s, so a crash cannot leave PrexPilot without
     *  its CAN recorder for good (PandaRecorder ignores it after 3 min). */
    static final long LOCK_FRESH_MS = 180_000;
    static boolean lockActive() { File f = new File(LOCK); return f.exists() && System.currentTimeMillis() - f.lastModified() < LOCK_FRESH_MS; }
    // Process-wide: if Android recreates this screen mid-flash, the new one must still see the running
    // operation and refuse a second one on the same panda.
    private static volatile boolean open;
    private static Thread keeper;
    static final String ACTION_PERMISSION = "fyi.knightcorp.prexpilot.EPAS_USB_PERMISSION";
    private final Handler ui = new Handler(Looper.getMainLooper());
    /** What the page shows. Process-wide, like busy: a page reopened half way still sees the running operation. */
    private static final StringBuilder registro = new StringBuilder();
    private static volatile String enCurso = "", resultado = "", motivo = "";
    private static volatile long desde;
    private static volatile int numero;
    private static volatile boolean aMedias;
    /** The panda on the desk, as last seen: NAP, COMMA, OTRA, ARRANQUE or "". */
    private static volatile String pandaVe = "", pandaSerie = "";
    private static volatile boolean pidePermiso;
    /** False while a system window is on top: Android offers «open PrexPilot» by itself each time the panda comes back. */
    private static volatile boolean delante;
    @Override public void onWindowFocusChanged(boolean si) { super.onWindowFocusChanged(si); delante = si; }
    /** Which panda is the owner's and what it carries; written only after they say so. */
    static final File PANDA_LISTA = new File("/sdcard/flowpilot/panda-lista"), PANDA_ESCUCHA = new File(PandaRecorder.FLAG);
    private static volatile boolean busy;
    private static volatile Writer file;
    private WebView web;

    /** The wizard is a page inside the app (res/raw/epas_asistente.html): one screen, one thing to do. It only asks; every
     *  condition is checked here and in EpasGuard/EpasPasos, whatever the page says. */
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Puente(), "Movil");
        setContentView(web);
        try (InputStream in = getResources().openRawResource(getResources().getIdentifier("epas_asistente", "raw", getPackageName()))) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] t = new byte[8192];
            for (int n; (n = in.read(t)) > 0; ) o.write(t, 0, n);
            web.loadDataWithBaseURL("https://knightos.invalid/", o.toString("UTF-8"), "text/html", "utf-8", null);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private EpasPasos pasos() { File d = new File(getFilesDir(), "epas"); d.mkdirs(); return new EpasPasos(d, EpasPasos.RECIBO); }

    private int bateria() {
        android.os.BatteryManager m = (android.os.BatteryManager) getSystemService(Context.BATTERY_SERVICE);
        return m == null ? 0 : m.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
    }

    private static String texto(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.US_ASCII).trim(); } catch (Exception e) { return ""; }
    }

    private static void escribe(File f, String t) throws Exception {
        File n = new File(f.getPath() + ".nuevo");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(n)) { o.write((t + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII)); o.getFD().sync(); }
        Files.move(n.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean pandaLista() {
        String t = texto(PANDA_LISTA);
        return t.matches("(NAP|OTRA) [0-9a-f]{24}") && t.substring(t.indexOf(' ') + 1).equals(texto(PANDA_ESCUCHA));
    }

    private boolean permisoFicheros() {
        return android.os.Build.VERSION.SDK_INT >= 30 ? android.os.Environment.isExternalStorageManager()
                : checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** The screen that comes now. After a write to the steering, nothing goes before what that needs. */
    private String paso() {
        String s = pasos().siguiente();
        if (s.equals("ARMAR") && ai.flow.common.nap.NapArming.ARM_FLAG.exists()) return "FIN";
        if (java.util.Arrays.asList("RECUPERAR", "TALLER", "REVISAR", "ARMAR").contains(s)) return s;
        if (!permisoFicheros()) return "PERMISO";
        if (!pandaLista()) return "PANDA";
        return new File(ENABLE_FLAG).exists() ? s : "ORDENADOR";
    }

    /** The only things the page can ask for. */
    final class Puente {
        @JavascriptInterface public String estado() {
            try {
                String paso = paso();
                String cola;
                synchronized (registro) { cola = registro.substring(Math.max(0, registro.length() - 4000)); }
                return new org.json.JSONObject().put("paso", paso).put("ocupado", busy).put("op", enCurso)
                        .put("segundos", busy ? (System.currentTimeMillis() - desde) / 1000 : 0).put("numero", numero)
                        .put("resultado", resultado).put("motivo", motivo).put("bateria", bateria())
                        .put("panda", pandaVe).put("permiso", pidePermiso)
                        .put("idioma", Locale.getDefault().getLanguage()).put("registro", cola).toString();
            } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public void hacer(String op, boolean si) {
            if (java.util.Arrays.asList("PANDA_MIRAR", "PANDA_PONER", "PANDA_VOLVER").contains(op)) { if (paso().equals("PANDA")) start(op, si); return; }
            if ((op.equals("RESTAURAR") || new File(ENABLE_FLAG).exists()) && java.util.Arrays.asList("COMPROBAR", "LEER", "ENSAYO", "PARCHEAR", "RESTAURAR").contains(op)) start(op, si);
        }
        @JavascriptInterface public void revisado() {
            try { if (!busy && pasos().siguiente().equals("REVISAR")) pasos().revisado(); } catch (Exception e) { say("AVISO  " + e); }
        }
        /** «Sí, es mi panda»: from now on PrexPilot listens to this one only. A go-ahead given for another one is void. */
        @JavascriptInterface public void pandaMia() {
            if (busy || !paso().equals("PANDA") || !pandaVe.matches("NAP|OTRA") || !pandaSerie.matches("[0-9a-f]{24}")) return;
            try {
                if (!texto(EpasPasos.RECIBO).contains("panda=" + pandaSerie)) EpasPasos.RECIBO.delete();
                escribe(PANDA_ESCUCHA, pandaSerie); escribe(PANDA_LISTA, pandaVe + " " + pandaSerie);
                say("OK  apuntada la panda de este coche (" + pandaVe + ")");
            } catch (Exception e) { say("AVISO  no se pudo apuntar la panda: " + e); }
        }
        /** Back to the panda's screens (another panda, or comma's program back). */
        @JavascriptInterface public void otraPanda() { if (!busy) { PANDA_LISTA.delete(); pandaVe = ""; pandaSerie = ""; } }
        @JavascriptInterface public void abrirPrexPilot() { ui.post(() -> startActivity(new Intent(EpasActivity.this, ai.flow.android.LoadingActivity.class))); }
        @JavascriptInterface public void armar(boolean si) { armNap(si); }
        @JavascriptInterface public void salir() { ui.post(EpasActivity.this::onBackPressed); }
    }

    /** First button press: lock the panda for this screen and close PrexPilot's driving process so it lets it go. */
    private void takePanda() {
        if (open && lockActive()) return;
        // Without the lock PrexPilot's recorder could take the panda (and set SILENT) mid-operation: stop.
        File f = new File(LOCK);
        f.getParentFile().mkdirs();
        try { f.createNewFile(); } catch (Exception e) { throw new IllegalStateException("no se pudo crear " + LOCK + ": " + e); }
        if (!f.setLastModified(System.currentTimeMillis()) || !lockActive())
            throw new IllegalStateException("no se pudo activar " + LOCK + ": no sigo sin asegurar la panda");
        open = true;
        if (keeper != null && keeper.isAlive()) { closeDrivingProcess(); return; }
        keeper = new Thread(() -> {
            while (open || busy) {
                boolean ok;
                try { File g = new File(LOCK); g.createNewFile(); ok = g.setLastModified(System.currentTimeMillis()); }
                catch (Exception e) { ok = false; }
                if (!ok) say("AVISO: no se pudo renovar " + LOCK + "; si dura más de 3 min, PrexPilot podría volver a tomar la panda");
                try { Thread.sleep(30_000); } catch (InterruptedException ignored) { }
            }
            new File(LOCK).delete();
        }, "epas-lock");
        keeper.setDaemon(true);
        keeper.start();
        closeDrivingProcess();
        try { Thread.sleep(1500); } catch (InterruptedException ignored) { }   // let the recorder's process go
    }

    @Override protected void onDestroy() {
        if (web != null) web.destroy();
        open = false;   // the keeper drops the lock once nothing runs; while a write runs it stays
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (busy) { say("Hay una operación en curso: no se puede salir."); return; }
        super.onBackPressed();
    }

    /** PrexPilot's driving process holds the panda (PandaRecorder): close it so it lets the USB go. */
    private void closeDrivingProcess() {
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am == null || am.getRunningAppProcesses() == null) return;
        for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses())
            if (p.processName.equals(getPackageName() + ":pilot")) {
                android.os.Process.killProcess(p.pid);
                say("Cerrado el proceso de conducción de PrexPilot (soltaba la panda).");
            }
    }

    private void say(String s) {
        if (s.contains("A MEDIAS")) aMedias = true;     // the flasher's own verdict: the write had begun
        synchronized (registro) { registro.append(s).append('\n'); if (registro.length() > 60_000) registro.delete(0, 30_000); }
        Writer w = file;
        if (w != null) try { w.write(s + "\n"); w.flush(); } catch (Exception ignored) { }
    }

    private void armNap(boolean on) {
        if (busy) { say("Hay una operación en curso."); return; }
        java.io.File flag = ai.flow.common.nap.NapArming.ARM_FLAG, rec = ai.flow.common.nap.NapArming.PATCH_RECORD;
        if (!on) {
            boolean ok = !flag.exists() || flag.delete();
            say(ok ? "DESARMADO: NAP no transmite (vuelve a sombra al próximo despertar; si está enganchado, suelta al dormir)." : "AVISO  no se pudo borrar " + flag);
            return;
        }
        if (!pasos().siguiente().equals("ARMAR")) { say("NO ARMADO: falta comprobar la dirección en parado."); return; }
        if (!rec.exists()) { say("NO ARMADO: no hay constancia de EPAS parcheada (" + rec + "). Primero PARCHEAR con éxito."); return; }
        try {
            flag.getParentFile().mkdirs();
            java.nio.file.Files.write(flag.toPath(), ("ARMADO " + new SimpleDateFormat("yyyy-MM-dd_HH:mm", Locale.ROOT).format(new Date()) + "\n")
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            String rtxt = new String(java.nio.file.Files.readAllBytes(rec.toPath()), java.nio.charset.StandardCharsets.US_ASCII).trim();
            say("ARMADO. Constancia: " + rtxt + ". NAP transmitirá a partir del próximo «listo» (doble tirón o «prepara auto»), solo con esa misma panda.");
        } catch (Exception e) { say("AVISO  no se pudo armar: " + e); }
    }

    private void start(String op, boolean si) {
        boolean writes = op.equals("PARCHEAR") || op.equals("RESTAURAR"), panda = op.startsWith("PANDA_");
        if ((writes || op.equals("PANDA_PONER") || op.equals("PANDA_VOLVER")) && !si) return;
        synchronized (EpasActivity.class) {          // one operation per process, whichever screen asked
            if (busy) return;
            busy = true;
        }
        enCurso = op; resultado = ""; motivo = ""; aMedias = false; desde = System.currentTimeMillis();
        new Thread(() -> {
            PowerManager.WakeLock wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "prexpilot:epas");
            wl.acquire(60 * 60 * 1000L);
            String fin = "", codigo = "INTACTA";
            try {
                try {
                    openLog(op);
                    if (op.equals("ENSAYO")) fin = ensayo(); else { takePanda(); fin = panda ? panda(op) : run(op); }
                    codigo = fin.startsWith("BIEN") ? "BIEN" : fin.startsWith("LA OPERACIÓN TERMINÓ") ? "SILENCIO" : fin.startsWith("LA ESCRITURA TERMINÓ") ? "DUDA"
                            : writes && aMedias ? "MEDIAS" : "INTACTA";
                } catch (PandaPrograma.Para e) {
                    say("PARO: " + e.clave); motivo = e.getMessage(); fin = "LA PANDA NO HA QUEDADO LISTA (" + e.clave + ")."; codigo = "PANDA";
                } catch (EpasGuard.Stop e) {          // the guards stop before anything is written
                    say(e.getMessage()); motivo = e.getMessage();
                    fin = "PARADO ANTES DE EMPEZAR. No se escribió nada en la EPAS."; codigo = "PARADO";
                } catch (Throwable e) {
                    say("ERROR: " + e); motivo = String.valueOf(e);
                    if (panda) motivo = "#pp_corte";
                    fin = "FALLÓ (" + e.getClass().getSimpleName() + ")."; codigo = panda ? "PANDA" : writes && pasos().siguiente().equals("RECUPERAR") ? "MEDIAS" : "INTACTA";
                }
                // One definitive result, always the last line, after the panda's state and the backups.
                say("RESULTADO: " + fin);
            } finally {
                wl.release();
                try { if (file != null) file.close(); } catch (Exception ignored) { }
                file = null;
                resultado = codigo; numero++;
                busy = false;
            }
        }, "epas").start();
    }

    private byte[] raw(String nombre) throws Exception {
        try (InputStream in = getResources().openRawResource(getResources().getIdentifier(nombre, "raw", getPackageName()))) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] t = new byte[8192];
            for (int n; (n = in.read(t)) > 0; ) o.write(t, 0, n);
            return o.toByteArray();
        }
    }

    /** The panda's program, on the desk. What it carries is asked again every time; nothing is remembered as good. */
    private String panda(String op) throws Exception {
        pandaVe = ""; pandaSerie = "";
        MesaAndroid mesa = new MesaAndroid();
        PandaPrograma pp = new PandaPrograma(raw("panda_nap"), raw("panda_comma"), mesa, this::say);
        try {
            PandaPrograma.Estado e;
            if (op.equals("PANDA_MIRAR")) e = pp.mirar();
            else {
                if (bateria() < 50) throw new PandaPrograma.Para("bat");
                PANDA_LISTA.delete();
                if (PANDA_LISTA.exists()) throw new PandaPrograma.Para("pp_corte");
                e = pp.poner(op.equals("PANDA_PONER") ? PandaPrograma.Imagen.NAP : PandaPrograma.Imagen.COMMA);
            }
            if (e.enCoche) throw new PandaPrograma.Para("pp_en_coche");
            if (e.lleva.equals("NAP") && !e.sana) throw new PandaPrograma.Para("pp_mal");
            pandaSerie = e.serie == null ? "" : e.serie; pandaVe = e.lleva;
            return "BIEN. " + e.lleva;
        } finally {
            pidePermiso = false;
            if (pandaVe.isEmpty() && mesa.enArranque()) pandaVe = "ARRANQUE";
        }
    }

    /** The panda over Android's USB. It comes back as a new device after every restart, and Android asks for permission again. */
    private final class MesaAndroid implements PandaPrograma.Mesa {
        private final UsbManager um = getSystemService(UsbManager.class);

        private java.util.List<UsbDevice> pandas(Boolean arranque) {
            java.util.List<UsbDevice> l = new java.util.ArrayList<>();
            for (UsbDevice d : um.getDeviceList().values())
                if (PandaProtocol.isPanda(d.getVendorId(), d.getProductId()) && (arranque == null || arranque == PandaProtocol.isBootstub(d.getProductId()))) l.add(d);
            return l;
        }

        public boolean enArranque() { return !pandas(true).isEmpty(); }

        public PandaPrograma.Usb abre() throws Exception {
            java.util.List<UsbDevice> l = pandas(null);
            if (l.isEmpty()) throw new PandaPrograma.Para("nopanda");
            if (l.size() > 1) throw new PandaPrograma.Para("varias");
            PandaPrograma.Usb u = espera(null, PandaProtocol.isBootstub(l.get(0).getProductId()), 5);
            if (u == null) throw new PandaPrograma.Para("nopanda");
            return u;
        }

        /** serie null: the only one there. The time spent waiting for the owner's tap is counted apart (2 minutes). */
        public PandaPrograma.Usb espera(String serie, boolean arranque, int segundos) throws Exception {
            long fin = now() + segundos * 1000L, sinPermiso = 0, pedido = 0, libre = 0;
            try {
                while (true) {
                    java.util.List<UsbDevice> l = pandas(arranque);
                    if (l.size() > 1) throw new PandaPrograma.Para("varias");
                    if (!l.isEmpty()) {
                        UsbDevice d = l.get(0);
                        if (um.hasPermission(d)) {
                            pidePermiso = false; Thread.sleep(500);        // let Android and the panda settle
                            PandaUsb u = um.getDeviceList().containsKey(d.getDeviceName()) ? abrir(d) : null;
                            if (u != null) {
                                if (serie == null || serie.equals(u.serie())) return u;
                                u.cierra(); throw new PandaPrograma.Para("varias");     // another panda in its place
                            }
                        } else {
                            long t = now();
                            if (sinPermiso == 0) sinPermiso = t;
                            if (t - sinPermiso > 120_000) throw new PandaPrograma.Para("pp_permiso");
                            if (t - sinPermiso > 1500) pidePermiso = true;
                            // «usar siempre» and Android's own window grant it too: never a second window on top of that one.
                            // Without one in sight, ask; after 40 s ask anyway.
                            if (!delante) libre = t;
                            if (t - sinPermiso > 1500 && (t - libre > 1500 && t - pedido > 5_000 || t - Math.max(pedido, sinPermiso) > 40_000)) {
                                pedido = t;
                                int flags = android.os.Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0;
                                um.requestPermission(d, PendingIntent.getBroadcast(EpasActivity.this, 2, new Intent(ACTION_PERMISSION).setPackage(getPackageName()), flags));
                            }
                            fin += 200;
                        }
                    }
                    if (now() > fin) return null;
                    Thread.sleep(200);
                }
            } finally { pidePermiso = false; }
        }

        private long now() { return android.os.SystemClock.elapsedRealtime(); }

        private PandaUsb abrir(UsbDevice d) {
            UsbInterface intf = d.getInterface(0); UsbEndpoint ep2 = null;
            for (int i = 0; i < intf.getEndpointCount(); i++) {
                UsbEndpoint e = intf.getEndpoint(i);
                if (e.getAddress() == 0x02 && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) ep2 = e;
            }
            UsbDeviceConnection c = ep2 == null ? null : um.openDevice(d);
            if (c == null) return null;
            if (c.getSerial() == null || !c.claimInterface(intf, true)) { c.close(); return null; }
            return new PandaUsb(c, intf, ep2, PandaProtocol.isBootstub(d.getProductId()));
        }
    }

    private static final class PandaUsb implements PandaPrograma.Usb {
        private final UsbDeviceConnection c; private final UsbInterface intf; private final UsbEndpoint ep2; private final boolean arranque;
        PandaUsb(UsbDeviceConnection c, UsbInterface i, UsbEndpoint e, boolean a) { this.c = c; intf = i; ep2 = e; arranque = a; }
        public String serie() { return c.getSerial(); }
        public boolean arranque() { return arranque; }
        public int modeloUsb() { byte[] d = c.getRawDescriptors(); return d == null || d.length < 18 ? -1 : d[13]; }
        public byte[] lee(int peticion, int valor, int largo) throws Exception {
            byte[] b = new byte[largo];
            int r = c.controlTransfer(0xC0, peticion, valor, 0, b, largo, AndroidUsb.TIMEOUT);
            if (r < 0) throw new java.io.IOException(String.format(Locale.ROOT, "USB: la panda no respondió a 0x%02x", peticion));
            return java.util.Arrays.copyOf(b, r);
        }
        public void orden(int peticion, int valor) throws Exception {
            if (c.controlTransfer(0xC0, peticion, valor, 0, null, 0, AndroidUsb.TIMEOUT) < 0)
                throw new java.io.IOException(String.format(Locale.ROOT, "USB: la panda no aceptó 0x%02x", peticion));
        }
        public void bulto(byte[] d) throws Exception {
            int r = c.bulkTransfer(ep2, d, d.length, AndroidUsb.TIMEOUT);
            if (r != d.length) throw new java.io.IOException("USB: escritura incompleta (" + r + " de " + d.length + ")");
        }
        public void cierra() { try { c.releaseInterface(intf); } catch (Exception ignored) { } c.close(); }
    }

    private void openLog(String op) throws Exception {
        File logDir = new File("/sdcard/Download/prexpilot/epas");
        logDir.mkdirs();
        file = new FileWriter(new File(logDir, "registro-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + "-" + op.toLowerCase(Locale.ROOT) + ".txt"));
        say("== " + op + " " + new Date());
    }

    private File cargador(File fwDir) throws Exception {
        File boot = new File(fwDir, "epas-bootloader-0x3ff7000-0x3ffacbd.bin");
        try (InputStream in = getResources().openRawResource(getResources().getIdentifier("epas_bootloader", "raw", getPackageName()))) {
            Files.copy(in, boot.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return boot;
    }

    /** The rehearsal: no USB, no panda, no car. */
    private String ensayo() throws Exception {
        File fwDir = new File(getFilesDir(), "epas");
        EpasPasos pasos = pasos();
        String sha = pasos.lectura();
        say("OK  " + EpasGuard.requireTodaysRead(fwDir));
        File fw = new File(fwDir, EpasFlasher.FW_NAME);
        if (!sha.equals(EpasGuard.digest("SHA-256", fw))) throw new EpasGuard.Stop("la copia del teléfono no es la que se leyó hoy");
        EpasEnsayo.hacer(Files.readAllBytes(fw.toPath()), cargador(fwDir), new File(fwDir, "ensayo"), this::say);
        pasos.ensayado(sha);
        return "BIEN. Ensayo completo: no se ha usado ni la panda ni el coche.";
    }

    /** Returns the definitive result text; throws (Stop or other) when it stops before the end. */
    private String run(String op) throws Exception {
        File fwDir = new File(getFilesDir(), "epas");
        fwDir.mkdirs();
        File boot = cargador(fwDir);
        EpasPasos pasos = pasos();
        String panda = pasos.panda();
        UsbManager um = getSystemService(UsbManager.class);
        UsbDevice d = null;
        for (UsbDevice x : um.getDeviceList().values())
            if (PandaProtocol.isPanda(x.getVendorId(), x.getProductId())) {
                if (d != null) throw new EpasGuard.Stop("hay más de una panda conectada");
                d = x;
            }
        if (d == null) throw new EpasGuard.Stop("no veo la panda por USB");
        if (PandaProtocol.isBootstub(d.getProductId())) throw new EpasGuard.Stop("la panda está en modo bootstub");
        if (!um.hasPermission(d)) {
            int flags = android.os.Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0;
            um.requestPermission(d, PendingIntent.getBroadcast(this, 1, new Intent(ACTION_PERMISSION).setPackage(getPackageName()), flags));
            throw new EpasGuard.Stop("acepta el permiso USB de la panda y vuelve a pulsar");
        }
        UsbInterface intf = d.getInterface(0);
        UsbEndpoint epIn = null, epOut = null;
        for (int i = 0; i < intf.getEndpointCount(); i++) {
            UsbEndpoint e = intf.getEndpoint(i);
            if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (e.getAddress() == 0x81) epIn = e;
            if (e.getAddress() == 0x03) epOut = e;
        }
        if (epIn == null || epOut == null) throw new EpasGuard.Stop("la panda no tiene los puntos USB de CAN");
        UsbDeviceConnection c = um.openDevice(d);
        if (c == null) throw new EpasGuard.Stop("no se pudo abrir la panda (¿la tiene otro proceso?)");
        try {
            if (!c.claimInterface(intf, true)) throw new EpasGuard.Stop("no se pudo reclamar la panda (¿PrexPilot conduciendo abierto?)");
            AndroidUsb usb = new AndroidUsb(c, epIn, epOut);
            final String devName = d.getDeviceName();
            usb.present = () -> um.getDeviceList().containsKey(devName);
            // Read-only look first, the same as parche-epas/comprobar.py section 5.
            byte[] ver = usb.controlRead(0xd6, 0, 0, 0x40), pv = usb.controlRead(0xdd, 0, 0, 3), health = usb.controlRead(0xd2, 0, 0, 59);
            say("OK  " + EpasGuard.checkPanda(panda, c.getSerial(), new String(ver, java.nio.charset.StandardCharsets.US_ASCII).trim(), pv, health));
            say("Escuchando al coche para saber cuál es (unos 3 minutos; no se le manda nada)...");
            EpasCoche coche = EpasCoche.escuchar(usb, () -> System.nanoTime() / 1e9, EpasCoche.ESPERA_S, this::say);
            if (coche == null && !op.equals("RESTAURAR")) throw new EpasGuard.Stop("el coche no ha dicho su bastidor: tiene que estar encendido");
            String huella = null;
            if (coche != null) { say("OK  Model S de " + coche.ano() + ", sin cortes en el cable"); huella = coche.huella(); }
            if (op.equals("COMPROBAR")) { pasos.comprobado(huella, panda); return "BIEN. Solo comprobación: nada enviado al coche."; }
            if ((op.equals("LEER") || op.equals("PARCHEAR")) && bateria() < 50) throw new EpasGuard.Stop("el móvil tiene menos del 50 % de batería");
            EpasFlasher f = new EpasFlasher(fwDir, boot, this::say);
            int rc;
            if (op.equals("LEER")) {
                pasos.puedeLeer(huella, panda);
                pasos.leyendo();
                EpasGuard.beforeRead(fwDir);
                long t0 = System.currentTimeMillis();
                rc = f.run(usb, EpasFlasher.Mode.EXTRACT_ONLY);
                if (rc == 0) for (File copy : EpasGuard.afterRead(fwDir, backups(fwDir), t0))
                    say("OK  original guardado: " + copy);
                if (rc == 0) pasos.leido(EpasGuard.digest("SHA-256", new File(fwDir, EpasFlasher.FW_NAME)));
            } else if (op.equals("PARCHEAR")) {
                say("OK  " + EpasGuard.requireTodaysRead(fwDir));       // a new write: this car read today
                pasos.puedeParchear(huella, panda, EpasGuard.digest("SHA-256", new File(fwDir, EpasFlasher.FW_NAME)));
                say("OK  todos los pasos hechos hoy con este coche y esta panda");
                say("OK  " + EpasGuard.requireVolts(usb.controlRead(0xd2, 0, 0, 59)));   // final 12 V gate before writing
                pasos.escribiendo(huella);
                rc = f.run(usb, EpasFlasher.Mode.PATCH);
                apunta(pasos, rc, "bien");
            } else {                                                    // recovery: any verified original of this car
                say("OK  " + pasos.puedeRestaurar(huella));
                say("OK  " + EpasGuard.requireRestorable(fwDir, backups(fwDir)));
                say("OK  " + EpasGuard.requireVolts(usb.controlRead(0xd2, 0, 0, 59)));   // final 12 V gate before writing
                say(pasos.desarmar(ai.flow.common.nap.NapArming.ARM_FLAG));
                pasos.escribiendo(huella);
                rc = f.run(usb, EpasFlasher.Mode.RESTORE);
                apunta(pasos, rc, "original");
            }
            // La constancia del parche verificado (código 0 incluye el releído del paso 6) es una de las tres
            // condiciones para que NAP pueda transmitir (NapArming). RESTAURAR con éxito la quita, y el armado.
            if (rc == 0 && op.equals("PARCHEAR")) {
                try {
                    ai.flow.common.nap.NapArming.PATCH_RECORD.getParentFile().mkdirs();
                    java.nio.file.Files.write(ai.flow.common.nap.NapArming.PATCH_RECORD.toPath(), ai.flow.common.nap.NapArming.record(c.getSerial(),
                            new SimpleDateFormat("yyyy-MM-dd_HH:mm", Locale.ROOT).format(new Date())).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    say("OK  apuntado: EPAS parcheada y verificada con la panda " + c.getSerial() + " (para armar NAP falta nap-conducir)");
                } catch (Exception e) { say("AVISO  no se pudo apuntar el parche (" + e + "): NAP no podrá transmitir hasta apuntarlo"); }
            }
            if (rc == 0 && !op.equals("LEER") && !op.equals("PARCHEAR")) {
                boolean a = !ai.flow.common.nap.NapArming.PATCH_RECORD.exists() || ai.flow.common.nap.NapArming.PATCH_RECORD.delete();
                boolean b = !ai.flow.common.nap.NapArming.ARM_FLAG.exists() || ai.flow.common.nap.NapArming.ARM_FLAG.delete();
                say(a && b ? "OK  EPAS original: NAP ya no puede transmitir (constancia del parche y armado borrados)" : "AVISO  no se pudo borrar la constancia del parche o el armado: bórralos a mano");
            }
            if (rc == 0) return op.equals("LEER") ? "BIEN. Panda en SILENT (comprobado); original guardado en 2 sitios." : "BIEN. Panda en SILENT (comprobado).";
            if (rc == EpasFlasher.FINAL_STATE_UNCONFIRMED) return "LA OPERACIÓN TERMINÓ, PERO LA PANDA NO CONFIRMA SILENT. Desenchufa la panda y avisa.";
            // Read-back no confirmado (STEP 6). La EPAS aceptó el firmware; NO mandar RESTAURAR a ciegas.
            if (rc == EpasFlasher.WRITE_UNVERIFIED) return "LA ESCRITURA TERMINÓ Y LA EPAS ACEPTÓ EL FIRMWARE, PERO NO SE PUDO CONFIRMAR RELEYENDO. NO reinicies ni desconectes; párate y que lo vea un taller antes de escribir nada más (NO RESTAURAR a ciegas).";
            return op.equals("LEER") ? "FALLÓ LA LECTURA. No se escribió nada en la EPAS." : "FALLÓ LA ESCRITURA. No apagues el coche ni desconectes nada; avisa (recuperación: RESTAURAR con la copia de hoy).";
        } finally {
            try { c.releaseInterface(intf); } catch (Exception ignored) { }
            c.close();
        }
    }

    /** Where the wizard goes on from: nothing else than what the flasher said. */
    private void apunta(EpasPasos pasos, int rc, String bien) throws Exception {
        if (rc == 0) pasos.acabado(bien);
        else if (rc == EpasFlasher.WRITE_UNVERIFIED || rc == EpasFlasher.FINAL_STATE_UNCONFIRMED) pasos.acabado("duda");
        else if (!aMedias) pasos.intacta();
    }

    static File[] backups(File fwDir) { return new File[]{new File(fwDir, "copias"), new File("/sdcard/Download/prexpilot/epas-backup")}; }

    /** NAP's PandaUsbHandle over Android's USB: vendor control transfers and the CAN bulk endpoints (0x03 out, 0x81 in). */
    static final class AndroidUsb implements EpasPanda.Usb {
        static final int TIMEOUT = 15000;   // panda/python/base.py TIMEOUT
        final UsbDeviceConnection c; final UsbEndpoint in, out;
        AndroidUsb(UsbDeviceConnection c, UsbEndpoint in, UsbEndpoint out) { this.c = c; this.in = in; this.out = out; }
        public void controlWrite(int req, int value, int index, byte[] data) throws Exception {
            int r = c.controlTransfer(0x40, req, value, index, data, data.length, TIMEOUT);
            if (r < 0) throw new Exception(String.format(Locale.ROOT, "USB: la panda no aceptó 0x%02x", req));
        }
        public byte[] controlRead(int req, int value, int index, int length) throws Exception {
            byte[] b = new byte[length];
            int r = c.controlTransfer(0xC0, req, value, index, b, length, TIMEOUT);
            if (r < 0) throw new Exception(String.format(Locale.ROOT, "USB: la panda no respondió a 0x%02x", req));
            return java.util.Arrays.copyOf(b, r);
        }
        public int bulkWrite(int ep, byte[] data, int timeoutMs) throws Exception {
            int r = c.bulkTransfer(out, data, data.length, timeoutMs);
            if (r < 0) throw new Exception("USB: tiempo agotado enviando al CAN");   // libusb raises USBErrorTimeout too
            return r;
        }
        /** Android returns -1 both for "nothing within the time" and for errors: null, and EpasPanda asks attached()
         *  after repeated ones. 0 is an empty answer. */
        public byte[] bulkRead(int ep, int length, int timeoutMs) {
            byte[] b = new byte[length];
            int r = c.bulkTransfer(in, b, length, timeoutMs);
            return r < 0 ? null : java.util.Arrays.copyOf(b, r);
        }
        java.util.function.BooleanSupplier present = () -> true;
        public boolean attached() { return present.getAsBoolean(); }
    }
}
