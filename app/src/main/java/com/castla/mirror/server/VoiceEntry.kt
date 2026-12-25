package com.castla.mirror.server

import java.security.SecureRandom
import java.text.Normalizer

/**Voice entry for the Tesla browser: the entry screen shows a one-use code of a few words next to
 * the usual tap rounds; reading it aloud near the phone unlocks that same screen. The private
 * phrase is never shown nor spoken. Who reads it does not matter; the voice only picks the driver
 * profile, elsewhere. */
object VoiceEntry {
    const val CODE_WORDS = 3
    private val random = SecureRandom()

    /**
     * Words for the code: Spanish place names, a vocabulary independent of the private phrase.
     * Drawing from the phrase dictionary while excluding the phrase's words leaked them (words
     * never shown over many codes are the private ones). Anything also in the public dictionary is
     * dropped, which depends only on public data.
     *     */
    private val placeWords = """
        alicante almeria avila badajoz barcelona bilbao burgos caceres cadiz castellon ceuta cordoba
        cuenca girona granada guadalajara huelva huesca jaen leon lleida logrono lugo madrid malaga
        melilla murcia ourense oviedo palencia pamplona pontevedra salamanca santander segovia sevilla
        soria tarragona teruel toledo valencia valladolid vitoria zamora zaragoza gijon vigo elche
        cartagena marbella benidorm sitges reus manresa terrassa sabadell badalona mataro igualada
        figueres olot blanes calella tortosa amposta vic ripoll berga solsona tarrega cervera balaguer
        andorra menorca mallorca ibiza tenerife lanzarote fuerteventura canarias asturias galicia
        navarra aragon rioja cantabria duero tajo ebro guadiana segura jucar miño genil pisuerga
    """.trim().split(Regex("\\s+"))

    fun newCode(pool: List<String>, @Suppress("UNUSED_PARAMETER") phrase: List<String>): List<String> {
        val publicDictionary = pool.toSet()
        val candidates = placeWords.distinct().filter { it !in publicDictionary && it.length >= 4 }
        // Too few words to make a code that cannot be guessed: no voice entry, tapping still works.
        if (candidates.size < 64) return emptyList()
        val chosen = mutableListOf<String>()
        while (chosen.size < CODE_WORDS) {
            val word = candidates[random.nextInt(candidates.size)]
            if (word !in chosen) chosen += word
        }
        return chosen
    }

    fun normalize(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }

    /**
     * True when the code's words appear in order in what Whisper heard, each one exactly or with
     * one letter wrong (two for long words): a bad transcription must not lock the driver out.
     *     */
    fun matches(code: List<String>, heard: String): Boolean {
        val words = normalize(heard)
        var from = 0
        for (target in code) {
            val tolerance = if (target.length >= 7) 2 else 1
            val at = (from until words.size).firstOrNull { distance(words[it], target) <= tolerance } ?: return false
            from = at + 1
        }
        return true
    }

    internal fun distance(a: String, b: String): Int {
        val row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var previous = row[0]
            row[0] = i
            for (j in 1..b.length) {
                val saved = row[j]
                row[j] = minOf(row[j] + 1, row[j - 1] + 1, previous + if (a[i - 1] == b[j - 1]) 0 else 1)
                previous = saved
            }
        }
        return row[b.length]
    }
}

/**
 * Connects the voicebox (which already listens and transcribes with PREX's Whisper) with the
 * server that owns the Tesla entry challenges. Only one cast server runs at a time.
 */
object VoiceEntryBridge {
    @Volatile var server: MirrorServer? = null

    fun pending(): Boolean = server?.hasPendingVoiceEntry() == true

    fun attempt(heard: String): Boolean = server?.voiceAttempt(heard) == true
}
