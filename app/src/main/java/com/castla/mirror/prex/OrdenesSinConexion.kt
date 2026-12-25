package com.castla.mirror.prex

import org.json.JSONObject

/**
 * Órdenes que la app entiende sin servidor (modo sin conexión). Vosk en el móvil con una gramática cerrada; aquí
 * solo la regla para aceptar un resultado, sin Android.
 *
 * Medido con las 1.250 grabaciones reales del coche (prex/evals/vosk-prepara): frase entera de la gramática y
 * todas las palabras con confianza ≥ 0,95 → 3 de 4 «prepara auto» reales y 0 falsos disparos en 1.212 frases.
 * «despierta …» daba falsos disparos y «autopiloto» no está en el vocabulario del modelo pequeño: fuera.
 * */
object OrdenesSinConexion {
    /** Las órdenes de los botones del voicebox, medidas con la misma prueba (evals/vosk-prepara/evaluar_ordenes.py,
     *  ordenes.json): 0 falsos disparos en 1.219 frases reales salvo un «pon música». Los cambios de perfil («cambia a
     *  KITT») no pasaban el umbral: siguen con ALT + OIL PRESS. */
    enum class Orden(vararg val frases: String) {
        PREPARA_AUTO("prepara auto", "prepara el auto", "prepara modo auto", "prepara el modo auto"),
        PERSECUCION("modo persecución", "activa persecución", "activa el modo persecución"),
        NORMAL("modo normal", "vuelve al modo normal"),
        TURBINA_ON("enciende la turbina", "enciende turbina"),
        TURBINA_OFF("apaga la turbina", "apaga turbina"),
        ESCANER("activa el escáner", "enciende el escáner", "activa el radar", "enciende el radar"),
        MUSICA_ON("pon la música", "pon música"),
        MUSICA_OFF("para la música", "quita la música", "apaga la música"),
    }

    val FRASES: Map<String, Orden> = Orden.values().flatMap { o -> o.frases.map { it to o } }.toMap()

    /** El botón del voicebox de cada orden y el estado que debe quedar (null = pulsarlo sin más). */
    fun boton(orden: Orden): Pair<String, Boolean?>? = when (orden) {
        Orden.PREPARA_AUTO -> null
        Orden.PERSECUCION -> "btn-pursuit" to true
        Orden.NORMAL -> "btn-normal-cruise" to true
        Orden.TURBINA_ON -> "btn-fuel" to true
        Orden.TURBINA_OFF -> "btn-fuel" to false
        Orden.ESCANER -> "btn-radar" to null
        Orden.MUSICA_ON -> "btn-mpi" to true
        Orden.MUSICA_OFF -> "btn-mpi" to false
    }

    /** JavaScript que pulsa el botón solo si hace falta (encender lo encendido lo apagaría). */
    fun pulsar(orden: Orden): String? = boton(orden)?.let { (id, quiere) ->
        "(function(){var b=document.getElementById('$id');if(!b)return;" +
            (if (quiere == null) "" else "if(b.classList.contains('active')===$quiere)return;") + "b.click();})()"
    }
    const val CONFIANZA_MIN = 0.95

    /** La gramática para el reconocedor: las frases y «[unk]» para todo lo demás. */
    val GRAMATICA: String = (FRASES.keys + "[unk]").joinToString(",", "[", "]") { "\"$it\"" }

    /** Un resultado de Vosk (JSON con text y result[].conf) → la orden, o null si no es una de las nuestras o duda. */
    fun reconoce(json: String): Orden? = try {
        val o = JSONObject(json)
        val texto = o.optString("text").trim()
        val palabras = o.optJSONArray("result")
        val orden = FRASES[texto]
        if (orden == null || palabras == null || palabras.length() == 0) null
        else {
            var min = 1.0
            for (i in 0 until palabras.length()) min = minOf(min, palabras.getJSONObject(i).optDouble("conf", 0.0))
            if (min >= CONFIANZA_MIN) orden else null
        }
    } catch (e: Exception) {
        null
    }
}
