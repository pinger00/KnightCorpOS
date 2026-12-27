package com.castla.mirror.movil

import android.content.Context
import com.castla.mirror.BuildConfig
import com.castla.mirror.prex.PrexSettings
import com.castla.mirror.prex.PrexUrl
import com.castla.mirror.prex.SecretStore
import java.security.SecureRandom
import java.time.LocalDate

enum class Sitio { NUBE, PC, GROQ, GROK }
enum class SitioVoz { MOVIL, ELEVEN, PC, OPENAI, INWORLD }

/**
 * Dónde está cada pieza. El móvil es el centro: el voicebox solo habla con él y él llama a quien toque.
 * En [directo] OpenAI escucha y piensa a la vez, voz a voz; [oido] y [cerebro] no se usan.
 */
data class Reparto(
    val directo: Boolean = false,
    val oido: Sitio = Sitio.NUBE,
    val cerebro: Sitio = Sitio.NUBE,
    val voz: SitioVoz = SitioVoz.MOVIL,
    /** Lo demás del PC: Guardián, música y avisos. */
    val resto: Boolean = false,
) {
    /** Solo lo que se puede con lo que hay puesto; lo que falte pasa a su alternativa. */
    fun posible(openai: Boolean, eleven: Boolean, pc: Boolean, groq: Boolean = false, grok: Boolean = false, inworld: Boolean = false): Reparto {
        fun hay(x: Sitio) = when { x == Sitio.PC && pc -> x; x == Sitio.GROQ && groq -> x; x == Sitio.GROK && grok -> x; openai -> Sitio.NUBE
            groq -> Sitio.GROQ; grok -> Sitio.GROK; else -> Sitio.NUBE }
        val d = directo && openai
        return Reparto(
            directo = d,
            oido = hay(oido),
            cerebro = hay(cerebro),
            voz = when (voz) {
                SitioVoz.PC -> if (pc) voz else SitioVoz.MOVIL
                SitioVoz.ELEVEN -> if (eleven && (openai || pc || groq || grok)) voz else SitioVoz.MOVIL   // en la demostración no se gasta
                SitioVoz.INWORLD -> if (inworld && (openai || pc || groq || grok)) voz else SitioVoz.MOVIL
                SitioVoz.OPENAI -> if (openai) voz else SitioVoz.MOVIL
                SitioVoz.MOVIL -> voz
            },
            resto = resto && pc,
        )
    }
}

/** Los ajustes de este modo. Las claves van cifradas con el almacén de Android y no salen de aquí más que a su dueño. */
class MovilSettings(private val context: Context) {
    private val p = context.getSharedPreferences("movil", Context.MODE_PRIVATE)
    private val sOpenAI = SecretStore("movil_openai")
    private val sInworld = SecretStore("movil_inworld")
    private val sGrok = SecretStore("movil_grok")
    private val sGroq = SecretStore("movil_groq")
    private val sEleven = SecretStore("movil_eleven")
    private val sPc = SecretStore("movil_pc")
    private val sTessie = SecretStore("movil_tessie")

    val claveOpenAI: String? get() = sOpenAI.decrypt(p.getString("openai", null))
    val claveEleven: String? get() = sEleven.decrypt(p.getString("eleven", null))
    val hayOpenAI: Boolean get() = claveOpenAI != null
    val claveInworld: String? get() = sInworld.decrypt(p.getString("inworld", null))
    val hayInworld: Boolean get() = claveInworld != null
    fun guardarInworld(clave: String) = guardar("inworld", clave, sInworld, BASE64)
    fun vozInworld(perfil: String): String = p.getString("inw_$perfil", "").orEmpty()
    fun ponerVozInworld(perfil: String, id: String) = p.edit().putString("inw_$perfil", id.trim()).apply()
    val claveGrok: String? get() = sGrok.decrypt(p.getString("grok", null))
    val hayGrok: Boolean get() = claveGrok != null
    fun guardarGrok(clave: String) = guardar("grok", clave, sGrok)
    val claveGroq: String? get() = sGroq.decrypt(p.getString("groq", null))
    val hayGroq: Boolean get() = claveGroq != null
    fun guardarGroq(clave: String) = guardar("groq", clave, sGroq)

