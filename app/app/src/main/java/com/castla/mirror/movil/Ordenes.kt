package com.castla.mirror.movil

import java.text.Normalizer

/** Lo único que esta app puede pedirle al coche. No está abrir: ni puertas, ni maleteros, ni ventanillas, ni puerto de carga. */
enum class Accion(val comando: String) {
    CLIMA_ON("start_climate"), CLIMA_OFF("stop_climate"), TEMPERATURA("set_temperatures"),
    CARGA_ON("start_charging"), CARGA_OFF("stop_charging"), LIMITE("set_charge_limit"), CERRAR("lock")
}

data class Orden(val accion: Accion, val valor: Double? = null) {
    val valida get() = when (accion) {
        Accion.TEMPERATURA -> valor != null && valor in 15.0..28.0
        Accion.LIMITE -> valor != null && valor in 50.0..100.0
        else -> true
    }
    val parametros get() = when (accion) {
        Accion.TEMPERATURA -> mapOf("temperature" to numero(valor!!))
        Accion.LIMITE -> mapOf("percent" to numero(valor!!))
        else -> emptyMap()
    }
    companion object { fun numero(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString() }
}

/**
 * Decide si una frase es una orden al coche. Aquí no hay modelo: son las reglas de PREX (physical_action_requested), afinadas
 * con frases reales. Una orden [Clara] se hace; en una [Dudosa] se pregunta antes. Lo demás es charla.
 */
object Ordenes {
    sealed class Lectura
    data class Clara(val ordenes: List<Orden>, val noPuedo: Boolean = false) : Lectura()
    data class Dudosa(val ordenes: List<Orden>) : Lectura()
    /** Pide algo que esta app no hace (abrir, ventanillas…): se dice, sin dejar que nadie finja haberlo hecho. */
    object NoPuedo : Lectura()
    /** Un número fuera de lo que admite el coche. */
    data class FueraDeRango(val accion: Accion) : Lectura()
    object Charla : Lectura()

    /** [anterior] es lo último que ha dicho el voicebox: los altavoces del coche pueden volver a entrar por el micrófono. */
    fun leer(texto: String, anterior: String = ""): Lectura {
        val frases = Regex("[^.!?…;\\n]+[.!?…;\\n]*").findAll(numeros(plano(texto))).map { it.value.trim() }.filter { f -> f.any(Char::isLetterOrDigit) }.toList()
        val hechas = ArrayList<Orden>(); var noPuedo = false; var ultima = -1; var primera = -1
        frases.forEachIndexed { i, f ->
            val o = deFrase(f) ?: return@forEachIndexed
            if (primera < 0) primera = i
            ultima = i
            for (x in o) if (x.accion == null) noPuedo = true else hechas += Orden(x.accion, x.valor)
            if (o.any { it.accion == Accion.TEMPERATURA && it.enciende }) hechas += Orden(Accion.CLIMA_ON)
        }
        if (ultima < 0) return Charla
        hechas.firstOrNull { !it.valida }?.let { return FueraDeRango(it.accion) }
        val ordenes = hechas.distinct()
        if (ordenes.isEmpty()) return NoPuedo
        val antes = frases.take(primera)
        val despues = frases.drop(ultima + 1)
        val claro = despues.all { CORTESIA.matches(palabras(it)) } && ordenes.map { it.accion.grupo() }.let { it.size == it.toSet().size } &&
            frases.subList(primera, ultima + 1).all { f -> deFrase(f)?.none { it.duda } == true } &&
            antes.sumOf { palabras(it).split(' ').size } <= 20 && antes.none { CONTANDO.containsMatchIn(it) } &&
            QUOTES.none { it in texto } && !esEco(frases[ultima], anterior)
        return if (claro) Clara(ordenes, noPuedo) else Dudosa(ordenes)
    }

    /** ¿Merece la pena que el modelo pueda proponer una orden? Solo si se habla de eso y nadie ha dicho que no. */
    fun puedeSerlo(texto: String) = plano(texto).let { TEMA.containsMatchIn(it) && !NEGADA.containsMatchIn(it) }

