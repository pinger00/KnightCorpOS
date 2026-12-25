package com.castla.mirror.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEntryTest {
    private val code = listOf("puente", "quince", "pulsera")

    @Test fun exactWordsInOrderMatch() = assertTrue(VoiceEntry.matches(code, "Puente, quince, pulsera."))

    @Test fun extraWordsAroundAreIgnored() = assertTrue(VoiceEntry.matches(code, "vale: puente quince y pulsera ya"))

    @Test fun oneLetterWrongStillMatches() = assertTrue(VoiceEntry.matches(code, "fuente quince pulsera"))

    @Test fun accentsAndCaseDoNotMatter() = assertTrue(VoiceEntry.matches(listOf("quimica"), "QUÍMICA"))

    @Test fun wrongOrderDoesNotMatch() = assertFalse(VoiceEntry.matches(code, "quince puente pulsera"))

    @Test fun missingWordDoesNotMatch() = assertFalse(VoiceEntry.matches(code, "puente pulsera"))

    @Test fun unrelatedSpeechDoesNotMatch() = assertFalse(VoiceEntry.matches(code, "pon música de los ochenta"))

    @Test fun codeNeverUsesTheDictionaryAndIgnoresThePhrase() {
        val pool = com.castla.mirror.security.AccessPhrase.challengeWordPool()
        val phraseA = pool.take(8)
        val phraseB = pool.takeLast(8)
        repeat(200) {
            val a = VoiceEntry.newCode(pool, phraseA)
            val b = VoiceEntry.newCode(pool, phraseB)
            assertEquals(VoiceEntry.CODE_WORDS, a.size)
            assertEquals(a.size, a.distinct().size)
            // No dictionary word at all: the code says nothing about which words the phrase uses.
            assertTrue((a + b).none { it in pool })
        }
    }

    /** Fuzz: random and hostile transcripts never crash, never take long and rarely match by chance. */
    @Test fun randomTranscriptsAreSafe() {
        val random = java.util.Random(20261011)
        val alphabet = "abcdefghijklmnopqrstuvwxyzáéíóúñç ,.¿?!0123456789🙂\u0000\u200b"
        var accidental = 0
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(400)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            val start = System.nanoTime()
            if (VoiceEntry.matches(code, text)) accidental++
            assert(System.nanoTime() - start < 50_000_000L)
        }
        // Three dictionary words in order by chance in random letters: essentially never.
        assert(accidental == 0) { "accidental matches: $accidental" }
    }

    @Test fun repeatedWordsDoNotHang() {
        val start = System.nanoTime()
        VoiceEntry.matches(code, "puente ".repeat(20_000))
        assert(System.nanoTime() - start < 2_000_000_000L)
    }
}
