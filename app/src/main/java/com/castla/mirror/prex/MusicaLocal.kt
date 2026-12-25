package com.castla.mirror.prex

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * La música de PREX en el móvil, para el voicebox sin red. Son ~210 MB: no van en el APK. Con el interruptor sin red
 * encendido y la app en una Wi‑Fi (nunca con datos móviles), después de cargar el voicebox de PREX se copia el
 * catálogo y las canciones que falten a la memoria de la app; las que ya no están en PREX se borran. Sin red,
 * [LocalVoicebox] sirve el catálogo y las canciones desde aquí.
 * */
object MusicaLocal {
    private const val TAG = "MusicaLocal"
    private const val PREFIJO = "/static/music/"
    private const val CADA_MS = 6 * 3600_000L
    @Volatile private var copiando = false
    @Volatile private var ultima = 0L

    fun dir(context: Context) = File(context.filesDir, "musica")
    private fun catalogo(context: Context) = File(dir(context), "catalogo.json")

    /** El catálogo para la página sin red: solo lo que ya está copiado. */
    fun catalogoJson(context: Context): String {
        val f = catalogo(context)
        return if (f.exists()) f.readText() else """{"ok":true,"count":0,"tracks":[]}"""
    }

    /** «/static/music/Prex/Canci%C3%B3n.mp3» → el fichero copiado, o null (también si intenta salir de la carpeta). */
    fun fichero(context: Context, path: String): File? {
        if (!path.startsWith(PREFIJO)) return null
        val rel = relativo(path) ?: return null
        val f = File(dir(context), rel)
        return if (f.isFile) f else null
    }

    /** La ruta dentro de la carpeta de música, sin «..» ni barras iniciales. */
    fun relativo(path: String): String? {
        val rel = URLDecoder.decode(path.removePrefix(PREFIJO).replace("+", "%2B"), "UTF-8")
        if (rel.isEmpty() || rel.startsWith("/") || rel.split('/').any { it == ".." || it.isEmpty() }) return null
        return rel
    }

    fun sincronizarEnSegundoPlano(context: Context, origin: String) {
        val app = context.applicationContext
        if (copiando || System.currentTimeMillis() - ultima < CADA_MS) return
        if (!PrexSettings(app).offlineMode) return
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (cm == null || cm.isActiveNetworkMetered) return   // nunca 210 MB por datos móviles
        val cookie = CookieManager.getInstance().getCookie(origin)
        copiando = true
        Thread({
            try { sincronizar(app, origin, cookie, cm) } catch (e: Exception) { Log.w(TAG, "copia de la música: ${e.message}") }
            finally { copiando = false }
        }, "musica-local").start()
    }

    private fun abrir(url: String, cookie: String?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 30_000
            if (cookie != null) setRequestProperty("Cookie", cookie)
        }

    private fun sincronizar(context: Context, origin: String, cookie: String?, cm: ConnectivityManager) {
        val c = abrir("$origin/api/music/catalog", cookie)
        val body = try {
            if (c.responseCode != 200) return Log.w(TAG, "catálogo HTTP ${c.responseCode}").let { }
            c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
        val tracks = JSONObject(body).optJSONArray("tracks") ?: return
        val base = dir(context).apply { mkdirs() }
        val quedan = JSONArray()
        val validos = HashSet<String>()
        var nuevos = 0
        for (k in 0 until tracks.length()) {
            val t = tracks.getJSONObject(k)
            val rel = relativo(t.optString("url")) ?: continue
            validos += rel
            val f = File(base, rel)
            if (!f.isFile || f.length() == 0L) {
                if (cm.isActiveNetworkMetered) break   // se pasó a datos móviles a mitad: se sigue otro día
                val d = abrir(origin + t.getString("url"), cookie)
                try {
                    if (d.responseCode != 200) continue
                    f.parentFile?.mkdirs()
                    val parte = File(f.path + ".parte")
                    d.inputStream.use { i -> parte.outputStream().use { o -> i.copyTo(o) } }
                    if (!parte.renameTo(f)) continue
                    nuevos++
                } finally { d.disconnect() }
            }
            quedan.put(t)
        }
        // Lo que PREX ya no tiene (y restos a medias) fuera, para no llenar el móvil.
        base.walkBottomUp().forEach { f ->
            if (f == base || f.name == "catalogo.json") return@forEach
            val rel = f.relativeTo(base).invariantSeparatorsPath
            if (f.isFile && rel !in validos) f.delete()
            if (f.isDirectory && f.list().isNullOrEmpty()) f.delete()
        }
        val tmp = File(base, "catalogo.json.tmp")
        tmp.writeText(JSONObject().put("ok", true).put("count", quedan.length()).put("tracks", quedan).toString())
        tmp.renameTo(catalogo(context))
        ultima = System.currentTimeMillis()
        Log.i(TAG, "música copiada: ${quedan.length()} canciones ($nuevos nuevas)")
    }
}
