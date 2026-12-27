package com.castla.mirror.movil

/** Parte en frases el texto que va llegando, para empezar a hablar sin esperar a la respuesta entera. */
class Frases {
    private val b = StringBuilder()
    private val todo = StringBuilder()

    /** La respuesta completa, tal como se ha dicho. */
    val respuesta: String get() = todo.toString().trim()

    fun anadir(trozo: String): List<String> {
        b.append(trozo)
        val salen = mutableListOf<String>()
        while (true) {
            val c = corte() ?: break
            emitir(b.substring(0, c))?.let(salen::add)
            b.delete(0, c)
        }
        return salen
    }

    fun final(): String? = emitir(b.toString()).also { b.setLength(0) }

    /** Fin de frase seguido de espacio; las muy cortas («Sí.») van con la siguiente. */
    private fun corte(): Int? {
        for (i in 0 until b.length - 1) {
            if (b[i] !in ".!?…\n" || !b[i + 1].isWhitespace()) continue
            if (i + 1 >= MINIMO) return i + 1
        }
        return null
    }

    private fun emitir(x: String): String? {
        val limpia = limpiar(x)
        if (limpia.none { it.isLetterOrDigit() }) return null
        todo.append(limpia).append(' ')
        return limpia
    }

    companion object {
        private const val MINIMO = 25
        private val MARCAS = Regex("[*_`#>|]+")
        private val EMOJI = Regex("[\\p{So}\\x{FE0F}\\x{200D}\\x{1F000}-\\x{1FAFF}]")
        private val ESPACIOS = Regex("\\s+")

        /** Lo que no se lee en voz alta: marcas de Markdown y emojis. */
        fun limpiar(x: String) = x.replace(MARCAS, "").replace(EMOJI, "").replace(ESPACIOS, " ").trim()
    }
}
