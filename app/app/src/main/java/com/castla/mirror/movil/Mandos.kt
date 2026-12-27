package com.castla.mirror.movil

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Las órdenes al coche: lo claro se hace, lo dudoso se pregunta, y siempre se cuenta lo que ha pasado de verdad.
 * Una pregunta vale una vez, durante [VALE_MS] y solo si es lo último que ha oído quien contesta.
 */
class Mandos(private val tessie: Tessie, private val linea: (String, String, String) -> ByteArray, private val ahora: () -> Long = System::currentTimeMillis) {
    private class Pendiente(val ordenes: List<Orden>, val pregunta: String, val hasta: Long)
    private var pendiente: Pendiente? = null

    /** Lo que se contesta, o null si no es cosa suya. [tarde]: la frase viene de antes de un corte de red. */
    fun atender(texto: String, anterior: String, idioma: String, encendidas: Boolean, tarde: Boolean): Sequence<ByteArray>? {
        val p = synchronized(this) { pendiente.also { pendiente = null } }
        if (p != null && encendidas && !tarde && ahora() < p.hasta && anterior.trim().endsWith(p.pregunta)) {
            if (Ordenes.esSi(texto)) return hacer(p.ordenes, false, idioma)
            if (Ordenes.esNo(texto)) return una(NADA.getValue(idioma))
        }
        return when (val l = Ordenes.leer(texto, anterior)) {
            Ordenes.Charla -> null
            Ordenes.NoPuedo -> una(NO_PUEDO.getValue(idioma))
            is Ordenes.FueraDeRango -> una((if (l.accion == Accion.LIMITE) RANGO_LIMITE else RANGO_TEMPERATURA).getValue(idioma))
            is Ordenes.Dudosa -> if (encendidas) una(preguntar(l.ordenes, idioma)) else una(APAGADAS.getValue(idioma))
            is Ordenes.Clara -> if (!encendidas) una(APAGADAS.getValue(idioma)) else if (tarde) una(preguntar(l.ordenes, idioma)) else hacer(l.ordenes, l.noPuedo, idioma)
        }
    }

    @Synchronized fun preguntar(o: List<Orden>, idioma: String): String {
        val que = o.joinToString(Y.getValue(idioma)) { nombre(it, idioma) }
        val t = when (idioma) { "ca" -> "Vaig a $que: ho confirmes? Digues sí."; "en" -> "I am about to $que. Confirm? Say yes."; else -> "Voy a $que: ¿confirmas? Di sí." }
        pendiente = Pendiente(o, t, ahora() + VALE_MS)
        return t
    }

    private fun una(t: String) = sequenceOf(linea("sentence", "text", t), linea("done", "answer", t))

