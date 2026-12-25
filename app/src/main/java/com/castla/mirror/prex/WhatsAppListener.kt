package com.castla.mirror.prex

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Avisar de un mensaje, leerlo y contestar.
 *
 * Lee las notificaciones de WhatsApp (permiso «Acceso a notificaciones», lo da el conductor en Ajustes). Los
 * mensajes nuevos esperan en [WhatsAppBuzon] hasta que la página del voicebox los recoge
 * (PrexAndroid.whatsappNuevos) y los pasa al servidor de casa. Contestar usa el botón «Responder» de la propia
 * notificación, solo tras el «sí» del conductor; no se puede escribir a quien no tiene una notificación abierta.
 * */
class WhatsAppListener : NotificationListenerService() {

    override fun onListenerConnected() {
        WhatsAppBuzon.conectado = true
        Log.i(TAG, "Acceso a notificaciones activo")
        // Lo que ya estaba en la barra cuando Android conecta el servicio también cuenta.
        runCatching { activeNotifications }.getOrNull()?.forEach { onNotificationPosted(it) }
    }

    override fun onListenerDisconnected() {
        WhatsAppBuzon.conectado = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in PAQUETES) return
        WhatsAppBuzon.contar("vistas")
        try {
            leer(sbn)
        } catch (e: Exception) {
            WhatsAppBuzon.contar("error")
            Log.w(TAG, "Notificación de WhatsApp no leída", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName in PAQUETES) WhatsAppBuzon.olvidarRespuesta(sbn.key)
    }

    private fun leer(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) {   // «5 mensajes de 2 chats»: no es un chat
            WhatsAppBuzon.contar("resumen")
            return
        }
        val responder = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }
        val estilo = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val grupo = if (estilo?.isGroupConversation == true) estilo.conversationTitle?.toString().orEmpty() else ""
        val extras = n.extras
        val titulo = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val mensajes = estilo?.messages.orEmpty()
        val nuevos = if (estilo != null) {
            // Sin remitente, o el propio usuario: es lo que ha contestado el conductor (también lo que envía PREX), no se anuncia.
            val yo = estilo?.user?.name?.toString()
            mensajes.filter { m -> m.person != null && m.person?.name?.toString() != yo }
                .map { m -> Triple(m.person?.name?.toString().orEmpty(), m.text?.toString().orEmpty(), m.timestamp) }
        } else {
            listOf(Triple(titulo, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(), sbn.postTime))
        }
        if (estilo == null && responder == null) {   // «Buscando mensajes…», copias, llamadas: no es un chat
            WhatsAppBuzon.contar("sin_chat")
            return
        }
        if (nuevos.isEmpty()) WhatsAppBuzon.contar("propias")
        if (responder != null) WhatsAppBuzon.guardarRespuesta(sbn.key, responder)
        for ((nombre, texto, t) in nuevos) {
            if (texto.isBlank() || nombre.isBlank()) continue
            WhatsAppBuzon.nuevo(
                id = "${sbn.key}|$t|${texto.hashCode()}", key = sbn.key,
                nombre = nombre, grupo = grupo, texto = texto, ahora = System.currentTimeMillis(), enviado = t,
            )
        }
    }

    companion object {
        private const val TAG = "WhatsAppListener"

        /** Con el permiso dado, Android (y más Huawei) puede dejar el servicio sin conectar tras instalar: se pide. */
        fun asegurar(context: Context) {
            val componente = ComponentName(context, WhatsAppListener::class.java)
            WhatsAppBuzon.permiso = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            if (WhatsAppBuzon.permiso && !WhatsAppBuzon.conectado) runCatching { requestRebind(componente) }
        }
        val PAQUETES = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}

/** Mensajes nuevos pendientes de recoger y los botones «Responder» de las notificaciones abiertas. */
object WhatsAppBuzon {
    private const val MAX = 30
    private const val VIEJO_MS = 60 * 60 * 1000L   // al abrir el voicebox se anuncia lo de la última hora

    @Volatile var conectado = false
    @Volatile var permiso = false
    private val cuentas = LinkedHashMap<String, Int>()

    /** Solo números para el registro (nunca nombres ni texto): dónde se queda una notificación. */
    @Synchronized fun contar(que: String) { cuentas[que] = (cuentas[que] ?: 0) + 1 }

    @Synchronized fun resumen(): String =
        "permiso=$permiso conectado=$conectado" + cuentas.entries.joinToString("") { " ${it.key}=${it.value}" }
    data class Mensaje(val id: String, val key: String, val nombre: String, val grupo: String, val texto: String, val t: Long)

    private val pendientes = ArrayList<Mensaje>()
    private val vistos = LinkedHashSet<String>()
    private val respuestas = HashMap<String, Notification.Action>()

    @Synchronized
    fun nuevo(id: String, key: String, nombre: String, grupo: String, texto: String, ahora: Long, enviado: Long) {
        // WhatsApp repite en cada notificación los mensajes anteriores del chat: solo los no vistos, y no los viejos
        // (al activar el permiso no se anuncia la conversación de ayer).
        if (!vistos.add(id)) return
        if (ahora - enviado > VIEJO_MS) { contar("viejas"); return }
        contar("nuevas")
        while (vistos.size > 500) vistos.remove(vistos.first())
        pendientes.add(Mensaje(id, key, nombre, grupo, texto, ahora))
        while (pendientes.size > MAX) pendientes.removeAt(0)
    }

    /** Lo pendiente (y lo vacía); lo de hace más de una hora se descarta. */
    @Synchronized
    fun recogerLista(ahora: Long = System.currentTimeMillis()): List<Mensaje> {
        val out = pendientes.filter { ahora - it.t <= VIEJO_MS }
        pendientes.clear()
        return out
    }

    /** Lo mismo en JSON, para la página. */
    fun recoger(): String {
        val out = JSONArray()
        recogerLista().forEach { m ->
            out.put(JSONObject().put("id", m.id).put("key", m.key).put("nombre", m.nombre).put("grupo", m.grupo)
                .put("texto", m.texto))
        }
        return out.toString()
    }

    @Synchronized fun guardarRespuesta(key: String, action: Notification.Action) { respuestas[key] = action }
    @Synchronized fun olvidarRespuesta(key: String) { respuestas.remove(key) }

    /** Contesta en el chat [key] con el botón «Responder» de su notificación. false si ya no está. */
    fun responder(context: Context, key: String, texto: String): Boolean {
        val action = synchronized(this) { respuestas[key] } ?: return false
        val entradas = action.remoteInputs ?: return false
        return try {
            val datos = Bundle()
            entradas.forEach { datos.putCharSequence(it.resultKey, texto) }
            val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            RemoteInput.addResultsToIntent(entradas, intent, datos)
            action.actionIntent.send(context, 0, intent)
            true
        } catch (e: Exception) {
            Log.w("WhatsAppListener", "Respuesta no enviada", e)
            false
        }
    }
}