    /** Solo un sí sin nada más confirma. */
    fun esSi(t: String) = SI.matches(palabras(plano(t)))
    fun esNo(t: String) = NO.matches(palabras(plano(t)))

    /** El modelo a veces dice que ha hecho algo. Nunca lo ha hecho él. */
    fun presumeDeHaberlo(frase: String) = plano(frase).let { p -> HECHO.containsMatchIn(p) && COSA.containsMatchIn(p) && !Regex("\\b(?:no|not|has|habeis|you)\\b").containsMatchIn(p) }

    // --- Una frase -------------------------------------------------------------------------------------------------

    private class Parte(val accion: Accion?, val valor: Double? = null, val enciende: Boolean = false, val duda: Boolean = false)

    private fun deFrase(f: String): List<Parte>? {
        deTrozo(f)?.let { return listOf(it) }
        // «Para la carga y abre el puerto de carga»
        val t = f.split(Regex("\\s+(?:y|i|and)\\s+"))
        if (t.size != 2) return null
        val r = t.map { deTrozo(it) ?: return null }
        return r
    }

    private fun deTrozo(f: String): Parte? {
        if (NEGADA.containsMatchIn(f)) return null
        if (('?' in f || '¿' in f) && !PUEDES.containsMatchIn(f)) return null
        var v = palabras(f)
        v = v.replace(ENTRADA, "")
        v = v.replace(Regex("^(?:puedes|podrias|quiero que|necesito que|pots|podries|(?:can|could) you|please|he dicho|te he dicho|digo) "), "")
        v = v.replace(ENTRADA, "").replace(Regex(" (?:por favor|ahora|ahora mismo|ya|si us plau|ara|please|now|prex|kitt|karr|gracias|venga|anda)$"), "")
        v = v.replace(Regex("\\b(?:el|la|las|los|l|les|els|the) "), "")
        for ((r, a) in CLARAS) {
            val m = r.matchEntire(v) ?: continue
            if (a != Accion.TEMPERATURA && a != Accion.LIMITE) return Parte(a)
            return Parte(a, m.groupValues.last { it.isNotEmpty() && it[0].isDigit() }.replace(',', '.').toDouble(), a == Accion.TEMPERATURA && AIRE.containsMatchIn(v) && ENCIENDE.containsMatchIn(v))      // «baja el aire a 19» no enciende nada
        }
        // «Cierra la puerta» puede ir por alguien que se está bajando: se pregunta
        if (Regex("(?:cierra|cerrar|tanca|lock) (?:puerta|porta|door)").matches(v)) return Parte(Accion.CERRAR, duda = true)
        return if (NO_ESTAN.matches(v)) Parte(null) else null
    }

    private fun esEco(f: String, anterior: String): Boolean {
        val a = palabras(numeros(plano(anterior))).split(' ').takeLast(15).joinToString(" ")
        return a.isNotEmpty() && palabras(f) in a
    }

    private fun Accion.grupo() = when (this) { Accion.CLIMA_ON, Accion.CLIMA_OFF -> 0; Accion.CARGA_ON, Accion.CARGA_OFF -> 1; else -> ordinal + 2 }

    private fun plano(t: String) = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").replace('’', '\'')
    private fun palabras(t: String) = Regex("[a-z0-9]+(?:[.,][0-9]+)?").findAll(t).joinToString(" ") { it.value }

    /** «noventa y siete» → 97 y «21 y medio» → 21.5, antes de partir por la «y». */
    private fun numeros(t: String): String {
        var r = t
        for ((k, v) in SUELTOS) r = r.replace(Regex("\\b$k\\b"), v.toString())
        for ((k, v) in DECENAS) r = r.replace(Regex("\\b$k(?: y (un|uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve))?\\b")) { m ->
            (v + (UNIDADES[m.groupValues[1]] ?: 0)).toString() }
        return r.replace(Regex("\\b(\\d{2}) y medio\\b"), "$1,5").replace(Regex("(\\d)[.](?=\\d)"), "$1,")       // con coma: el punto parte frases
    }

