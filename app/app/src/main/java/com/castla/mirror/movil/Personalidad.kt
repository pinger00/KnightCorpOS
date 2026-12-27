package com.castla.mirror.movil

import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Quién habla: assets/movil/personalidad.json. El coche y su historia los pone cada dueño; si no, cuenta la de la Forja. */
class Personalidad(json: String) {
    private val textos = JSONObject(json)

    fun instrucciones(perfil: String, idioma: String, conductor: String, coche: String = "", ordenes: Boolean = false, ahora: LocalDateTime = LocalDateTime.now(),
                      cual: String = "", historia: String = ""): String {
        val perfiles = textos.getJSONObject("perfiles")
        val quien = if (perfiles.has(perfil)) perfil else "prex"
        val idiomas = textos.getJSONObject("idioma")
        val base = (perfiles.getString(quien) + textos.getString("comun") + idiomas.optString(idioma).ifEmpty { idiomas.getString("es") })
            .replace("{conductor}", conductor.ifEmpty { "quien conduce" })
            .replace("{coche}", cual.ifEmpty { "un Tesla" })
            .replace("{historia}", historia.ifEmpty { textos.getJSONObject("forja").getString(quien) })
        // Al final manda: lo que de verdad sabe y puede en esta versión.
        return base + (if (coche.isEmpty()) LIMITES else CON_DATOS.replace("{coche}", coche)) + (if (ordenes) ORDENES else "") + "\nAhora son: " + ahora.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale("es")))
    }

    companion object {
        /** Las voces de OpenAI tienden al inglés o al español de América: hay que pedírselo con detalle. */
        const val ACENTO = """
# ACENTO (muy importante)
Habla SIEMPRE en castellano de España, como un locutor nacido y criado en Madrid. Mantén ese acento de la primera a la última palabra.
Distingue la zeta: «z» y «c» ante e, i se dicen como la «th» inglesa de «think» («gracias» = «graZias», «cinco» = «Zinco», «hacer» = «haZer», «velocidad» = «veloZidad»). Nunca seseo.
La «s» es firme, sin aspirarla. La «j» y la «g» ante e, i son fuertes, de garganta («coger», «gente», «viaje»). La «d» final es suave.
Entonación sobria de España: nada de acento mexicano, colombiano, argentino ni neutro latino, y nada de acento inglés.
"""
        /** Con las órdenes encendidas. Hacerlas las hace la app; aquí solo se propone. */
        const val ORDENES = """
# ÓRDENES AL COCHE (manda sobre lo anterior)
Las órdenes claras las hace la app antes de que te llegue la frase. Si una frase te llega a ti, NO se ha hecho nada: no digas nunca que has cerrado, encendido, apagado, puesto o parado algo.
Si tienes herramientas y crees que te PIDE una de ellas, úsala sin decir nada: la app le preguntará antes de hacerla. No la uses si solo lo comenta, lo pregunta o cuenta lo que hace él.
Para lo que no esté en tus herramientas (abrir puertas, maleteros, ventanillas…), di que en esta versión no se puede.
"""
        /** Lo mismo, cuando el móvil sí sabe algo del coche (Tessie, OBD o PrexPilot). */
        const val CON_DATOS = """

# ESTA VERSIÓN (manda sobre todo lo anterior)
Vives en el móvil de quien conduce. Del coche sabes SOLO lo que pone aquí, y puedes contarlo con naturalidad si te lo preguntan; no lo recites sin venir a cuento:
AHORA EN EL COCHE: {coche}
Si te preguntan otro dato del coche, di en una frase que en esta versión no lo tienes. No tienes música ni búsqueda en internet.
No tienes ninguna herramienta: no puedes mandar nada al coche ni a PrexPilot. No digas que haces, abres, enciendes, buscas, apuntas o avisas.
Nunca conduces tú. No inventes datos, tráfico, tiempo ni noticias.
Tus respuestas se leen en voz alta: sin listas, sin Markdown y sin emojis.
"""
        const val LIMITES = """

# ESTA VERSIÓN (manda sobre todo lo anterior)
Vives en el móvil de quien conduce. No te llega NINGÚN dato del coche, y no tienes música ni búsqueda en internet.
No tienes ninguna herramienta. No digas que haces, buscas, apuntas, avisas o mandas algo, porque no puedes.
Si te piden un dato o una acción del coche, di en una frase que en esta versión todavía no lo tienes, y sigue la charla.
Nunca conduces tú. No inventes batería, velocidad, tráfico, tiempo ni noticias.
Tus respuestas se leen en voz alta: sin listas, sin Markdown y sin emojis.
"""
    }
}
