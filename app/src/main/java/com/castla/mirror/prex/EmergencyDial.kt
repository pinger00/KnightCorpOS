package com.castla.mirror.prex

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.castla.mirror.R

/**
 * «Llama al 112» from the voicebox: opens the phone's dialler with 112 ready (the call is pressed
 * by hand, so a misheard order never calls anyone). Only 112 is accepted: a page must not be able
 * to dial other numbers. Android may block opening the dialler from the background (car window),
 * so a high-priority notification with the same action is shown as well.
 */
object EmergencyDial {
    private const val CHANNEL = "prex-emergency"
    private const val NOTIFICATION_ID = 112

    fun isEmergency(uri: Uri): Boolean =
        uri.scheme == "tel" && uri.schemeSpecificPart.filter { it.isDigit() } == "112"

    fun open(context: Context, uri: Uri) {
        if (!isEmergency(uri)) return
        val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(dial)
        } catch (e: Exception) {
            Log.w("EmergencyDial", "No se pudo abrir el marcador", e)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Emergencias", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val pending = PendingIntent.getActivity(context, NOTIFICATION_ID, dial, PendingIntent.FLAG_IMMUTABLE)
        manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Llamar al 112")
            .setContentText(Idioma.de("Pulsa para abrir el teléfono con el 112 marcado", "Tap to open the phone with 112 dialled"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build())
    }
}
