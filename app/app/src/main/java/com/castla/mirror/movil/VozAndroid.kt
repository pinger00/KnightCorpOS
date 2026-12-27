package com.castla.mirror.movil

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Audio listo para mandar a la página: PCM de 16 bits, mono. */
class Pcm(val ritmo: Int, val datos: InputStream) {
    /** Quién habla de verdad, para el cartel del voicebox. */
    var de = ""
    fun por(quien: String) = apply { if (de.isEmpty()) de = quien }
}

/** Quien sabe decir una frase. Null: ahora mismo no puede. */
fun interface Voz { fun decir(texto: String, idioma: String, cual: String): Pcm? }

/** La voz que trae el móvil: gratis y casi siempre también sin internet. */
class VozAndroid(private val context: Context) : Voz {
    private var tts: TextToSpeech? = null
    private var lista = false

    @Synchronized override fun decir(texto: String, idioma: String, cual: String): Pcm? {
        motor()?.let { t -> con(t, texto, idioma)?.let { return it } }
        // El motor de serie no puede (algunos móviles traen uno sin español): se prueba con los demás que haya.
        val serie = tts?.defaultEngine
        for (m in tts?.engines.orEmpty().map { it.name }.filter { it != serie }) {
            val t = abrir(m) ?: continue
            val r = con(t, texto, idioma)
            if (r == null) t.shutdown() else { tts?.shutdown(); tts = t; return r }
        }
        return null
    }

    private fun con(t: TextToSpeech, texto: String, idioma: String): Pcm? {
        val es = listOf(Locale("es", "ES"), Locale("es"), Locale("es", "US"))
        val locales = when (idioma) { "ca" -> listOf(Locale("ca", "ES"), Locale("ca")) + es; "en" -> listOf(Locale.UK, Locale.US) + es; else -> es }
        if (locales.none { t.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }) return null
        val f = File.createTempFile("voz", ".wav", context.cacheDir)
        try {
            val id = UUID.randomUUID().toString()
            val fin = CountDownLatch(1)
            var bien = false
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(u: String?) {}
                override fun onDone(u: String?) { if (u == id) { bien = true; fin.countDown() } }
                @Deprecated("Android") override fun onError(u: String?) { if (u == id) fin.countDown() }
                override fun onError(u: String?, codigo: Int) { if (u == id) fin.countDown() }
            })
            if (t.synthesizeToFile(texto, Bundle(), f, id) != TextToSpeech.SUCCESS) return null
            if (!fin.await(20, TimeUnit.SECONDS) || !bien) return null
            return deWav(f.readBytes())
        } finally {
            f.delete()
        }
    }

    @Synchronized fun preparar() { motor() }

    private fun motor(): TextToSpeech? {
        if (lista) return tts
        return abrir(null)?.also { tts = it; lista = true }
    }

    private fun abrir(cual: String?): TextToSpeech? {
        val fin = CountDownLatch(1)
        var estado = TextToSpeech.ERROR
        val t = TextToSpeech(context.applicationContext, { estado = it; fin.countDown() }, cual)
        if (!fin.await(10, TimeUnit.SECONDS) || estado != TextToSpeech.SUCCESS) { t.shutdown(); return null }
        return t
    }

    companion object {
        private fun ByteArray.u16(i: Int) = (this[i].toInt() and 255) or ((this[i + 1].toInt() and 255) shl 8)
        private fun ByteArray.u32(i: Int) = u16(i) or (u16(i + 2) shl 16)

        /** El PCM de un WAV de 16 bits; si es estéreo, solo el canal izquierdo. */
        fun deWav(b: ByteArray): Pcm? {
            if (b.size < 44 || String(b, 0, 4) != "RIFF" || String(b, 8, 4) != "WAVE") return null
            var i = 12; var canales = 1; var ritmo = 0; var bits = 0
            while (i + 8 <= b.size) {
                val nombre = String(b, i, 4); val largo = b.u32(i + 4); val d = i + 8
                if (nombre == "fmt " && d + 16 <= b.size) { canales = b.u16(d + 2); ritmo = b.u32(d + 4); bits = b.u16(d + 14) }
                if (nombre == "data") {
                    if (bits != 16 || ritmo <= 0 || canales !in 1..2) return null
                    // Algunos motores dejan el tamaño a 0 o a -1 al escribir en streaming: hasta el final del fichero.
                    val fin = if (largo <= 0 || d.toLong() + largo > b.size) b.size else d + largo
                    var pcm = b.copyOfRange(d, fin)
                    if (canales == 2) pcm = ByteArray(pcm.size / 4 * 2) { k -> pcm[k / 2 * 4 + k % 2] }
                    return if (pcm.size < 2) null else Pcm(ritmo, ByteArrayInputStream(pcm))
                }
                if (largo < 0) return null
                i = d + largo + (largo and 1)
            }
            return null
        }

        fun aWav(ritmo: Int, pcm: ByteArray): ByteArray {
            val c = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            c.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(ritmo).putInt(ritmo * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size)
            return c.array() + pcm
        }
    }
}
