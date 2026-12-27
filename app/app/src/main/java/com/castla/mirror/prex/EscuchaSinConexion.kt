package com.castla.mirror.prex

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Escucha sin servidor (modo sin conexión). Vosk en el propio móvil con el modelo pequeño en castellano
 * (assets/vosk-es) y la gramática cerrada de [OrdenesSinConexion]: solo se enciende mientras PREX no responde, así no
 * compite con el micrófono de la página. Nada sale del teléfono.
 * */
class EscuchaSinConexion(private val context: Context, private val alOir: (OrdenesSinConexion.Orden) -> Unit) {
    private var model: Model? = null
    private var service: SpeechService? = null
    @Volatile private var quiere = false
    private var cargando = false

    fun start() {
        quiere = true
        val m = model
        if (m == null) {
            if (cargando) return
            cargando = true
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            StorageService.unpack(context, ASSET, "vosk-es", { cargado ->
                cargando = false; model = cargado
                if (quiere) escuchar(cargado)
            }, { e -> cargando = false; Log.w(TAG, "No se pudo cargar el modelo de voz: ${e.message}") })
            return
        }
        if (service == null) escuchar(m)
    }

    private fun escuchar(m: Model) {
        try {
            val rec = Recognizer(m, 16000f, OrdenesSinConexion.GRAMATICA).apply { setWords(true) }
            service = SpeechService(rec, 16000f).also { it.startListening(oyente) }
            Log.i(TAG, "Escuchando órdenes sin conexión")
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo abrir el micrófono: ${e.message}")
        }
    }

    private val oyente = object : RecognitionListener {
        override fun onResult(hypothesis: String) { OrdenesSinConexion.reconoce(hypothesis)?.let(alOir) }
        override fun onFinalResult(hypothesis: String) { OrdenesSinConexion.reconoce(hypothesis)?.let(alOir) }
        override fun onPartialResult(hypothesis: String) {}
        override fun onError(e: Exception) { Log.w(TAG, "Vosk: ${e.message}"); stop() }
        override fun onTimeout() { stop() }
    }

    fun stop() {
        quiere = false
        service?.let { it.stop(); it.shutdown() }
        service = null
    }

    fun close() {
        stop()
        model?.close()
        model = null
    }

    companion object {
        private const val TAG = "SinConexion"
        const val ASSET = "vosk-es"

        /** Las frases fijas con la voz de PREX (assets/sin-conexion, generadas en casa con VoxCPM2). */
        fun decir(context: Context, nombre: String) {
            try {
                val fd = context.assets.openFd("sin-conexion/$nombre.wav")
                MediaPlayer().apply {
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                    fd.close()
                    setOnCompletionListener { it.release() }
                    prepare(); start()
                }
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo decir $nombre: ${e.message}")
            }
        }
    }
}
