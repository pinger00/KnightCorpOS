package com.castla.mirror.prex

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Los dos idiomas tienen los mismos textos, con los mismos huecos, y cada teléfono recibe el suyo. */
class IdiomasTest {
    private fun textos(carpeta: String): Map<String, List<String>> {
        val xml = File("src/main/res/$carpeta/strings_prex.xml").readText()
        return Regex("<string name=\"(\\w+)\">(.*?)</string>").findAll(xml)
            .associate { m -> m.groupValues[1] to Regex("%\\d\\$[ds]").findAll(m.groupValues[2]).map { it.value }.sorted().toList() }
    }

    @Test fun `mismos textos y mismos huecos`() {
        assertEquals(textos("values-es"), textos("values"))
    }

    @Test fun `idioma del telefono`() {
        fun de(i: String) = Idioma.de("es", "en", i)
        assertEquals(listOf("es", "es", "en", "en", "en"), listOf("es", "ca", "it", "en", "de").map(::de))
    }
}