    private fun hacer(ordenes: List<Orden>, noPuedo: Boolean, idioma: String) = sequence {
        val todo = StringBuilder()
        suspend fun SequenceScope<ByteArray>.di(t: String) { todo.append(t).append(' '); yield(linea("sentence", "text", t)) }
        val f = HILO.submit(Callable { ordenes.map { it to una(it) } })
        // Un coche dormido tarda en contestar: que no parezca que no ha oído.
        val r = try { f.get(AVISA_MS, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { di(ESPERA.getValue(idioma)); f.esperar() } catch (_: ExecutionException) { null }
        if (r == null) di(NO_SE.getValue(idioma))
        else {
            val hechas = r.filter { it.second == Tessie.Fin.HECHO.name }.map { it.first }
            // Encender a 21 grados se cuenta una vez
            val cuenta = if (hechas.any { it.accion == Accion.TEMPERATURA }) hechas.filter { it.accion != Accion.CLIMA_ON } else hechas
            if (cuenta.isNotEmpty()) di(cuenta.joinToString(" ") { hecho(it, Orden(Accion.CLIMA_ON) in hechas, idioma) })
            for ((o, x) in r) when (x) {
                Tessie.Fin.HECHO.name -> {}
                Tessie.Fin.NO_SE.name -> di(NO_SE.getValue(idioma))
                Tessie.Fin.NO_QUISO.name -> di(when (idioma) { "ca" -> "El cotxe no ha acceptat ${nombre(o, idioma)}."; "en" -> "The car refused to ${nombre(o, idioma)}."; else -> "El coche no ha aceptado ${nombre(o, idioma)}." })
                else -> di(when (idioma) { "ca" -> "No he fet res: $x."; "en" -> "Nothing was done: $x."; else -> "No he podido ${nombre(o, idioma)}: $x." })
            }
        }
        if (noPuedo) di(NO_PUEDO.getValue(idioma))
        yield(linea("done", "answer", todo.toString().trim()))
    }

    private fun java.util.concurrent.Future<List<Pair<Orden, String>>>.esperar() = try { get() } catch (_: ExecutionException) { null }

    /** El nombre de [Tessie.Fin], o el motivo por el que no ha llegado a salir. */
    private fun una(o: Orden): String = try { tessie.mandar(o).name }
        catch (e: NubeError) { e.message ?: "Tessie no puede" } catch (_: IOException) { "no hay conexión con Tessie" }

    companion object {
        private const val VALE_MS = 45_000L
        private const val AVISA_MS = 2_500L
        /** De una en una. */
        private val HILO = Executors.newSingleThreadExecutor { Thread(it, "ordenes").apply { isDaemon = true } }

        /** Lo que el modelo puede proponer. Los números los vuelve a mirar la app. */
        val HERRAMIENTAS: JSONArray = JSONArray().apply {
            fun h(a: Accion, que: String, campo: String? = null, min: Int = 0, max: Int = 0) = put(JSONObject().put("type", "function").put("function", JSONObject()
                .put("name", a.comando).put("description", que).put("parameters", JSONObject().put("type", "object").put("additionalProperties", false)
                    .put("properties", JSONObject().apply { if (campo != null) put(campo, JSONObject().put("type", "number").put("minimum", min).put("maximum", max)) })
                    .put("required", JSONArray().apply { if (campo != null) put(campo) }))))
            h(Accion.CLIMA_ON, "Enciende el clima del coche, si lo pide."); h(Accion.CLIMA_OFF, "Apaga el clima del coche, si lo pide.")
            h(Accion.TEMPERATURA, "Pone el clima a unos grados, si lo pide.", "temperature", 15, 28)
            h(Accion.CARGA_ON, "Empieza a cargar, si lo pide."); h(Accion.CARGA_OFF, "Para la carga, si lo pide.")
            h(Accion.LIMITE, "Pone el límite de carga al porcentaje que ha dicho.", "percent", 50, 100)
            h(Accion.CERRAR, "Cierra el coche con llave, si lo pide.")
        }

        fun orden(h: Pair<String, JSONObject>): Orden? {
            val a = Accion.entries.firstOrNull { it.comando == h.first } ?: return null
            val v = when (a) { Accion.TEMPERATURA -> h.second.optDouble("temperature"); Accion.LIMITE -> h.second.optDouble("percent"); else -> null }
            return Orden(a, v?.let { if (a == Accion.LIMITE) Math.rint(it) else Math.rint(it * 2) / 2 }).takeIf { it.valida }
        }

        private fun nombre(o: Orden, idioma: String): String {
            val n = o.valor?.let(Orden::numero)?.replace('.', if (idioma == "en") '.' else ',')
            return when (idioma) {
                "ca" -> when (o.accion) { Accion.CLIMA_ON -> "engegar el clima"; Accion.CLIMA_OFF -> "apagar el clima"; Accion.TEMPERATURA -> "posar la temperatura a $n graus"
                    Accion.CARGA_ON -> "començar a carregar"; Accion.CARGA_OFF -> "aturar la càrrega"; Accion.LIMITE -> "posar el límit de càrrega al $n %"; Accion.CERRAR -> "tancar el cotxe amb clau" }
                "en" -> when (o.accion) { Accion.CLIMA_ON -> "turn on the climate"; Accion.CLIMA_OFF -> "turn off the climate"; Accion.TEMPERATURA -> "set the temperature to $n degrees"
                    Accion.CARGA_ON -> "start charging"; Accion.CARGA_OFF -> "stop charging"; Accion.LIMITE -> "set the charge limit to $n percent"; Accion.CERRAR -> "lock the car" }
                else -> when (o.accion) { Accion.CLIMA_ON -> "encender el clima"; Accion.CLIMA_OFF -> "apagar el clima"; Accion.TEMPERATURA -> "poner la temperatura a $n grados"
                    Accion.CARGA_ON -> "empezar a cargar"; Accion.CARGA_OFF -> "parar la carga"; Accion.LIMITE -> "poner el límite de carga al $n %"; Accion.CERRAR -> "cerrar el coche con llave" }
            }
        }

        private fun hecho(o: Orden, encendido: Boolean, idioma: String): String {
            val n = o.valor?.let(Orden::numero)?.replace('.', if (idioma == "en") '.' else ',')
            return when (idioma) {
                "ca" -> when (o.accion) { Accion.CLIMA_ON -> "Clima engegat."; Accion.CLIMA_OFF -> "Clima apagat."; Accion.TEMPERATURA -> if (encendido) "Clima engegat a $n graus." else "Temperatura a $n graus."
                    Accion.CARGA_ON -> "Càrrega iniciada."; Accion.CARGA_OFF -> "Càrrega aturada."; Accion.LIMITE -> "Límit de càrrega al $n %."; Accion.CERRAR -> "Cotxe tancat." }
                "en" -> when (o.accion) { Accion.CLIMA_ON -> "Climate on."; Accion.CLIMA_OFF -> "Climate off."; Accion.TEMPERATURA -> if (encendido) "Climate on at $n degrees." else "Temperature at $n degrees."
                    Accion.CARGA_ON -> "Charging started."; Accion.CARGA_OFF -> "Charging stopped."; Accion.LIMITE -> "Charge limit at $n percent."; Accion.CERRAR -> "Car locked." }
                else -> when (o.accion) { Accion.CLIMA_ON -> "Clima encendido."; Accion.CLIMA_OFF -> "Clima apagado."; Accion.TEMPERATURA -> if (encendido) "Clima encendido a $n grados." else "Temperatura a $n grados."
                    Accion.CARGA_ON -> "Carga iniciada."; Accion.CARGA_OFF -> "Carga parada."; Accion.LIMITE -> "Límite de carga al $n %."; Accion.CERRAR -> "Coche cerrado." }
            }
        }

        private fun t(es: String, ca: String, en: String) = mapOf("es" to es, "ca" to ca, "en" to en).withDefault { es }
        private val Y = t(" y ", " i ", " and ")
        private val ESPERA = t("Se lo pido al coche.", "Ho demano al cotxe.", "Asking the car.")
        private val NADA = t("Vale, no hago nada.", "D'acord, no faig res.", "All right, I won't do anything.")
        private val NO_SE = t("No sé si el coche lo ha hecho: Tessie no ha contestado a tiempo. Compruébalo.", "No sé si el cotxe ho ha fet: Tessie no ha contestat a temps. Comprova-ho.", "I don't know whether the car did it: Tessie did not answer in time. Please check.")
        private val NO_PUEDO = t("Desde esta versión no puedo abrir nada ni mover ventanillas.", "Des d'aquesta versió no puc obrir res ni moure finestres.", "This version cannot open anything or move windows.")
        private val APAGADAS = t("Las órdenes al coche están apagadas. Se encienden en los ajustes, con la clave de Tessie.", "Les ordres al cotxe estan apagades. S'engeguen als ajustos, amb la clau de Tessie.", "Orders to the car are off. Turn them on in the settings, with the Tessie key.")
        private val RANGO_TEMPERATURA = t("La temperatura tiene que estar entre 15 y 28 grados.", "La temperatura ha d'estar entre 15 i 28 graus.", "The temperature has to be between 15 and 28 degrees.")
        private val RANGO_LIMITE = t("El límite de carga tiene que estar entre 50 y 100 por ciento.", "El límit de càrrega ha d'estar entre 50 i 100 per cent.", "The charge limit has to be between 50 and 100 percent.")
        val NO_HECHO = t("Eso no lo he hecho. Pídemelo tal cual, por ejemplo: cierra el coche.", "Això no ho he fet. Demana-m'ho tal qual, per exemple: tanca el cotxe.", "I have not done that. Ask me plainly, for example: lock the car.")
    }
}
