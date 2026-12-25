package com.castla.mirror.prex

/** Access phrase layout for the phone screen: numbered, two words per line. */
object PhraseFormat {
    fun numbered(words: List<String>): String =
        words.mapIndexed { i, w -> "${i + 1}. $w" }.chunked(2).joinToString("\n") { it.joinToString("    ") }
}
