package fr.wire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** Téléchargements : son (titres, vidéos, épisodes) ou vidéo 360p, dans Musique/Wire et Vidéos/Wire. */
object Downloads {
    class Job(val title: String) {
        var progress by mutableStateOf(-1f)
        var state by mutableStateOf("En attente")
        var done by mutableStateOf(false)
        var failed by mutableStateOf(false)
    }

    val jobs = mutableStateListOf<Job>()

    val musicDir: File get() = File(System.getProperty("user.home"), "Music/Wire").apply { mkdirs() }
    val videoDir: File get() {
        val home = System.getProperty("user.home")
        val base = if (File(home, "Movies").exists()) File(home, "Movies") else File(home, "Videos")
        return File(base, "Wire").apply { mkdirs() }
    }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(120).ifEmpty { "sans titre" }

    private fun unique(dir: File, name: String, ext: String): File {
        var f = File(dir, "$name.$ext")
        var i = 2
        while (f.exists()) { f = File(dir, "$name ($i).$ext"); i++ }
        return f
    }

    /** video = true : vidéo 360p (image et son dans un fichier) ; sinon le son seul. */
    fun start(item: PlayItem, video: Boolean = false) {
        val job = Job(item.title)
        jobs.add(0, job)
        Player.scope.launch(Dispatchers.IO) {
            try {
                job.state = "Préparation…"
                val dest: File
                when (item.kind) {
                    Kind.EPISODE -> {
                        val ext = item.url.substringBefore('?').substringAfterLast('.', "mp3").take(4).ifEmpty { "mp3" }
                        val dir = File(musicDir, "Podcasts/" + safe(item.subtitle ?: "Podcast")).apply { mkdirs() }
                        dest = unique(dir, safe(item.title), ext)
                        fetchDirect(item.url, dest, job)
                    }
                    Kind.VIDEO, Kind.MUSIC -> {
                        val info = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(item.url)
                        if (video) {
                            val m = info.videoStreams.filter { it.isUrl }.maxByOrNull { it.height } ?: throw IOException("aucune vidéo téléchargeable")
                            dest = unique(videoDir, safe(info.name), "mp4")
                            fetchYt(m.content, Yt.length(m), dest, job)
                        } else {
                            val a = Yt.pickAudio(info.audioStreams) ?: throw IOException("aucun flux audio")
                            val ext = if (a.format?.suffix == "m4a" || a.format?.name == "M4A") "m4a" else (a.format?.suffix ?: "webm")
                            dest = unique(musicDir, safe(info.name), ext)
                            fetchYt(a.content, Yt.length(a), dest, job)
                        }
                    }
                    else -> throw IOException("ce contenu ne se télécharge pas")
                }
                Store.addDownload(Store.Download(dest.path, item.title, item.subtitle, item.thumb, item.url,
                    if (video) "video" else if (item.kind == Kind.EPISODE) "podcast" else "audio"))
                job.progress = 1f; job.state = "Terminé"; job.done = true
            } catch (e: Exception) {
                job.failed = true; job.state = "Échec : ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun fetchYt(url: String, total: Long, dest: File, job: Job) {
        job.state = "Téléchargement"
        val tmp = File(dest.path + ".part")
        tmp.outputStream().buffered().use { out ->
            if (total <= 0) {
                Net.ytRequest(url, null).use { r -> r.body?.byteStream()?.copyTo(out) }
            } else {
                var pos = 0L
                val chunk = 5L * 1024 * 1024
                while (pos < total) {
                    val end = minOf(pos + chunk, total) - 1
                    val bytes = Net.ytRequest(url, pos to end).use { it.body?.bytes() ?: ByteArray(0) }
                    if (bytes.isEmpty()) throw IOException("réponse vide")
                    out.write(bytes)
                    pos += bytes.size
                    job.progress = pos.toFloat() / total
                }
            }
        }
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, true); tmp.delete() }
    }

    private fun fetchDirect(url: String, dest: File, job: Job) {
        job.state = "Téléchargement"
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).build()
        val tmp = File(dest.path + ".part")
        Net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("réponse vide")
            val total = body.contentLength()
            tmp.outputStream().buffered().use { out ->
                val input = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) job.progress = done.toFloat() / total
                }
            }
        }
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, true); tmp.delete() }
    }
}