    /** Vacía = borrarla. Falso si no parece una clave (un espacio o un salto de línea dentro). */
    fun guardarOpenAI(clave: String) = guardar("openai", clave, sOpenAI)
    fun guardarEleven(clave: String) = guardar("eleven", clave, sEleven)

    /** Con otra clave, el coche se vuelve a buscar. */
    val claveTessie: String? get() = sTessie.decrypt(p.getString("tessie", null))
    fun guardarTessie(clave: String) = guardar("tessie", clave, sTessie).also { if (it) p.edit().remove("tessie_vin").apply() }
    var vin: String?
        get() = sTessie.decrypt(p.getString("tessie_vin", null))
        set(v) = p.edit().putString("tessie_vin", v?.let { sTessie.encrypt(it) }).apply()

    private fun guardar(nombre: String, clave: String, s: SecretStore, forma: Regex = CLAVE): Boolean {
        val c = clave.trim()
        if (c.isEmpty()) { p.edit().remove(nombre).apply(); return true }
        if (!forma.matches(c)) return false
        p.edit().putString(nombre, s.encrypt(c)).apply()
        return true
    }

    /** Lo elegido, tal cual. Lo que se usa es [reparto]. */
    var elegido: Reparto
        get() = Reparto(p.getBoolean("directo", false), sitio("oido"), sitio("cerebro"),
            SitioVoz.entries.firstOrNull { it.name == p.getString("voz", null) } ?: SitioVoz.MOVIL,      // la incluida: gratis y sin poner nada
            p.getBoolean("resto", false))
        set(v) = p.edit().putBoolean("directo", v.directo).putString("oido", v.oido.name).putString("cerebro", v.cerebro.name)
            .putString("voz", v.voz.name).putBoolean("resto", v.resto).apply()

    private fun sitio(k: String) = Sitio.entries.firstOrNull { it.name == p.getString(k, null) } ?: Sitio.NUBE

    val reparto: Reparto get() = elegido.posible(hayOpenAI, claveEleven != null, hayPc, hayGroq, hayGrok, hayInworld)

    // El PC de casa, opcional
    val origenPc: String? get() = p.getString("pc_origen", null)
    val tokenPc: String? get() = sPc.decrypt(p.getString("pc_token", null))
    val hayPc: Boolean get() = origenPc != null && tokenPc != null
    fun guardarPc(origen: String, token: String) = p.edit().putString("pc_origen", origen).putString("pc_token", sPc.encrypt(token)).apply()
    fun olvidarPc() = p.edit().remove("pc_origen").remove("pc_token").apply()

    /** Órdenes al coche: apagadas hasta que el conductor las enciende. */
    var ordenes: Boolean
        get() = p.getBoolean("ordenes", false) && claveTessie != null
        set(v) = p.edit().putBoolean("ordenes", v).apply()

    var directoGrande: Boolean
        get() = p.getBoolean("directo_grande", false)
        set(v) = p.edit().putBoolean("directo_grande", v).apply()

    var elevenCalidad: Boolean
        get() = p.getBoolean("eleven_calidad", false)
        set(v) = p.edit().putBoolean("eleven_calidad", v).apply()

    /** Cambia cuando la página tiene que volver a abrirse. */
    val firma: String get() = "$reparto|$hayOpenAI|$hayGroq|$hayGrok|$directoGrande"

    fun vozEleven(perfil: String): String = p.getString("voz_$perfil", "").orEmpty()
    fun ponerVozEleven(perfil: String, id: String) = p.edit().putString("voz_$perfil", id.trim()).apply()

    var conductor: String
        get() = p.getString("conductor", "").orEmpty()
        set(v) = p.edit().putString("conductor", v.trim().take(30)).apply()

    /** Qué coche es, dicho por su dueño («Tesla Model 3 blanco»). Vacío: un Tesla. */
    var coche: String
        get() = p.getString("coche", "").orEmpty()
        set(v) = p.edit().putString("coche", v.trim().take(80)).apply()

    /** Su historia en este coche. Vacía: la de la Forja. */
    var historia: String
        get() = p.getString("historia", "").orEmpty()
        set(v) = p.edit().putString("historia", v.trim().take(800)).apply()

