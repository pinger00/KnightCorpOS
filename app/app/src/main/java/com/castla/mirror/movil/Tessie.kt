package com.castla.mirror.movil

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * El coche visto por Tessie, desde el móvil y con la clave de cada uno. Lee, y manda solo lo que hay en [Accion].
 * Como el servidor de casa: como mucho una vez por minuto, con lo que Tessie ya tiene guardado, así nunca despierta al coche.
 */
class Tessie(
    private val clave: () -> String?,
    private val vin: () -> String?,
    private val ponerVin: (String) -> Unit,
    private val base: String = API,
    private val ahora: () -> Long = System::currentTimeMillis,
) {
    data class Coche(val vin: String, val nombre: String)
    private class Lectura(val campos: Map<String, Any>, val medida: Long)

    @Volatile private var lectura: Lectura? = null
    @Volatile var error: String? = null
        private set
    private var pedida = 0L
    private var hilo: Thread? = null
    private var tanda = 0

    val hay: Boolean get() = clave() != null

    /** Pide una lectura nueva si toca y la espera, como mucho, [espera] ms. */
    fun refrescar(espera: Long = 0) {
        if (!hay) return
        val h = synchronized(this) {
            if (hilo == null && (pedida == 0L || ahora() - pedida >= CADA_MS)) {
                pedida = ahora()
                val mia = tanda
                hilo = Thread({
                    var l: Lectura? = null; var e: String? = null
                    try { l = leer() } catch (x: NubeError) { e = x.message } catch (_: IOException) { e = "Tessie no responde" }
                    catch (_: Exception) { e = "Tessie ha contestado algo que no se entiende" }
                    synchronized(this) { if (mia == tanda) { hilo = null; error = e; if (l != null) lectura = l } }
                }, "tessie").apply { isDaemon = true; start() }
            }
            hilo
        }
        if (espera > 0) h?.join(espera)
    }

    /** Otra clave u otro coche: lo leído ya no vale. */
    @Synchronized fun olvidar() { tanda++; hilo = null; lectura = null; error = null; pedida = 0 }

    private fun edad(l: Lectura) = ((ahora() - l.medida).coerceAtLeast(0)) / 1000.0
    private fun vigente(): Lectura? = lectura?.takeIf { hay && edad(it) <= CADUCA_S }

    /** Lo que espera la página en /api/salpicadero, con los mismos nombres que da el servidor de casa. */
    fun salpicadero(): JSONObject {
        val l = vigente()
        val campos = JSONObject(); val fuentes = JSONObject()
        if (l != null) {
            for ((k, v) in l.campos) campos.put(k, JSONObject().put("v", v).put("src", "tessie").put("age", edad(l)))
            fuentes.put("tessie", JSONObject().put("ok", true).put("age", edad(l)))
        }
        return JSONObject().put("ok", true).put("now", ahora() / 1000).put("campos", campos).put("fuentes", fuentes).put("error", error ?: JSONObject.NULL)
    }

    /** Para que lo sepa quien habla. Vacío si no hay lectura. */
    fun paraHablar(): String {
        val l = vigente() ?: return ""
        val c = l.campos
        fun n(k: String) = (c[k] as? Double)?.roundToInt()
        val t = ArrayList<String>()
        n("batt")?.let { t += "batería al $it %" }
        n("range")?.let { t += "autonomía $it km" }
        if (c["charging"] == true) t += "cargando" + (n("chargeKw")?.let { " a $it kW" } ?: "")
        else if (c["plugged"] == true) t += "enchufado sin cargar"
        n("cabin")?.let { t += "dentro $it grados" }
        n("outside")?.let { t += "fuera $it grados" }
        (c["locked"] as? Boolean)?.let { t += if (it) "cerrado con llave" else "sin cerrar con llave" }
        (c["door"] as? Boolean)?.let { t += if (it) "hay una puerta o un maletero abierto" else "puertas y maleteros cerrados" }
        if (c["sentry"] == true) t += "centinela encendido"
        n("odo")?.let { t += "$it km en total" }
        if (c["online"] == false) t += "el coche está dormido"
        if (t.isEmpty()) return ""
        val min = (edad(l) / 60).roundToInt()
        return "Según Tessie, " + (if (min < 2) "ahora mismo" else if (min < 120) "hace $min minutos" else "hace ${min / 60} horas") + ": " + t.joinToString(", ") + "."
    }

    /** Los coches de la cuenta. Sirve también para probar la clave. */
    fun coches(): List<Coche> {
        val r = pedir("/vehicles").optJSONArray("results") ?: JSONArray()
        return (0 until r.length()).mapNotNull { i ->
            val o = r.optJSONObject(i) ?: return@mapNotNull null
            val v = o.optString("vin").takeIf { VIN.matches(it) } ?: return@mapNotNull null
            val e = o.optJSONObject("last_state")
            // El bastidor no se enseña entero ni aquí.
            Coche(v, texto(e, "display_name") ?: texto(e?.optJSONObject("vehicle_state"), "vehicle_name") ?: "Tesla …${v.takeLast(4)}")
        }
    }

    enum class Fin { HECHO, NO_QUISO, NO_SE }

    /** Manda una orden y espera a saber qué ha pasado de verdad. NO_SE: puede haberse hecho o no. */
    @Synchronized fun mandar(o: Orden): Fin {
        require(o.valida)
        val v = vin() ?: leer().let { vin()!! }
        val q = (mapOf("wait_for_completion" to "true", "max_attempts" to "2") + o.parametros).entries.joinToString("&") { "${it.key}=${it.value}" }
        var enviada = false
        // Si se corta después de salir, puede haberse hecho: no se dice que no.
        val r = try { pedir("/$v/command/${o.accion.comando}?$q", "POST", 45_000) { enviada = true } }
            catch (e: NubeError) { if (e.codigo >= 500 || e.codigo == 408) return Fin.NO_SE; throw e }
            catch (e: IOException) { if (enviada) return Fin.NO_SE; throw e }
            catch (_: org.json.JSONException) { return Fin.NO_SE }
        pedida = 0      // que los paneles lo vean pronto
        if (r.opt("result") == true) return Fin.HECHO
        return Fin.NO_QUISO
    }

    private fun leer(): Lectura {
        val v = vin() ?: (coches().firstOrNull() ?: throw NubeError(404, "Tessie no tiene ningún coche en esa cuenta")).vin.also(ponerVin)
        val estado = pedir("/$v/state?use_cache=true")
        // La batería es un extra: si falla, vale lo demás.
        val bateria = try { pedir("/$v/battery") } catch (_: IOException) { JSONObject() } catch (_: NubeError) { JSONObject() }
        val (campos, medida) = campos(estado, bateria)
        return Lectura(campos, medida ?: ahora())
    }

    private fun pedir(ruta: String, metodo: String = "GET", espera: Int = 20_000, alSalir: () -> Unit = {}): JSONObject {
        val c = URL(base + ruta).openConnection() as HttpURLConnection
        c.requestMethod = metodo; c.connectTimeout = 5_000; c.readTimeout = espera
        if (metodo == "POST") { c.doOutput = true; c.setFixedLengthStreamingMode(0) }     // sin cuerpo, y así Java no la repite por su cuenta
        c.instanceFollowRedirects = false        // una redirección se llevaría la clave a otro sitio
        c.setRequestProperty("Authorization", "Bearer " + (clave() ?: throw NubeError(401, "Falta la clave de Tessie")))
        c.setRequestProperty("Accept", "application/json")
        try {
            c.connect()
            if (metodo == "POST") c.outputStream.close()
            alSalir()
            val codigo = c.responseCode
            if (codigo != 200) throw NubeError(codigo, if (codigo == 404) "Tessie no encuentra el coche" else Nube.explicar("Tessie", codigo, ""))
            return JSONObject(c.inputStream.use { String(it.readBytes()) })
        } finally { c.disconnect() }
    }

    companion object {
        const val API = "https://api.tessie.com"
        const val CADA_MS = 60_000L
        private const val CADUCA_S = 6 * 3600.0
        private const val MI_KM = 1.609344
        val VIN = Regex("[A-HJ-NPR-Z0-9]{17}")

        private fun texto(o: JSONObject?, k: String) = o?.takeIf { !it.isNull(k) }?.optString(k)?.trim()?.take(30)?.ifEmpty { null }

        /** /state y /battery como campos del salpicadero, y cuándo los dijo el coche. Lo mismo que de_tessie en el servidor. */
        fun campos(estado: JSONObject, bateria: JSONObject): Pair<Map<String, Any>, Long?> {
            fun parte(k: String) = estado.optJSONObject(k) ?: JSONObject()
            val cs = parte("charge_state"); val cl = parte("climate_state"); val vs = parte("vehicle_state")
            fun num(o: JSONObject, k: String, por: Double = 1.0, dec: Int = 1): Double? {
                val v = (if (o.isNull(k)) null else o.optDouble(k))?.takeIf { it.isFinite() } ?: return null
                return Math.rint(v * por * (if (dec == 0) 1 else 10)) / (if (dec == 0) 1 else 10)
            }
            fun si(o: JSONObject, k: String) = o.opt(k) as? Boolean
            val carga = texto(cs, "charging_state")
            val cargando = carga == "Charging"
            val m = LinkedHashMap<String, Any>()
            fun pon(k: String, v: Any?) { if (v != null) m[k] = v }
            pon("online", estado.optString("state") == "online")
            pon("batt", num(cs, "battery_level", dec = 0)); pon("range", num(cs, "battery_range", MI_KM, 0))
            pon("cabin", num(cl, "inside_temp")); pon("outside", num(cl, "outside_temp"))
            pon("locked", si(vs, "locked")); pon("sentry", si(vs, "sentry_mode"))
            if (PUERTAS.any { vs.has(it) }) pon("door", PUERTAS.any { vs.optInt(it) != 0 })
            pon("charging", cargando); pon("chargeKw", if (cargando) num(cs, "charger_power", dec = 0) else 0.0)
            pon("odo", num(vs, "odometer", MI_KM, 0))
            pon("modMin", num(bateria, "module_temp_min")); pon("modMax", num(bateria, "module_temp_max")); pon("kwhLeft", num(bateria, "energy_remaining"))
            pon("precond", si(cl, "is_preconditioning") == true || si(cl, "battery_heater") == true)
            pon("seatL", (cl.opt("seat_heater_left") as? Int)); pon("seatR", (cl.opt("seat_heater_right") as? Int))
            pon("portOpen", si(cs, "charge_port_door_open")); if (carga != null) pon("plugged", carga != "Disconnected")
            return m to listOf(cs, cl, vs).mapNotNull { num(it, "timestamp", dec = 0)?.toLong() }.maxOrNull()
        }

        private val PUERTAS = listOf("df", "pf", "dr", "pr", "ft", "rt")
    }
}
