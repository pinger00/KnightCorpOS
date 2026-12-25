package ai.flow.android.can;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.File;
import java.nio.file.Files;

/** Frases con la voz del perfil (punto 4). El conductor: todo offline en PrexPilot, por el altavoz del P30; la
 *  frase es complementaria: va DESPUÉS del sonido (escáner, pitido, aviso) y nunca lo sustituye ni lo retrasa.
 *  Perfil en /sdcard/flowpilot/perfil-voz (prex, kitt o karr; por defecto prex), se lee al abrir la app. Sin
 *  perfil «nada»: sin frases. Una frase nueva cancela la que estuviera pendiente. */
public final class NapVoice {
    private static final String TAG = "NapVoice";
    public static final String[] MOMENTOS = {"activa", "suelta", "manos", "baja", "calor", "lento", "carga", "calibra", "lista", "colocada", "panda", "marcha", "puerta", "crucero", "direccion", "fuerza", "noconduce", "crucero_para", "crucero_on", "crucero_off", "frena", "bateria", "bateria_casi", "descentrado", "descentrado_auto", "volante_listo"};
    private static volatile NapVoice instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SoundPool pool;
    private final int[] ids = new int[MOMENTOS.length];
    private Runnable pending;
    private int stream;
    public final String perfil;

    public static synchronized NapVoice get(Context c) { if (instance == null) instance = new NapVoice(c.getApplicationContext()); return instance; }
    public static NapVoice peek() { return instance; }

    /** La app de PREX manda el perfil activo; se guarda (sirve al abrir la próxima vez) y se cambia la voz ya. */
    public static void cambiar(Context c, String p) {
        NapVoice viejo;
        synchronized (NapVoice.class) {
            if (instance != null && instance.perfil.equals(p)) return;
            try { Files.write(new File("/sdcard/flowpilot/perfil-voz").toPath(), p.getBytes()); }
            catch (Exception e) { Log.w(TAG, "No guardo el perfil", e); }
            viejo = instance;
            instance = new NapVoice(c.getApplicationContext());
        }
        System.out.println("PREXNAPCONTROL voz: perfil " + p + " (app de PREX)");
        if (viejo != null) { viejo.cancel(); if (viejo.pool != null) viejo.pool.release(); }
    }

    private NapVoice(Context context) {
        String p = "prex";
        try { p = new String(Files.readAllBytes(new File("/sdcard/flowpilot/perfil-voz").toPath())).trim().toLowerCase(java.util.Locale.ROOT); }
        catch (Exception ignored) {}
        if (!p.equals("kitt") && !p.equals("karr") && !p.equals("prex")) p = p.equals("nada") ? "nada" : "prex";
        perfil = p;
        // La misma lengua que los textos: un móvil en catalán oye las castellanas, y uno en francés las inglesas.
        android.content.res.Configuration lengua = new android.content.res.Configuration(context.getResources().getConfiguration());
        lengua.setLocale(new java.util.Locale(ai.flow.common.Idioma.ACTUAL));
        context = context.createConfigurationContext(lengua);
        SoundPool sp = null;
        if (!p.equals("nada")) try {
            sp = new SoundPool.Builder().setMaxStreams(1)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
            for (int i = 0; i < MOMENTOS.length; i++) {
                int res = context.getResources().getIdentifier("voz_" + p + "_" + MOMENTOS[i], "raw", context.getPackageName());
                ids[i] = res == 0 ? 0 : sp.load(context, res, 1);
            }
        } catch (RuntimeException e) { if (sp != null) sp.release(); sp = null; Log.w(TAG, "Sin frases", e); }
        pool = sp;
    }

    /** Dice la frase del momento dentro de delayMs (lo que dura el sonido que va delante). */
    public synchronized void say(String momento, long delayMs) {
        if (pool == null) return;
        int k = java.util.Arrays.asList(MOMENTOS).indexOf(momento);
        if (k < 0 || ids[k] == 0) return;
        if (pending != null) main.removeCallbacks(pending);
        final int id = ids[k];
        pending = () -> {
            synchronized (NapVoice.this) {
                pending = null;
                try { if (stream != 0) pool.stop(stream); stream = pool.play(id, 1f, 1f, 1, 0, 1f); }
                catch (RuntimeException e) { Log.w(TAG, "Error en la salida de audio", e); }
            }
        };
        main.postDelayed(pending, delayMs);
    }

    /** Corta la frase pendiente o sonando (p. ej. «activa» si ya se soltó). */
    public synchronized void cancel() {
        if (pending != null) { main.removeCallbacks(pending); pending = null; }
        try { if (pool != null && stream != 0) pool.stop(stream); } catch (RuntimeException ignored) {}
        stream = 0;
    }
}
