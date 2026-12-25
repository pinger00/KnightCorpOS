package com.castla.mirror.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessChallengeTest {
    private val phrase = listOf("abeja", "barco", "cielo", "dulce", "faro", "guitarra", "isla", "luna")
    private val words = (phrase + (0 until 80).map { "palabra$it" }).distinct()

    @Test fun challengePresentsAtLeastEightChoicesForEachPassphraseWord() {
        val challenge = AccessChallengeFactory.create("one-time-id", phrase, words, now = 100L)
        assertEquals(8, challenge.choices.size)
        assertTrue(challenge.choices.all { it.size >= 8 && it.distinct().size == it.size })
        assertTrue(challenge.choices.indices.all { phrase[it] in challenge.choices[it] })
    }

    @Test fun repeatedChallengesCannotNarrowAnyCandidateGroup() {
        val first = AccessChallengeFactory.create("first", phrase, words, now = 100L)
        val intersections = first.choices.map { it.toMutableSet() }
        repeat(100) {
            val next = AccessChallengeFactory.create("next-$it", phrase, words.reversed(), now = 100L)
            next.choices.forEachIndexed { index, choices -> intersections[index].retainAll(choices.toSet()) }
        }
        assertEquals(first.choices.map { it.toSet() }, intersections)
        assertTrue(intersections.all { it.size >= 8 })
    }

    @Test fun candidatesDependOnlyOnPublicDictionaryNotAnySecretWord() {
        val pool = (0 until 43).map { "word%02d".format(it) }
        val original = listOf(pool[0]) + pool.takeLast(7)
        val choices = AccessChallengeFactory.create("first", original, pool).choices.first().toSet()
        for (candidate in choices) {
            // Change every other secret word as well as substituting this candidate.
            val alternate = listOf(candidate) + pool.filterNot { it in choices }.take(7)
            val actual = AccessChallengeFactory.create("next", alternate, pool.reversed() + pool).choices.first()
            assertEquals(choices, actual.toSet())
        }
    }

    @Test fun shortFinalDictionaryGroupIsMergedWithoutDroppingWords() {
        val pool = (0 until 19).map { "word%02d".format(it) }
        val phrase = pool.takeLast(8)
        val challenge = AccessChallengeFactory.create("merged", phrase, pool)
        assertTrue(challenge.choices.all { it.size == 11 })
        assertTrue(challenge.choices.all { it.toSet() == pool.drop(8).toSet() })
    }

    @Test fun correctPhraseVerifiesAndExpires() {
        val challenge = AccessChallengeFactory.create("one-time-id", phrase, words, now = 100L)
        assertTrue(challenge.verify(phrase, now = 101L))
        assertFalse(challenge.verify(phrase.reversed(), now = 101L))
        assertFalse(challenge.verify(phrase.dropLast(1), now = 101L))
        assertFalse(challenge.verify(phrase, now = challenge.expiresAt + 1))
    }
}