    private val SUELTOS = mapOf("quince" to 15, "dieciseis" to 16, "diecisiete" to 17, "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20, "veintiuno" to 21,
        "veintiun" to 21, "veintidos" to 22, "veintitres" to 23, "veinticuatro" to 24, "veinticinco" to 25, "veintiseis" to 26, "veintisiete" to 27, "veintiocho" to 28, "cien" to 100)
    private val DECENAS = mapOf("treinta" to 30, "cuarenta" to 40, "cincuenta" to 50, "sesenta" to 60, "setenta" to 70, "ochenta" to 80, "noventa" to 90)
    private val UNIDADES = mapOf("un" to 1, "uno" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9)

    private val ENTRADA = Regex("^(?:(?:prex|kitt|kit|karr|por favor|vale|perfecto|bueno|venga|ok|okay|genial|de acuerdo|pues|entonces|y|ahora|ya|de momento|por ahora|eh|ey|oye|escucha|anda|mira|au|va|d acord|hey|please|si us plau) )+")
    private val NEGADA = Regex("\\b(?:no|nunca|jamas|tampoco|ni|sin|evita|evitar|si(?! us plau)|cuando|manana|luego|despues|antes|quiza|quizas|casi|mai|quan|dema|despres|dont|don't|not|never|if|when|later|tomorrow|after|before)\\b")
    private val PUEDES = Regex("\\b(?:puedes|podrias|pots|podries|can you|could you)\\b")
    private val CONTANDO = Regex("\\b(?:dije|dijo|dice|dicen|decia|dijeron|digas|ejemplo|frase|says|said)\\b")
    private val CORTESIA = Regex("(?:gracias|muchas gracias|por favor|vale|venga|anda|gracies|si us plau|thanks|thank you|please|prex|kitt|karr| )+")
    private val QUOTES = "\"«»“”"
    private val AIRE = Regex("\\b(?:aire|clima|climatizacion|calefaccion|calefa|ac|air|heating|climate)\\b")
    private val TEMA = Regex("\\b(?:clima\\w*|aire|calefa\\w*|calor|frio|fred|grados|graus|temperatur\\w*|carga\\w*|carrega\\w*|limite?|cierr\\w*|cerrar\\w*|cerrad\\w*|bloque\\w*|tanca\\w*|llave|ac|heat\\w*|cold|hot|warm\\w*|cool\\w*|degrees|charg\\w*|lock\\w*)\\b")
    private val SI = Regex("(?:(?:prex|kitt|kit|karr) )?(?:si|si si|si claro|si por favor|si confirmo|confirmo|confirmado|si hazlo|hazlo|si adelante|adelante|claro|claro que si|si vale|vale si|de acuerdo|correcto|si correcto|dale|si dale|si gracias|si us plau|endavant|fes ho|yes|yes please|yeah|yep|confirm|do it|go ahead|yes do it)(?: (?:prex|kitt|kit|karr))?")
    private val NO = Regex("(?:(?:prex|kitt|kit|karr) )?(?:no|no no|no gracias|no no gracias|no hace falta|no lo hagas|cancela|cancelalo|dejalo|no dejalo|olvidalo|nada|no nada|deixa ho|no cal|nope|cancel|no thanks|no thank you)(?: (?:prex|kitt|kit|karr))?")
    private val HECHO = Regex("\\b(?:(?:he|hemos|acabo de|ya esta|ya estan|ya queda|queda|listo|hecho)\\b.*\\b(?:cerra\\w*|bloquea\\w*|abiert\\w*|abrir|encend\\w*|apaga\\w*|pues\\w*|ajusta\\w*|para\\w*|inicia\\w*|deten\\w*|activa\\w*|subi\\w*|baja\\w*)|" +
        "(?:cierro|bloqueo|abro|enciendo|apago|pongo|ajusto|inicio|detengo|activo|cerrando|abriendo|encendiendo|apagando|ajustando|poniendo|iniciando|deteniendo|bloqueando)\\b|(?:i have|i've|i just|done)\\b.*\\b(?:locked|unlocked|opened|started|stopped|turned|set)|(?:locking|opening|starting|stopping|turning|setting)\\b)")
    private val COSA = Regex("\\b(?:coche|puertas?|maletero|ventanillas?|clima|climatizacion|aire|calefaccion|temperatura|grados|carga|puerto|limite|cotxe|car|doors?|trunk|windows?|climate|ac|heating|temperature|degrees|charging|limit)\\b")

