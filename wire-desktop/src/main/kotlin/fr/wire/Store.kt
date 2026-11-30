package fr.wire

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Timer
import kotlin.concurrent.schedule

/** Données de l'appli : un fichier JSON dans le dossier de l'utilisateur. */
object Store {
    val dir: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val d = when {
            os.contains("win") -> File(System.getenv("APPDATA") ?: home, "Wire")
            os.contains("mac") -> File(home, "Library/Application Support/Wire")
            else -> File(home, ".wire")
        }
        d.mkdirs()
        d
    }
    private val file get() = File(dir, "wire.json")
    private var root: JSONObject = load()
    private var timer: Timer? = null

    private fun load(): JSONObject = try {
        JSONObject(file.readText())
    } catch (_: Exception) {
        JSONObject()
    }

    /** Écriture groupée, une seconde après la dernière modification. */
    @Synchronized private fun save() {
        timer?.cancel()
        timer = Timer(true).apply {
            schedule(1000) { flush() }
        }
    }

    @Synchronized fun flush() {
        try {
            val tmp = File(dir, "wire.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file).let { if (!it) { file.delete(); tmp.renameTo(file) } }
        } catch (_: Exception) {
        }
    }

    private fun arr(k: String): JSONArray = root.optJSONArray(k) ?: JSONArray().also { root.put(k, it) }
    private fun objs(k: String): List<JSONObject> = arr(k).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
    private fun JSONObject.s(k: String) = optString(k).ifEmpty { null }

    // ——— Réglages ———
    @Synchronized fun setting(k: String, d: Int): Int = root.optJSONObject("settings")?.optInt(k, d) ?: d
    @Synchronized fun setting(k: String, d: Float): Float = root.optJSONObject("settings")?.optDouble(k, d.toDouble())?.toFloat() ?: d
    @Synchronized fun setSetting(k: String, v: Any) {
        (root.optJSONObject("settings") ?: JSONObject().also { root.put("settings", it) }).put(k, v)
        save()
    }

    // ——— Recherches ———
    @Synchronized fun searches(): List<String> = arr("searches").let { a -> (0 until a.length()).map { a.optString(it) } }
    @Synchronized fun addSearch(q: String) {
        val l = listOf(q) + searches().filterNot { it.equals(q, true) }
        root.put("searches", JSONArray(l.take(30))); save()
    }

    // ——— Vidéos vues ———
    private fun vidJson(v: Vid) = JSONObject().put("url", v.url).put("title", v.title).put("uploader", v.uploader)
        .put("uploaderUrl", v.uploaderUrl).put("thumb", v.thumb).put("duration", v.duration)
    private fun vidOf(o: JSONObject) = Vid(o.optString("url"), o.optString("title"), o.s("uploader"), o.s("uploaderUrl"), o.s("thumb"), o.optLong("duration"))

    @Synchronized fun watched(): List<Vid> = objs("watched").map(::vidOf)
    @Synchronized fun addWatched(v: Vid) {
        val l = listOf(v) + watched().filterNot { it.url == v.url }
        root.put("watched", JSONArray(l.take(300).map(::vidJson))); save()
    }

    // ——— Titres écoutés ———
    private fun trackJson(t: Track) = JSONObject().put("url", t.url).put("title", t.title).put("artist", t.artist)
        .put("thumb", t.thumb).put("duration", t.duration)
    private fun trackOf(o: JSONObject) = Track(o.optString("url"), o.optString("title"), o.s("artist"), o.s("thumb"), o.optLong("duration"))

    @Synchronized fun recentTracks(): List<Track> = objs("recentTracks").map(::trackOf)
    @Synchronized fun addRecentTrack(t: Track) {
        val l = listOf(t) + recentTracks().filterNot { it.url == t.url }
        root.put("recentTracks", JSONArray(l.take(200).map(::trackJson))); save()
    }
    @Synchronized fun likes(): List<Track> = objs("likes").map(::trackOf)
    @Synchronized fun isLiked(url: String) = likes().any { it.url == url }
    @Synchronized fun toggleLike(t: Track): Boolean {
        val l = likes()
        val liked = l.none { it.url == t.url }
        val n = if (liked) listOf(t) + l else l.filterNot { it.url == t.url }
        root.put("likes", JSONArray(n.map(::trackJson))); save()
        return liked
    }

    // ——— Podcasts ———
    private fun podJson(p: Podcast) = JSONObject().put("feedUrl", p.feedUrl).put("title", p.title).put("author", p.author).put("artwork", p.artwork)
    @Synchronized fun podcasts(): List<Podcast> = objs("podcasts").map { Podcast(it.optString("feedUrl"), it.optString("title"), it.s("author"), it.s("artwork")) }
    @Synchronized fun isSubscribed(feed: String) = podcasts().any { it.feedUrl == feed }
    @Synchronized fun subscribe(p: Podcast) {
        root.put("podcasts", JSONArray((podcasts().filterNot { it.feedUrl == p.feedUrl } + p).map(::podJson))); save()
    }
    @Synchronized fun unsubscribe(feed: String) {
        root.put("podcasts", JSONArray(podcasts().filterNot { it.feedUrl == feed }.map(::podJson))); save()
    }

    // ——— Épisodes écoutés récemment (pour « Reprendre ») ———
    private fun epJson(e: Episode) = JSONObject().put("title", e.title).put("audioUrl", e.audioUrl).put("date", e.date)
        .put("duration", e.duration).put("image", e.image).put("podcastTitle", e.podcastTitle)
        .put("podcastArt", e.podcastArt).put("feedUrl", e.feedUrl)
    @Synchronized fun recentEpisodes(): List<Episode> = objs("recentEps").map { o ->
        Episode(o.optString("title"), o.optString("audioUrl"), o.optLong("date"), o.optLong("duration"),
            o.s("image"), o.optString("podcastTitle"), o.s("podcastArt"), o.optString("feedUrl"))
    }
    @Synchronized fun addRecentEpisode(e: Episode) {
        val l = listOf(e) + recentEpisodes().filterNot { it.audioUrl == e.audioUrl }
        root.put("recentEps", JSONArray(l.take(60).map(::epJson))); save()
    }

    // ——— Positions de lecture (ms) ; -1 = écouté / vu jusqu'au bout ———
    private fun pos(): JSONObject = root.optJSONObject("positions") ?: JSONObject().also { root.put("positions", it) }
    @Synchronized fun position(id: String): Long = pos().optLong(id, 0)
    @Synchronized fun setPosition(id: String, ms: Long) {
        val p = pos()
        if (ms == 0L) p.remove(id) else p.put(id, ms)
        val t = root.optJSONObject("posTime") ?: JSONObject().also { root.put("posTime", it) }
        if (ms > 0) t.put(id, System.currentTimeMillis()) else t.remove(id)
        // Taille limitée : les positions en cours d'abord, puis les écoutés
        if (p.length() > 6000) p.keys().asSequence().toList().take(p.length() - 5000).forEach { p.remove(it) }
        save()
    }
    @Synchronized fun setPositions(ids: Collection<String>, ms: Long) { ids.forEach { setPosition(it, ms) } }
    /** Lectures commencées, la plus récente d'abord. */
    @Synchronized fun started(): List<String> {
        val t = root.optJSONObject("posTime") ?: JSONObject()
        return pos().keys().asSequence().filter { pos().optLong(it) > 0 }.sortedByDescending { t.optLong(it) }.toList()
    }
}
