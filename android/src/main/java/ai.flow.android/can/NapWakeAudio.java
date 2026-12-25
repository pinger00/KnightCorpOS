package ai.flow.android.can;

import ai.flow.app.R;
import ai.flow.common.nap.NapWake;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Sonidos cortos del despertar, offline y por el altavoz del P30. Provisionales hasta el paso 6:
 *  despierta = engage de openpilot (0,66 s); listo = el mismo dos veces; no se pudo despertar = refuse (0,87 s).
 *  Dormirse no suena. La activación de verdad (escáner) y la desactivación (pitido de NAP) van aparte. */
public final class NapWakeAudio {
    private static final String TAG = "NapWakeAudio";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SoundPool pool;
    private final int wake, fail, aviso, urgente, soltando, frena;

    public NapWakeAudio(Context context) {
        SoundPool p = null; int w = 0, f = 0, a = 0, u = 0, so = 0, fr = 0;
        try {
            p = new SoundPool.Builder().setMaxStreams(3)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .build();
            w = p.load(context, R.raw.nap_despierta, 1);
            f = p.load(context, R.raw.nap_fallo, 1);
            a = p.load(context, R.raw.nap_aviso, 1);
            u = p.load(context, R.raw.nap_aviso_urgente, 1);
            so = p.load(context, R.raw.nap_soltando, 1);
            fr = p.load(context, R.raw.nap_frena, 1);
        } catch (RuntimeException e) {
            if (p != null) p.release();
            p = null;
            Log.w(TAG, "No se pudieron preparar los sonidos del despertar", e);
        }
        pool = p; wake = w; fail = f; aviso = a; urgente = u; soltando = so; frena = fr;
    }

    private static void say(String m, long delayMs) { NapVoice v = NapVoice.peek(); if (v != null) v.say(m, delayMs); }

    public void event(int ev) {
        if (ev == ai.flow.common.nap.NapLoop.EV_RECHAZO) { String m = ai.flow.common.nap.NapLoop.rechazoVoz(); say(m != null ? m : "noconduce", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CAL_CALIBRANDO) { say("calibra", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CRUCERO_PARA) { say("crucero_para", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CRUCERO_ON) { say("crucero_on", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CRUCERO_OFF) { say("crucero_off", 0); return; }
        // Batería baja solo con la voz, sin pitido.
        if (ev == ai.flow.common.ChargeWatch.EV_BATERIA) { say("bateria", 0); return; }
        if (ev == ai.flow.common.ChargeWatch.EV_BATERIA_CASI) { say("bateria_casi", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CAL_LISTA) { say("lista", 0); return; }
        // Centrado, solo voz (no es urgente).
        if (ev == ai.flow.common.nap.NapLoop.EV_DESCENTRADO) { say("descentrado", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_DESCENTRADO_AUTO) { say("descentrado_auto", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_VOLANTE_LISTO) { say("volante_listo", 0); return; }
        if (ev == ai.flow.common.nap.NapLoop.EV_CAL_MAL) { say("colocada", 0); return; }
        if (pool == null) return;
        try {
            if (ev == NapWake.EV_DESPIERTA) pool.play(wake, 1f, 1f, 1, 0, 1f);
            else if (ev == NapWake.EV_LISTO) { pool.play(wake, 1f, 1f, 1, 0, 1f); main.postDelayed(() -> pool.play(wake, 1f, 1f, 1, 0, 1f), 750); }
            else if (ev == NapWake.EV_NO_LISTO) pool.play(fail, 1f, 1f, 1, 0, 1f);
            // Sonidos de NAP: aviso (prompt), urgente (prompt_distracted), soltando (warning_soft, como NAP en
            // softDisable). Soltar por calor ya suena por «soltando». A los 30 s sin manos solo pantalla.
            else if (ev == ai.flow.common.nap.NapThermal.EV_AVISO_CALOR || ev == ai.flow.common.nap.NapThermal.EV_AVISO_PLANES
                    || ev == ai.flow.common.nap.NapHands.EV_MANOS_VOZ) {
                pool.play(aviso, 1f, 1f, 1, 0, 1f);   // prompt 1,5 s; después la frase
                say(ev == ai.flow.common.nap.NapThermal.EV_AVISO_CALOR ? "calor" : ev == ai.flow.common.nap.NapThermal.EV_AVISO_PLANES ? "lento" : "manos", 1600);
            }
            // (tapada en parte por el retrovisor): a los 30 s sin manos, además de la pantalla, el mismo aviso
            // (prompt) más bajo y sin frase.
            else if (ev == ai.flow.common.nap.NapHands.EV_MANOS_PANTALLA) pool.play(aviso, 0.6f, 0.6f, 1, 0, 1f);
            else if (ev == ai.flow.common.nap.NapHands.EV_MANOS_BAJA) { pool.play(urgente, 1f, 1f, 1, 0, 1f); say("baja", 1000); }
            // Hay CAN pero el móvil no carga (TrialThermalGuard). El P30 no carga con la panda directa: sin voz ni pitido en
            // cada viaje; queda el aviso en pantalla y avisan los de batería al 10 % y al 5 %.
            else if (ev == ai.flow.common.ChargeWatch.EV_SIN_CARGA) { /* solo pantalla */ }
            // La dirección no obedece. La frase va aquí: si la EPAS nunca llegó a ACTIVE, SteeringExitAudio no la dice.
            else if (ev == ai.flow.common.nap.NapLoop.EV_SIN_DIRECCION) { pool.play(urgente, 1f, 1f, 2, 0, 1f); say("suelta", 1000); }
            else if (ev == ai.flow.common.nap.NapLoop.EV_SOLTANDO) pool.play(soltando, 1f, 1f, 2, 0, 1f);
            // Crucero adaptativo, «frena tú». Pitidos rápidos y agudos (2,6/3,2 kHz), distintos de todos los demás. Tras
            // el sonido, la palabra.
            else if (ev == ai.flow.common.nap.NapLoop.EV_FRENA) { pool.play(frena, 1f, 1f, 3, 0, 1f); say("frena", 1000); }
        } catch (RuntimeException e) { Log.w(TAG, "Error en la salida de audio", e); }
    }
}