    // Sin artículos: ya se han quitado. Las de «carga» y «aire» son las que más se dicen conduciendo.
    private const val PON = "(?:pon|poner|ponme|ajusta|ajustar|fija|fijar|cambia|cambiar|establece|establecer|sube|subir|baja|bajar|deja|dejar|posa|set|change|raise|lower|turn)"
    private const val ON = "(?:enciende|encender|enciendeme|pon|poner|ponme|activa|activar|engega|encen|posa|arrenca)"
    private val ENCIENDE = Regex("^$ON ")
    private const val OFF = "(?:apaga|apagar|apagame|quita|quitar|quitame|desactiva|desactivar|para|parar|atura|treu)"
    private const val CLIMA = "(?:clima|climatizacion|climatizador|climatitzacio|aire|aire acondicionado|aire condicionat|calefaccion|calefaccio|calefa)"
    private const val CLIMATE = "(?:climate|climate control|ac|a c|air|air con|air conditioning|heating|heater)"
    private const val CARGA = "(?:carga|carrega)"
    private val CLARAS = listOf(
        Regex("$PON (?:temperatura|$CLIMA|temperature|$CLIMATE)(?: (?:a|en|hasta|to))? ([0-9]+(?:[.,][0-9])?)(?: (?:grados|graus|degrees))?") to Accion.TEMPERATURA,
        Regex("$ON $CLIMA(?: (?:a|en|hasta))? ([0-9]+(?:[.,][0-9])?)(?: (?:grados|graus))?") to Accion.TEMPERATURA,
        Regex("$ON $CLIMA|(?:turn|switch) on $CLIMATE|(?:turn|switch) $CLIMATE on|start $CLIMATE") to Accion.CLIMA_ON,
        Regex("$OFF $CLIMA|(?:turn|switch) off $CLIMATE|(?:turn|switch) $CLIMATE off|stop $CLIMATE") to Accion.CLIMA_OFF,
        Regex("(?:para|parar|deten|detener|corta|cortar|termina|terminar|pausa|pausar|atura) $CARGA|(?:para|deja) de (?:cargar|carregar)|stop charging") to Accion.CARGA_OFF,
        Regex("(?:empieza|empezar|inicia|iniciar|comienza|comenzar|pon|activa|reanuda|comenca) (?:$CARGA|a cargar|a carregar)|carga coche|carrega cotxe|start charging|charge car") to Accion.CARGA_ON,
        Regex("$PON (?:limite?) de $CARGA(?: (?:a|al|en|hasta|fins a))?(?: (?:el|al))? ([0-9]+)(?: (?:por ciento|per cent))?|$PON charge limit(?: (?:to|at))? ([0-9]+)(?: percent)?") to Accion.LIMITE,
        Regex("(?:cierra|cerrar|cierrame|bloquea|bloquear|tanca|lock) (?:coche|puertas|puertas del coche|cotxe|portes|car|doors|car doors)(?: con llave| amb clau)?") to Accion.CERRAR,
    )
    private val NO_ESTAN = Regex("(?:(?:abre|abrir|abreme|desbloquea|desbloquear|obre|desbloqueja|open|unlock) (?:coche|cotxe|car|doors?|puertas?|portes|maletero(?: \\w+)?|maleter|trunk|frunk|capo|ventanillas?|ventanas?|finestres|windows?|cristales|(?:puerto|toma|tapa|trampilla|port) (?:de )?(?:carga|carrega)|charge port)" +
        "|(?:cierra|sube|baja|tanca|close) (?:ventanillas?|ventanas?|cristales|maletero|finestres|windows?|trunk)|(?:toca|pita) ?(?:bocina|claxon)?|haz rafagas?)")
}
