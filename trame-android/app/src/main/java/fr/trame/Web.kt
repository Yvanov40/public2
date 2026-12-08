package fr.trame

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Contenu de Trame : la page livrée dans l'APK, ou une version plus récente téléchargée depuis GitHub.
 * La page se met ainsi à jour sans réinstaller l'appli ; l'APK n'est réinstallée que si la coque change.
 */
object Web {
    const val BASE = "https://github.com/Yvanov40/public2/releases/download/trame/"

    private fun dir(ctx: Context) = File(ctx.filesDir, "web")
    private fun bundled(ctx: Context): Int =
        try { ctx.assets.open("version.txt").bufferedReader().readText().trim().toInt() } catch (_: Exception) { 0 }
    private fun downloaded(ctx: Context): Int =
        try { File(dir(ctx), "version.txt").readText().trim().toInt() } catch (_: Exception) { 0 }

    /** Version de la page actuellement utilisée. */
    fun version(ctx: Context): Int = maxOf(bundled(ctx), if (File(dir(ctx), "index.html").exists()) downloaded(ctx) else 0)

    fun page(ctx: Context): InputStream {
        val f = File(dir(ctx), "index.html")
        return if (f.exists() && downloaded(ctx) > bundled(ctx)) f.inputStream() else ctx.assets.open("index.html")
    }

    fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Trame")
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    /** {web, webVersion, app, appVersion} : ce qui est disponible sur GitHub. */
    fun check(ctx: Context): JSONObject {
        val j = JSONObject(String(get(BASE + "trame-version.json")))
        val web = j.optInt("web"); val shell = j.optInt("shell"); val min = j.optInt("minShell", shell)
        return JSONObject()
            .put("web", web > version(ctx) && BuildConfig.SHELL >= min)
            .put("webVersion", web)
            .put("app", shell > BuildConfig.SHELL)
            .put("appVersion", shell)
    }

    /** Télécharge la nouvelle page ; elle sert au prochain chargement. */
    fun apply(ctx: Context) {
        val j = JSONObject(String(get(BASE + "trame-version.json")))
        val v = j.optInt("web")
        val html = get(BASE + "trame.html")
        if (!String(html, 0, minOf(200, html.size)).trimStart().startsWith("<!DOCTYPE html", true)) throw java.io.IOException("fichier incorrect")
        val d = dir(ctx).apply { mkdirs() }
        File(d, "index.tmp").writeBytes(html)
        File(d, "index.tmp").renameTo(File(d, "index.html"))
        File(d, "version.txt").writeText(v.toString())
    }
}
