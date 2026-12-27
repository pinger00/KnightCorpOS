package com.castla.mirror.movil

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.ByteArrayInputStream
import java.io.File

/** Las tres voces de España que van dentro de la app (assets/voz-es): sin cuenta, sin clave y sin internet. Se cambia con ALT + altavoz. */
class VozIncluida(private val context: Context) : Voz {
    private val motores = HashMap<String, OfflineTts>()
    private var rota = false

    @Synchronized override fun decir(texto: String, idioma: String, cual: String): Pcm? {
        val v = VOCES[cual] ?: VOCES.getValue(DE_SERIE)
        val t = motor(v.modelo) ?: return null
        val a = t.generate(Lectura.enPalabras(texto), v.hablante, RITMO)
        return if (a.samples.isEmpty() || a.sampleRate <= 0) null else Pcm(a.sampleRate, ByteArrayInputStream(aPcm16(a.samples))).por("LOCAL ${VOCES.keys.indexOf(cual).coerceAtLeast(0) + 1} DE ${VOCES.size}")
    }

    @Synchronized fun preparar() { motor(VOCES.getValue(DE_SERIE).modelo) }

    private fun motor(modelo: String): OfflineTts? {
        motores[modelo]?.let { return it }
        if (rota) return null
        return try {
            val d = copiar()
            val vits = OfflineTtsVitsModelConfig(model = "$d/$modelo.onnx", tokens = "$d/$modelo.txt", dataDir = "$d/espeak-ng-data",
                noiseScale = 0.5f, noiseScaleW = 0.333f)      // menos variación: los números salen más firmes
            // Un fallo de la librería cierra la app entera y aquí no se puede atrapar: se apunta antes y se borra después.
            val intentos = File(d, "intentos"); val van = intentos.takeIf { it.isFile }?.readText()?.toIntOrNull() ?: 0
            if (van >= 2) { rota = true; return null }
            intentos.writeText("${van + 1}")
            OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(vits = vits, numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4))))
                .also { it.generate("Hola.", 0, 1f); intentos.delete(); motores[modelo] = it }
        } catch (e: Throwable) {        // también si el móvil no puede cargar la librería: queda la voz de Android
            android.util.Log.w("VozIncluida", "no arranca", e); rota = true; null
        }
    }

    /** La librería lee ficheros, no assets. Se copian una vez por versión de la app; la marca se escribe al final. */
    private fun copiar(): File {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val d = File(context.noBackupFilesDir, CARPETA); val marca = File(d, "marca")
        if (marca.isFile && marca.readText() == version) return d
        marca.delete(); File(d, "intentos").delete(); copiar(CARPETA, d); marca.writeText(version)
        return d
    }

    private fun copiar(de: String, a: File) {
        val hijos = context.assets.list(de).orEmpty()
        if (hijos.isEmpty()) context.assets.open(de).use { e -> a.outputStream().use { e.copyTo(it) } }
        else { a.mkdirs(); hijos.forEach { copiar("$de/$it", File(a, it)) } }
    }

    companion object {
        private const val CARPETA = "voz-es"
        private const val RITMO = 0.92f
        class Quien(val modelo: String, val hablante: Int)
        val VOCES = mapOf("voz1" to Quien("dave", 0), "voz2" to Quien("sharvard", 0), "voz3" to Quien("sharvard", 1))
        const val DE_SERIE = "voz1"
        /** Sin elegir ninguna: KARR suena distinto; PREX y KITT, igual. */
        fun dePerfil(perfil: String) = if (perfil == "karr") "voz2" else DE_SERIE
        fun aPcm16(x: FloatArray): ByteArray {
            val b = java.nio.ByteBuffer.allocate(x.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (v in x) b.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
            return b.array()
        }
    }
}

/** La voz del móvil: en castellano, la incluida; en otros idiomas, la de Android si la hay. Una suple a la otra. */
class VozMovil(private val incluida: Voz, private val android: Voz) : Voz {
    override fun decir(texto: String, idioma: String, cual: String): Pcm? {
        val orden = if (idioma == "es") listOf(incluida, android) else listOf(android, incluida)
        return orden.firstNotNullOfOrNull { v -> runCatching { v.decir(texto, idioma, cual) }.getOrNull()?.por(if (v === incluida) "LOCAL" else "ANDROID") }
    }
}

/** Lo que la voz incluida deletrearía («ka eme barra hache»), escrito como se dice. */
object Lectura {
    private class Unidad(val uno: String, val varios: String, val articulo: String = "un")
    private val UNIDADES = linkedMapOf(
        "km/h" to Unidad("kilómetro por hora", "kilómetros por hora"), "kWh" to Unidad("kilovatio hora", "kilovatios hora"),
        "kW" to Unidad("kilovatio", "kilovatios"), "km" to Unidad("kilómetro", "kilómetros"), "°C" to Unidad("grado", "grados"),
        "ºC" to Unidad("grado", "grados"), "°" to Unidad("grado", "grados"), "º" to Unidad("grado", "grados"),
        "€" to Unidad("euro", "euros"), "rpm" to Unidad("revolución por minuto", "revoluciones por minuto", "una"),
        "min" to Unidad("minuto", "minutos"), "kg" to Unidad("kilo", "kilos"), "cm" to Unidad("centímetro", "centímetros"),
        "mm" to Unidad("milímetro", "milímetros"), "m" to Unidad("metro", "metros"), "V" to Unidad("voltio", "voltios"),
        "A" to Unidad("amperio", "amperios"), "W" to Unidad("vatio", "vatios"), "h" to Unidad("hora", "horas", "una"))
    private val CON_UNIDAD = Regex("""(?<![\w.,:/])(\d+(?:[.,]\d+)*)\s?(""" + UNIDADES.keys.joinToString("|") { Regex.escape(it) } + """)(?![\p{L}\d/])""")
    private val MENOS = Regex("""(?<![\p{L}\d.,/)\-−])[-−](?=\d)""")
    private val NOMBRES = listOf("KnightCorp" to "Náit Corp", "KITT" to "Kit", "KARR" to "Kar").map { (a, b) -> Regex("""\b$a\b""") to b }

    fun enPalabras(t: String): String {
        var x = MENOS.replace(t, "menos ")
        x = CON_UNIDAD.replace(x) { m ->
            val u = UNIDADES.getValue(m.groupValues[2])
            if (m.groupValues[1] == "1") "${u.articulo} ${u.uno}" else "${m.groupValues[1]} ${u.varios}"
        }
        for ((r, b) in NOMBRES) x = r.replace(x, b)
        return x
    }
}
