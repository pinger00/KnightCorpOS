package com.castla.mirror.prex

import java.util.Locale

/**
 * Los mensajes que nacen en el código, en el idioma del teléfono. Lo demás está en res/values (inglés) y values-es.
 * Español también para catalán, gallego y vasco; para el resto de idiomas, inglés.
 */
object Idioma {
    fun de(es: String, en: String, idioma: String = Locale.getDefault().language): String = when (idioma) {
        "es", "ca", "gl", "eu" -> es
        else -> en
    }
}
