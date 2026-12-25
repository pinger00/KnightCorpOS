package com.castla.mirror.server

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections

data class AccessChallenge(val id: String, val choices: List<List<String>>, val expectedWords: List<String>, val expiresAt: Long) {
    fun verify(answers: List<String>, now: Long = System.currentTimeMillis()): Boolean {
        if (now > expiresAt || answers.size != expectedWords.size) return false
        var matches = true
        expectedWords.indices.forEach { index ->
            val wordMatches = MessageDigest.isEqual(
                answers[index].toByteArray(StandardCharsets.UTF_8),
                expectedWords[index].toByteArray(StandardCharsets.UTF_8)
            )
            matches = wordMatches and matches
        }
        return matches
    }
}

object AccessChallengeFactory {
    const val WORD_COUNT = 8
    const val CHOICES_PER_WORD = 8
    const val LIFETIME_MS = 90_000L
    private val random = SecureRandom()

    fun create(id: String, phrase: List<String>, wordPool: List<String>, now: Long = System.currentTimeMillis()): AccessChallenge {
        require(phrase.size == WORD_COUNT && phrase.distinct().size == WORD_COUNT)
        val dictionary = wordPool.distinct().sorted()
        require(dictionary.size >= CHOICES_PER_WORD && dictionary.all { it.isNotBlank() })
        require(dictionary.containsAll(phrase))
        // Membership must depend ONLY on this public dictionary. Fresh random
        // decoys leak the phrase when an observer intersects several challenges.
        // Keep the dictionary stable between releases to preserve these groups.
        val groups = dictionary.chunked(CHOICES_PER_WORD).map { it.toMutableList() }.toMutableList()
        if (groups.size > 1 && groups.last().size < CHOICES_PER_WORD) {
            val remainder = groups.removeAt(groups.lastIndex)
            groups.last().addAll(remainder)
        }
        val groupByWord = groups.flatMap { group -> group.map { it to group } }.toMap()
        val choices = phrase.map { target ->
            val selected = groupByWord.getValue(target).toMutableList()
            Collections.shuffle(selected, random)
            selected
        }
        return AccessChallenge(id, choices, phrase.toList(), now + LIFETIME_MS)
    }
}