    var maximoDiario: Int
        get() = p.getInt("maximo_diario", 150)
        set(v) = p.edit().putInt("maximo_diario", v.coerceIn(1, 5000)).apply()

    // --- Consumo de hoy y del mes ----------------------------------------------------------------------------------

    /** Solo lo que pasa por aquí. En directo, la conversación va entre la página y OpenAI: se cuentan las sesiones. */
    data class Consumo(val preguntasHoy: Int, val preguntasMes: Int, val caracteresElevenMes: Long, val sesionesHoy: Int, val sesionesMes: Int)

    fun consumo(hoy: LocalDate = LocalDate.now()) = Consumo(
        p.getInt("preguntas_$hoy", 0), p.getInt("preguntas_${mes(hoy)}", 0), p.getLong("eleven_${mes(hoy)}", 0),
        p.getInt("sesiones_$hoy", 0), p.getInt("sesiones_${mes(hoy)}", 0))

    /** Cuenta una pregunta; falso si ya se ha llegado al máximo de hoy. */
    @Synchronized fun contarPregunta(hoy: LocalDate = LocalDate.now()) = contar("preguntas", hoy)
    @Synchronized fun contarSesion(hoy: LocalDate = LocalDate.now()) = contar("sesiones", hoy)

    private fun contar(que: String, hoy: LocalDate): Boolean {
        val n = p.getInt("${que}_$hoy", 0)
        if (n >= maximoDiario) return false
        val e = p.edit().putInt("${que}_$hoy", n + 1).putInt("${que}_${mes(hoy)}", p.getInt("${que}_${mes(hoy)}", 0) + 1)
        for (k in p.all.keys) if (DIA.matches(k) && !k.endsWith("_$hoy")) e.remove(k)
        e.apply()
        return true
    }

    @Synchronized fun contarEleven(caracteres: Int, hoy: LocalDate = LocalDate.now()) {
        val k = "eleven_${mes(hoy)}"
        p.edit().putLong(k, p.getLong(k, 0) + caracteres).apply()
    }

    private fun mes(d: LocalDate) = d.toString().take(7)

    // --- Direcciones -------------------------------------------------------------------------------------------------

    /** Solo en la versión de pruebas y solo a este mismo aparato: un servidor simulado. */
    private fun base(nombre: String, normal: String): String {
        if (!BuildConfig.DEBUG) return normal
        val u = p.getString(nombre, null) ?: return normal
        return if (u.startsWith("http://127.0.0.1:") && PrexUrl.normalize(u) != null) u else normal
    }
    val baseOpenAI: String get() = base("base_openai", Nube.OPENAI)
    val baseInworld: String get() = base("base_inworld", VozInworld.API)
    val baseGrok: String get() = base("base_grok", Nube.GROK)
    val baseGroq: String get() = base("base_groq", Nube.GROQ)
    val baseEleven: String get() = base("base_eleven", Nube.ELEVEN)
    val baseTessie: String get() = base("base_tessie", Tessie.API)
    fun ponerSimulado(u: String) { if (BuildConfig.DEBUG) p.edit().putString("base_tessie", u).putString("base_openai", u).putString("base_eleven", u).putString("base_groq", u).putString("base_grok", u).putString("base_inworld", u).apply() }

    /** La app se «empareja» sola con el servidor que lleva dentro. */
    fun enlazarConsigo(origen: String): String {
        val s = PrexSettings(context)
        val token = s.deviceToken ?: ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        if (s.serverOrigin != origen || s.deviceToken == null) s.savePairing(origen, "este móvil", token)
        if (s.tailnetOrigin.isNotEmpty()) s.tailnetOrigin = ""
        return token
    }

    companion object {
        val PERFILES = listOf("kitt", "karr", "prex")
        private val BASE64 = Regex("[A-Za-z0-9+/_-]{16,400}={0,2}")
        private val CLAVE = Regex("[A-Za-z0-9_-]{16,300}")
        private val DIA = Regex("(preguntas|sesiones)_\\d{4}-\\d{2}-\\d{2}")
    }
}
