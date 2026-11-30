package fr.wire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Mise à jour intégrée : la dernière version publiée sur GitHub, téléchargée puis installée. */
object Updater {
    class Update(val number: Int, val url: String, val name: String, val size: Long)

    private const val API = "https://api.github.com/repos/Yvanov40/public2/releases/tags/wire-desktop"

    var available by mutableStateOf<Update?>(null); private set
    var progress by mutableStateOf(-1f); private set
    var status by mutableStateOf<String?>(null); private set

    /** Numéro de la version installée (1.0.N → N). */
    val current: Int get() = BuildInfo.VERSION.substringAfterLast('.').toIntOrNull() ?: 0

    private fun suffix(): String {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        return when {
            os.contains("win") -> "windows.msi"
            os.contains("mac") && (arch.contains("aarch64") || arch.contains("arm")) -> "mac-apple.dmg"
            os.contains("mac") -> "mac-intel.dmg"
            else -> "linux"
        }
    }

    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        val o = JSONObject(Net.get(API))
        val assets = o.optJSONArray("assets") ?: return@withContext null
        val want = suffix()
        val best = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            .filter { it.optString("name").endsWith(want) }
            .mapNotNull { a ->
                val n = Regex("^Wire-(\\d+)-").find(a.optString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
                Update(n, a.optString("browser_download_url"), a.optString("name"), a.optLong("size"))
            }.maxByOrNull { it.number }
        val u = best?.takeIf { it.number > current }
        available = u
        u
    }

    /** Vérification discrète au démarrage. */
    fun checkQuietly() { Player.scope.launch { runCatching { check() } } }

    fun install(u: Update) {
        Player.scope.launch {
            try {
                status = "Téléchargement de la version ${u.number}…"
                progress = 0f
                val dest = File(System.getProperty("java.io.tmpdir"), u.name)
                withContext(Dispatchers.IO) {
                    val req = okhttp3.Request.Builder().url(u.url).header("User-Agent", Net.USER_AGENT).build()
                    Net.client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                        val body = r.body ?: throw java.io.IOException("réponse vide")
                        val total = body.contentLength().takeIf { it > 0 } ?: u.size
                        dest.outputStream().buffered().use { out ->
                            val input = body.byteStream()
                            val buf = ByteArray(256 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) progress = done.toFloat() / total
                            }
                        }
                    }
                }
                progress = 1f
                Player.release()
                if (System.getProperty("os.name").lowercase().contains("win")) {
                    // L'installateur remplace Wire : on le lance puis on ferme Wire
                    ProcessBuilder("msiexec", "/i", dest.absolutePath).start()
                    Runtime.getRuntime().halt(0)
                } else {
                    // Mac : l'image disque s'ouvre ; il suffit de glisser Wire dans Applications (remplacer)
                    ProcessBuilder("open", dest.absolutePath).start()
                    status = "Glisse Wire dans Applications, choisis « Remplacer », puis relance Wire."
                }
            } catch (e: Exception) {
                progress = -1f
                status = "Mise à jour impossible : ${e.message}"
            }
        }
    }

    fun clearStatus() { status = null; progress = -1f }
}
