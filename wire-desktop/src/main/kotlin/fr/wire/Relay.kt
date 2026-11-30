package fr.wire

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Plan B : serveurs relais publics (Piped, Invidious) quand YouTube refuse.
 * Chaque relais est vérifié sur le fichier lui-même avant d'être utilisé.
 */
object Relay {
    data class Server(val kind: String, val url: String) {
        val label get() = (if (kind == "piped") "Piped" else "Invidious") + " · " + Net.host(url)
    }

    class Streams(
        val title: String, val uploader: String?, val uploaderUrl: String?, val thumb: String?, val duration: Long,
        val audio: String?, val video: String?, val muxed: String?, val related: List<Vid>, val description: String?
    )

    private val pipedDefaults = listOf("https://pipedapi.kavin.rocks", "https://pipedapi.adminforge.de", "https://api.piped.private.coffee")
    private val invDefaults = listOf("https://inv.nadeko.net", "https://yewtu.be", "https://invidious.nerdvpn.de")
    @Volatile private var piped: List<String>? = null
    @Volatile private var invidious: List<String>? = null
    @Volatile private var lastGood: Server? = null
    private val benched = ConcurrentHashMap<Server, Long>()

    private class VideoRefused(m: String) : IOException(m)

    private fun pipedList() = piped ?: (pipedDefaults + runCatching {
        val a = JSONArray(Net.get("https://piped-instances.kavin.rocks/"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("api_url")?.trimEnd('/')?.ifEmpty { null } }
    }.getOrDefault(emptyList())).distinct().also { piped = it }

    private fun invList() = invidious ?: (invDefaults + runCatching {
        val a = JSONArray(Net.get("https://api.invidious.io/instances.json?sort_by=health"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONArray(i)?.optJSONObject(1) ?: return@mapNotNull null
            if (o.optString("type") != "https" || !o.optBoolean("api")) null else o.optString("uri").trimEnd('/').ifEmpty { null }
        }
    }.getOrDefault(emptyList())).distinct().also { invidious = it }

    fun servers(max: Int = 12): List<Server> {
        val now = System.currentTimeMillis()
        val p = pipedList().map { Server("piped", it) }
        val v = invList().map { Server("invidious", it) }
        val mixed = mutableListOf<Server>()
        for (i in 0 until maxOf(p.size, v.size)) { v.getOrNull(i)?.let { mixed += it }; p.getOrNull(i)?.let { mixed += it } }
        return (listOfNotNull(lastGood) + mixed).distinct().filter { (benched[it] ?: 0) < now }.take(max)
    }

    private fun <T> firstWorking(block: (Server) -> T): T {
        var last: Exception? = null
        for (r in servers()) {
            try {
                val x = block(r); lastGood = r; benched.remove(r); return x
            } catch (e: VideoRefused) {
                last = e
            } catch (e: Exception) {
                last = e
                benched[r] = System.currentTimeMillis() + 30 * 60_000L
                if (lastGood == r) lastGood = null
            }
        }
        throw IOException("Aucun serveur relais n'a répondu" + (last?.message?.let { " ($it)" } ?: ""))
    }

    private fun probe(url: String) {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", Net.USER_AGENT).header("Range", "bytes=0-65535").build()
        Net.client.newCall(req).execute().use { if (!it.isSuccessful) throw VideoRefused("fichier : HTTP ${it.code}") }
    }

    fun videoId(url: String): String? {
        Net.param(url, "v")?.let { return it }
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        if (u.host.orEmpty().contains("youtu.be")) return u.path.trim('/').ifEmpty { null }
        val seg = u.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val i = seg.indexOfFirst { it == "shorts" || it == "live" || it == "embed" }
        return if (i >= 0 && i + 1 < seg.size) seg[i + 1] else null
    }

    private fun abs(base: String, path: String?) = when {
        path.isNullOrEmpty() -> null
        path.startsWith("http") -> path
        path.startsWith("//") -> "https:$path"
        else -> base.trimEnd('/') + path
    }

    private fun yt(path: String?) = abs("https://www.youtube.com", path)

    /** Flux d'une vidéo via le premier relais qui envoie vraiment le fichier. */
    fun streams(videoId: String, maxHeight: Int, audioOnly: Boolean): Streams = firstWorking { r ->
        val s = if (r.kind == "piped") piped(r.url, videoId, maxHeight) else inv(r.url, videoId, maxHeight)
        val first = if (audioOnly) s.audio ?: s.muxed else s.video ?: s.muxed ?: s.audio
        probe(first ?: throw VideoRefused("aucun flux"))
        s
    }

    private fun piped(api: String, id: String, maxH: Int): Streams {
        val o = JSONObject(Net.get("$api/streams/$id"))
        if (o.has("error")) throw IOException(o.optString("error"))
        val audios = o.optJSONArray("audioStreams") ?: JSONArray()
        val videos = o.optJSONArray("videoStreams") ?: JSONArray()
        val audio = (0 until audios.length()).mapNotNull { audios.optJSONObject(it) }.filter { it.optString("url").isNotEmpty() }
            .sortedWith(compareByDescending<JSONObject> { it.optString("mimeType").contains("mp4") }.thenByDescending { it.optInt("bitrate") })
            .firstOrNull()?.optString("url")
        val all = (0 until videos.length()).mapNotNull { videos.optJSONObject(it) }.filter { it.optString("url").isNotEmpty() }
        fun h(v: JSONObject) = v.optInt("height").takeIf { it > 0 } ?: v.optString("quality").substringBefore('p').toIntOrNull() ?: 0
        val video = all.filter { it.optBoolean("videoOnly") && h(it) in 1..maxH }.maxByOrNull { h(it) }?.optString("url")
        val muxed = all.filter { !it.optBoolean("videoOnly") }.maxByOrNull { h(it) }?.optString("url")
        val related = o.optJSONArray("relatedStreams")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("type", "stream") == "stream" }.mapNotNull { j ->
                val url = yt(j.optString("url")) ?: return@mapNotNull null
                Vid(url, j.optString("title"), j.optString("uploaderName").ifEmpty { null }, yt(j.optString("uploaderUrl")),
                    j.optString("thumbnail").ifEmpty { null }, j.optLong("duration"))
            }
        }.orEmpty()
        return Streams(o.optString("title"), o.optString("uploader").ifEmpty { null }, yt(o.optString("uploaderUrl")),
            o.optString("thumbnailUrl").ifEmpty { null }, o.optLong("duration"), audio, video, muxed, related,
            o.optString("description").ifEmpty { null })
    }

