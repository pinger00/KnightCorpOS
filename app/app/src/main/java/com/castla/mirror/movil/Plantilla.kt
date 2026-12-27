package com.castla.mirror.movil

/** La página del servidor lleva variables de Jinja; aquí no hay Jinja y las rellena esto. Falla si aparece una nueva. */
object Plantilla {
    fun idioma(telefono: String) = when (telefono) { "ca" -> "ca"; "es", "gl", "eu" -> "es"; else -> "en" }

    fun rellenar(html: String, idioma: String): String {
        val si = Regex("\\{% if casa_en %\\}(.*?)\\{% endif %\\}")
        val t = si.replace(html) { m ->
            // Los textos de Guardián no van en esta versión.
            if (idioma == "en" && "/guardian/" !in m.groupValues[1]) m.groupValues[1] else ""
        }
        val hecho = VARIABLE.replace(t) { m ->
            val v = m.groupValues[1]
            when {
                "INICIANT SISTEMES" in v -> when (idioma) { "ca" -> "INICIANT SISTEMES"; "en" -> "STARTING SYSTEMS"; else -> "INICIANDO SISTEMAS" }
                v.trim().startsWith("default_language") -> idioma
                v.trim().startsWith("nombre_asistente") -> "\"PREX\""
                else -> error("variable sin rellenar: ${v.trim().take(40)}")
            }
        }
        check("{%" !in hecho) { "bloque sin rellenar" }
        return hecho
    }

    // Llaves dobles, con diccionarios dentro ({{ {…}.get(…) }}).
    private val VARIABLE = Regex("\\{\\{(.*?)\\}\\}(?!\\})")
}
