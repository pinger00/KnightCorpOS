package com.castla.mirror.prex

import org.junit.Assert.assertEquals
import org.junit.Test

class PhraseFormatTest {
    @Test fun numbersWordsInOrderTwoPerLine() {
        assertEquals("1. a    2. b\n3. c", PhraseFormat.numbered(listOf("a", "b", "c")))
    }
}
