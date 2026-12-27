package com.castla.mirror.prex

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed class PairingResult {
    data class Paired(val deviceId: String, val token: String) : PairingResult()
    object WrongPassword : PairingResult()
    data class TooManyAttempts(val retryAfterSeconds: Int) : PairingResult()
    object DeviceLimit : PairingResult()
    data class Failed(val detail: String) : PairingResult()
}

/** Exchanges the PREX password for a device token (`POST /api/pair`). */
object PrexPairing {
    fun parse(status: Int, body: String?, retryAfter: String?): PairingResult {
        val json = try { JSONObject(body ?: "") } catch (_: Exception) { null }
        return when (status) {
            201 -> {
                val id = json?.optString("device_id").orEmpty()
                val token = json?.optString("token").orEmpty()
                if (id.isNotEmpty() && token.length >= 32) PairingResult.Paired(id, token)
                else PairingResult.Failed(Idioma.de("Respuesta de KnightCorp OS incompleta", "Incomplete reply from KnightCorp OS"))
            }
            401 -> PairingResult.WrongPassword
            429 -> PairingResult.TooManyAttempts(retryAfter?.toIntOrNull() ?: json?.optInt("retry_after") ?: 60)
            409 -> PairingResult.DeviceLimit
            404 -> PairingResult.Failed(Idioma.de("Este servidor KnightCorp OS no admite emparejamiento; actualízalo", "This KnightCorp OS server does not support pairing; update it"))
            else -> PairingResult.Failed(Idioma.de("KnightCorp OS respondió $status", "KnightCorp OS replied $status"))
        }
    }

    /** Blocking; call off the main thread. */
    fun pair(origin: String, password: String, deviceName: String): PairingResult {
        val connection = try {
            URL("$origin/api/pair").openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return PairingResult.Failed(Idioma.de("URL no válida", "Invalid URL"))
        }
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val payload = JSONObject().put("password", password).put("name", deviceName).toString()
            connection.outputStream.use { it.write(payload.toByteArray()) }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText().take(8192) }
            parse(status, body, connection.getHeaderField("Retry-After"))
        } catch (e: IOException) {
            PairingResult.Failed(Idioma.de("No se pudo conectar con KnightCorp OS (${e.javaClass.simpleName})", "Could not connect to KnightCorp OS (${e.javaClass.simpleName})"))
        } finally {
            connection.disconnect()
        }
    }
}
