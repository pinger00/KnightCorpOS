package ai.flow.android.can;

import ai.flow.app.R;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/** Local, read-only warning from the EPAS observations in the Panda recording session. */
public final class SteeringExitAudio {
    private static final String TAG = "SteeringExitAudio";
    private static final long MAX_GAP_MS = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable watchdog = this::checkExpiry;
    private final SoundPool pool;
    private final AudioManager audioManager;
    private final int clip;
    private int scanner, scannerStream;   // Escáner al entrar la EPAS en activo; el pitido de salida lo corta
    private volatile boolean loaded;

    private boolean active;
    private boolean exitSoundStarted;
    private long lastActiveAt;

    public SteeringExitAudio(Context context) {
        audioManager = context.getSystemService(AudioManager.class);
        SoundPool player = null;
        int sample = 0;
        try {
            player = new SoundPool.Builder()
                    .setMaxStreams(2)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .build();
            player.setOnLoadCompleteListener((soundPool, id, status) -> {
                loaded = status == 0;
                if (!loaded) Log.w(TAG, "No se pudo cargar el aviso de dirección");
            });
            sample = player.load(context, R.raw.steering_disengage, 1);
            scanner = player.load(context, R.raw.nap_escaner, 1);
        } catch (RuntimeException error) {
            if (player != null) player.release();
            player = null;
            Log.w(TAG, "No se pudo preparar el aviso de dirección", error);
        }
        pool = player;
        clip = sample;
    }

    /** True once Android has accepted playback for this inactive period. */
    synchronized boolean observe(byte[] epas) {
        long now = SystemClock.elapsedRealtime();
        if (active && now - lastActiveAt >= MAX_GAP_MS) endActivePeriod();
        if (((epas[6] & 0xff) >>> 5) == 2) {
            if (!active) { main.postDelayed(watchdog, MAX_GAP_MS); playScanner(); NapVoice v = NapVoice.peek(); if (v != null) v.say("activa", 1350); }
            active = true;
            lastActiveAt = now;
            exitSoundStarted = false;
        } else if (active) {
            endActivePeriod();
        }
        return exitSoundStarted;
    }

    private synchronized void checkExpiry() {
        if (!active) return;
        long remaining = MAX_GAP_MS - (SystemClock.elapsedRealtime() - lastActiveAt);
        if (remaining > 0) main.postDelayed(watchdog, remaining);
        else endActivePeriod();
    }

    synchronized void endSession() {
        if (active) endActivePeriod();
        exitSoundStarted = false;
    }

    private void playScanner() {
        try { if (loaded && pool != null && scanner != 0) scannerStream = pool.play(scanner, 0.8f, 0.8f, 1, 0, 1f); }
        catch (RuntimeException error) { Log.w(TAG, "Error en la salida de audio", error); }
    }

    private void endActivePeriod() {
        active = false;
        try { if (pool != null && scannerStream != 0) pool.stop(scannerStream); } catch (RuntimeException ignored) {}
        scannerStream = 0;
        NapVoice v = NapVoice.peek();
        if (v != null) { v.cancel(); v.say("suelta", 600); }
        main.removeCallbacks(watchdog);
        exitSoundStarted = playNotice();
    }

    /** Playback acceptance for the read-only USB shadow session. */
    public boolean playNotice() {
        try {
            if (loaded && pool != null) {
                boolean started = pool.play(clip, 1f, 1f, 1, 0, 1f) != 0;
                return started && audioManager != null
                        && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
                        && !audioManager.isStreamMute(AudioManager.STREAM_MUSIC);
            }
        } catch (RuntimeException error) {
            Log.w(TAG, "Error en la salida de audio", error);
        }
        Log.w(TAG, "No se pudo reproducir el aviso de dirección");
        return false;
    }
}
