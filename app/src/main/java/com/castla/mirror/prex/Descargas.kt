package com.castla.mirror.prex

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.core.app.NotificationCompat
import com.castla.mirror.R
import java.io.File
import java.io.IOException

/**
 * Lo que una página de PREX genera (el informe PDF de Guardián, su CSV) se guarda en Descargas del móvil. Un
 * WebView no descarga nada por sí mismo: el informe se preparaba y se perdía, también al pulsarlo desde el Tesla.
 * */
object Descargas {
    private const val TAG = "Descargas"
    private const val CANAL = "prex_descargas"
    private const val MAX_BASE64 = 28_000_000   // unos 20 MB
    private val TIPOS = mapOf("pdf" to "application/pdf", "csv" to "text/csv")

    /** Nombre seguro (sin carpetas ni signos raros) o null si no es un PDF o un CSV. Puro, para los tests. */
    fun nombreSeguro(nombre: String): String? {
        val extension = nombre.substringAfterLast('.', "").lowercase()
        if (extension !in TIPOS) return null
        val base = nombre.substringBeforeLast('.').map { if (it.isLetterOrDigit() || it in "-_ ") it else '-' }
            .joinToString("").trim(' ', '-').take(80)
        return "${base.ifEmpty { "informe" }}.$extension"
    }

    fun tipo(nombre: String): String = TIPOS.getValue(nombre.substringAfterLast('.'))

    /** Guarda y avisa con una notificación que lo abre. Devuelve si ha quedado guardado. */
    fun guardar(context: Context, nombre: String, base64: String): Boolean {
        val seguro = nombreSeguro(nombre) ?: return false
        if (base64.isEmpty() || base64.length > MAX_BASE64) return false
        return try {
            val datos = Base64.decode(base64, Base64.DEFAULT)
            if (datos.isEmpty()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = enDescargas(context, seguro, datos)
                // Ya está guardado: si el aviso falla, no se dice que ha fallado la descarga.
                try { avisar(context, seguro, uri) } catch (e: Exception) { Log.w(TAG, "Sin aviso", e) }
            } else {
                antiguo(context, seguro, datos)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo guardar", e)
            false
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun enDescargas(context: Context, nombre: String, datos: ByteArray): Uri {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
            put(MediaStore.MediaColumns.MIME_TYPE, tipo(nombre))
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Descargas no disponible")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("Descargas no se deja escribir")).use { it.write(datos) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Android 8 y 9: sin pedir permiso de almacenamiento; el gestor de descargas lo enseña y avisa él mismo. */
    @Suppress("DEPRECATION")
    private fun antiguo(context: Context, nombre: String, datos: ByteArray) {
        val carpeta = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("Sin almacenamiento")
        val fichero = File(carpeta, "${System.currentTimeMillis()}-$nombre")
        fichero.writeBytes(datos)
        context.getSystemService(DownloadManager::class.java)
            .addCompletedDownload(nombre, "Guardián", false, tipo(nombre), fichero.path, fichero.length(), true)
    }

    private fun avisar(context: Context, nombre: String, uri: Uri) {
        val gestor = context.getSystemService(NotificationManager::class.java)
        gestor.createNotificationChannel(NotificationChannel(CANAL, "Archivos guardados", NotificationManager.IMPORTANCE_DEFAULT))
        val ver = Intent(Intent.ACTION_VIEW).setDataAndType(uri, tipo(nombre)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val abrir = PendingIntent.getActivity(context, uri.hashCode(), Intent.createChooser(ver, nombre).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        gestor.notify(CANAL, uri.hashCode(), NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(Idioma.de("Guardado en Descargas", "Saved to Downloads")).setContentText(nombre)
            .setContentIntent(abrir).setAutoCancel(true).build())
    }
}