    private fun inv(base: String, id: String, maxH: Int): Streams {
        val o = JSONObject(Net.get("$base/api/v1/videos/$id?local=true"))
        if (o.has("error")) throw IOException(o.optString("error"))
        val ad = o.optJSONArray("adaptiveFormats")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .filter { it.optString("url").isNotEmpty() }
        val audio = ad.filter { it.optString("type").startsWith("audio/") }
            .sortedWith(compareByDescending<JSONObject> { it.optString("type").contains("mp4") }.thenByDescending { it.optString("bitrate").toLongOrNull() ?: 0 })
            .firstOrNull()?.let { abs(base, it.optString("url")) }
        fun h(v: JSONObject) = v.optString("resolution").substringBefore('p').toIntOrNull() ?: v.optString("qualityLabel").substringBefore('p').toIntOrNull() ?: 0
        val video = ad.filter { it.optString("type").startsWith("video/") && h(it) in 1..maxH }.maxByOrNull { h(it) }?.let { abs(base, it.optString("url")) }
        val muxed = o.optJSONArray("formatStreams")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            .maxByOrNull { h(it) }?.let { abs(base, it.optString("url")) }
        return Streams(o.optString("title"), o.optString("author").ifEmpty { null }, yt(o.optString("authorUrl")), null,
            o.optLong("lengthSeconds"), audio, video, muxed, emptyList(), o.optString("description").ifEmpty { null })
    }

    /** Recherche de vidéos via un relais. */
    fun search(q: String): List<Vid> = firstWorking { r ->
        if (r.kind == "piped") {
            val o = JSONObject(Net.get("${r.url}/search?q=${Net.enc(q)}&filter=videos"))
            val items = o.optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { items.optJSONObject(it) }.filter { it.optString("type", "stream") == "stream" }.mapNotNull { j ->
                Vid(yt(j.optString("url")) ?: return@mapNotNull null, j.optString("title"), j.optString("uploaderName").ifEmpty { null },
                    yt(j.optString("uploaderUrl")), j.optString("thumbnail").ifEmpty { null }, j.optLong("duration"),
                    j.optString("uploaderName").ifEmpty { null })
            }
        } else {
            val a = JSONArray(Net.get("${r.url}/api/v1/search?q=${Net.enc(q)}&type=video"))
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("type") == "video" }.mapNotNull { j ->
                val id = j.optString("videoId").ifEmpty { null } ?: return@mapNotNull null
                Vid("https://www.youtube.com/watch?v=$id", j.optString("title"), j.optString("author").ifEmpty { null },
                    yt(j.optString("authorUrl")), null, j.optLong("lengthSeconds"), j.optString("author").ifEmpty { null })
            }
        }
    }
}
