package fr.wire

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Timer
import kotlin.concurrent.schedule

/** Dossier des données de l'appli (indépendant de [Store], lu aussi par [Profiles]). */
val wireDir: File by lazy {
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

/** Données de l'appli : un fichier JSON dans le dossier de l'utilisateur. */
object Store {
    val dir: File get() = wireDir
    /** Le premier utilisateur garde « wire.json » ; les autres ont leur propre fichier. */
    private val file get() = Profiles.active.let { if (it.isEmpty()) File(dir, "wire.json") else File(dir, "wire-$it.json") }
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

    /** Changement d'utilisateur : enregistre les données actuelles, applique [change], puis charge les nouvelles. */
    @Synchronized fun swap(change: () -> Unit) {
        timer?.cancel(); timer = null
        flush()
        change()
        root = load()
        tails = null
    }

    @Synchronized fun flush() {
        try {
            val tmp = File(dir, file.name + ".tmp")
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


    @Synchronized fun flag(k: String, d: Boolean): Boolean = root.optJSONObject("settings")?.optBoolean(k, d) ?: d
    @Synchronized fun text(k: String, d: String): String = root.optJSONObject("settings")?.optString(k, d)?.ifEmpty { d } ?: d
    @Synchronized fun long(k: String, d: Long): Long = root.optJSONObject("settings")?.optLong(k, d) ?: d

    // ——— Chaînes suivies ———
    @Synchronized fun subs(): List<Chan> = objs("subs").map { Chan(it.optString("url"), it.optString("name"), it.s("avatar")) }
        .sortedBy { it.name.lowercase() }
    @Synchronized fun isFollowing(url: String) = subs().any { it.url == url }
    @Synchronized fun follow(c: Chan) {
        root.put("subs", JSONArray((subs().filterNot { it.url == c.url } + c).map {
            JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar)
        })); save()
    }
    @Synchronized fun unfollow(url: String) {
        root.put("subs", JSONArray(subs().filterNot { it.url == url }.map {
            JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar)
        })); save()
    }

    // ——— Playlists ———
    data class Playlist(val id: String, val name: String, val tracks: List<Track>)
    @Synchronized fun playlists(): List<Playlist> = objs("playlists").map { o ->
        val a = o.optJSONArray("tracks") ?: JSONArray()
        Playlist(o.optString("id"), o.optString("name"), (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::trackOf))
    }
    private fun savePlaylists(l: List<Playlist>) {
        root.put("playlists", JSONArray(l.map { p -> JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray(p.tracks.map(::trackJson))) }))
        save()
    }
    @Synchronized fun createPlaylist(name: String): Playlist {
        val p = Playlist(System.currentTimeMillis().toString(), name, emptyList())
        savePlaylists(playlists() + p); return p
    }
    @Synchronized fun addToPlaylist(id: String, t: Track) =
        savePlaylists(playlists().map { if (it.id == id) it.copy(tracks = it.tracks.filterNot { x -> x.url == t.url } + t) else it })
    @Synchronized fun removeFromPlaylist(id: String, url: String) =
        savePlaylists(playlists().map { if (it.id == id) it.copy(tracks = it.tracks.filterNot { x -> x.url == url }) else it })
    @Synchronized fun deletePlaylist(id: String) = savePlaylists(playlists().filterNot { it.id == id })

    // ——— Albums enregistrés ———
    @Synchronized fun savedAlbums(): List<Album> = objs("albums").map { Album(it.optString("url"), it.optString("title"), it.s("artist"), it.s("thumb")) }
    @Synchronized fun isAlbumSaved(url: String) = savedAlbums().any { it.url == url }
    @Synchronized fun toggleAlbum(a: Album): Boolean {
        val l = savedAlbums()
        val add = l.none { it.url == a.url }
        val n = if (add) listOf(a) + l else l.filterNot { it.url == a.url }
        root.put("albums", JSONArray(n.map { JSONObject().put("url", it.url).put("title", it.title).put("artist", it.artist).put("thumb", it.thumb) }))
        save(); return add
    }

    // ——— Téléchargements ———
    data class Download(val path: String, val title: String, val sub: String?, val thumb: String?, val source: String, val kind: String)
    @Synchronized fun downloads(): List<Download> = objs("downloads").map {
        Download(it.optString("path"), it.optString("title"), it.s("sub"), it.s("thumb"), it.optString("source"), it.optString("kind"))
    }.filter { File(it.path).exists() }
    @Synchronized fun addDownload(d: Download) {
        val l = listOf(d) + downloads().filterNot { it.path == d.path }
        root.put("downloads", JSONArray(l.map {
            JSONObject().put("path", it.path).put("title", it.title).put("sub", it.sub).put("thumb", it.thumb)
                .put("source", it.source).put("kind", it.kind)
        })); save()
    }
    @Synchronized fun removeDownload(path: String) {
        root.put("downloads", JSONArray(downloads().filterNot { it.path == path }.map {
            JSONObject().put("path", it.path).put("title", it.title).put("sub", it.sub).put("thumb", it.thumb)
                .put("source", it.source).put("kind", it.kind)
        })); save()
    }

    /**
     * Import d'une sauvegarde du téléphone (Réglages → Sauvegarder tout) : abonnements, podcasts,
     * titres likés, playlists, historique et positions de lecture. Fusionné avec ce qui est déjà là.
     */
    @Synchronized fun importPhone(file: File): String {
        val r = JSONObject(file.readText())
        require(r.optString("app") == "lecteur") { "ce n'est pas une sauvegarde de Wire (téléphone)" }
        val st = r.optJSONObject("store") ?: JSONObject()
        fun v(k: String): String? = st.optJSONObject(k)?.optString("v")?.ifEmpty { null }
        fun arrOf(k: String): List<JSONObject> = v(k)?.let { s -> runCatching { JSONArray(s) }.getOrNull() }
            ?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        var n = 0
        arrOf("podcasts").forEach { o ->
            val feed = o.optString("feed").ifEmpty { o.optString("feedUrl") }
            if (feed.isNotEmpty() && !isSubscribed(feed)) { subscribe(Podcast(feed, o.optString("title"), o.s("author"), o.s("art") ?: o.s("artwork"))); n++ }
        }
        arrOf("subs").forEach { o -> if (!isFollowing(o.optString("url"))) { follow(Chan(o.optString("url"), o.optString("name"), o.s("avatar"))); n++ } }
        val likes = likes()
        arrOf("likes").map(::trackOf).filter { t -> likes.none { it.url == t.url } }.let { add ->
            if (add.isNotEmpty()) { root.put("likes", JSONArray((likes + add).map(::trackJson))); n += add.size }
        }
        if (recentTracks().isEmpty()) root.put("recentTracks", JSONArray(arrOf("recentTracks").map(::trackOf).map(::trackJson)))
        if (watched().isEmpty()) root.put("watched", JSONArray(arrOf("watched").map(::vidOf).map(::vidJson)))
        arrOf("recentEps").forEach { o ->
            addRecentEpisode(Episode(o.optString("title"), o.optString("audioUrl"), o.optLong("date"), o.optLong("duration"),
                o.s("image"), o.optString("podcastTitle"), o.s("podcastArt"), o.optString("feedUrl")))
        }
        arrOf("playlists").forEach { o ->
            val a = o.optJSONArray("tracks") ?: JSONArray()
            val p = Playlist(o.optString("id"), o.optString("name"), (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::trackOf))
            if (playlists().none { it.id == p.id }) { savePlaylists(playlists() + p); n++ }
        }
        arrOf("savedAlbums").forEach { o ->
            val a = Album(o.optString("url"), o.optString("title"), o.s("artist"), o.s("thumb"))
            if (!isAlbumSaved(a.url)) toggleAlbum(a)
        }
        // Positions : en cours + écoutés
        v("positions")?.let { s -> runCatching { JSONObject(s) }.getOrNull() }?.let { o ->
            o.keys().forEach { k -> if (position(k) == 0L) { val ms = o.optLong(k); if (ms != 0L) setPosition(k, ms) } }
        }
        v("played")?.let { s -> runCatching { JSONArray(s) }.getOrNull() }?.let { a ->
            for (i in 0 until a.length()) a.optString(i).ifEmpty { null }?.let { if (position(it) == 0L) setPosition(it, -1) }
        }
        save()
        return "$n éléments ajoutés (podcasts, chaînes, titres likés, playlists) + historique et positions"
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
        root.put("watched", JSONArray(l.take(300).map(::vidJson))); touch(); save()
    }

    // ——— Titres écoutés ———
    private fun trackJson(t: Track) = JSONObject().put("url", t.url).put("title", t.title).put("artist", t.artist)
        .put("thumb", t.thumb).put("duration", t.duration)
    private fun trackOf(o: JSONObject) = Track(o.optString("url"), o.optString("title"), o.s("artist"), o.s("thumb"), o.optLong("duration"))

    @Synchronized fun recentTracks(): List<Track> = objs("recentTracks").map(::trackOf)
    @Synchronized fun addRecentTrack(t: Track) {
        val l = listOf(t) + recentTracks().filterNot { it.url == t.url }
        root.put("recentTracks", JSONArray(l.take(200).map(::trackJson))); touch(); save()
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
        root.put("recentEps", JSONArray(l.take(60).map(::epJson))); touch(); save()
    }

    // ——— Positions de lecture (ms) ; -1 = écouté / vu jusqu'au bout ———
    private fun pos(): JSONObject = root.optJSONObject("positions") ?: JSONObject().also { root.put("positions", it) }
    /** Fin d'adresse d'un épisode : retrouve sa position si le podcast a changé l'adresse (suivi d'audience…). */
    private fun podTail(id: String): String? {
        if (!id.startsWith("pod:")) return null
        val segs = id.removePrefix("pod:").substringBefore('#').substringBefore('?').split('/').filter { it.isNotEmpty() }
        if (segs.size < 3) return null
        return segs.takeLast(2).joinToString("/").lowercase().takeIf { it.length >= 16 }
    }
    private var tails: HashMap<String, String>? = null
    private fun stored(id: String): String {
        val p = pos()
        if (p.has(id)) return id
        val t = podTail(id) ?: return id
        val h = tails ?: HashMap<String, String>().also { h -> p.keys().forEach { k -> podTail(k)?.let { h[it] = k } }; tails = h }
        return h[t] ?: id
    }
    @Synchronized fun position(id: String): Long = pos().optLong(stored(id), 0)
    @Synchronized fun setPosition(id: String, ms: Long) {
        val p = pos()
        stored(id).takeIf { it != id }?.let { p.remove(it); posTime().remove(it) }
        tails = null
        if (ms == 0L) p.remove(id) else p.put(id, ms)
        val t = posTime()
        // Moment de la mise à jour (aussi pour « vu / écouté ») : la plus récente gagne à la synchronisation
        if (ms != 0L) t.put(id, System.currentTimeMillis()) else t.remove(id)
        // Taille limitée : les positions en cours d'abord, puis les écoutés
        if (p.length() > 6000) p.keys().asSequence().toList()
            .sortedWith(compareBy<String>({ p.optLong(it) > 0 }, { t.optLong(it) })) // écoutés les plus anciens d'abord
            .take(p.length() - 5000).forEach { p.remove(it); t.remove(it) }
        save()
    }
    @Synchronized fun setPositions(ids: Collection<String>, ms: Long) { ids.forEach { setPosition(it, ms) } }
    /** Lectures commencées, la plus récente d'abord. */
    @Synchronized fun started(): List<String> {
        val t = root.optJSONObject("posTime") ?: JSONObject()
        return pos().keys().asSequence().filter { pos().optLong(it) > 0 }.sortedByDescending { t.optLong(it) }.toList()
    }

    // ——— Artistes suivis (venus du téléphone) ———
    private fun artistJson(a: Artist) = JSONObject().put("url", a.url).put("name", a.name).put("thumb", a.thumb)
    @Synchronized fun savedArtists(): List<Artist> = objs("artists").map { Artist(it.optString("url"), it.optString("name"), it.s("thumb")) }

    // ——— Synchronisation avec le téléphone (voir Sync.kt) ———
    private fun posTime(): JSONObject = root.optJSONObject("posTime") ?: JSONObject().also { root.put("posTime", it) }

    /** Moment de la dernière activité (vidéo vue, titre ou épisode écouté) : départage les historiques. */
    private fun touch() { root.put("recentAt", System.currentTimeMillis()) }

    /** Seuls les liens YouTube et les épisodes se partagent (pas les fichiers ni la radio). */
    private fun syncable(id: String) = id.startsWith("http") || id.startsWith("pod:")

    private fun albumJson(a: Album) = JSONObject().put("url", a.url).put("title", a.title).put("artist", a.artist).put("thumb", a.thumb)
    fun episodeOf(o: JSONObject) = Episode(o.optString("title"), o.optString("audioUrl"), o.optLong("date"), o.optLong("duration"),
        o.s("image"), o.optString("podcastTitle"), o.s("podcastArt"), o.optString("feedUrl"))

    /** Dernière vidéo ou dernier épisode commencé, pour « Reprendre » sur l'autre appareil. */
    @Synchronized fun lastPlayed(): JSONObject? {
        val t = posTime()
        val ids = started().filter(::syncable)
        if (ids.isEmpty()) return null
        val vids = watched().associateBy { it.url }
        val eps = recentEpisodes().associateBy { it.id }
        for (id in ids.take(30)) {
            val base = JSONObject().put("id", id).put("position", position(id)).put("updatedAt", t.optLong(id))
            val v = vids[id]
            if (v != null) return base.put("kind", "video").put("url", v.url).put("title", v.title).put("sub", v.uploader).put("thumb", v.thumb)
            val e = eps[id]
            if (e != null) return base.put("kind", "episode").put("url", e.audioUrl).put("title", e.title).put("sub", e.podcastTitle)
                .put("thumb", e.image ?: e.podcastArt).put("episode", epJson(e))
        }
        return null
    }

    /** Tout ce qui se synchronise, au format partagé avec le téléphone (version 1). */
    @Synchronized fun syncJson(device: String): JSONObject {
        val p = pos()
        val t = posTime()
        val positions = JSONObject()
        p.keys().forEach { k ->
            val ms = p.optLong(k)
            if (ms != 0L && syncable(k)) positions.put(k, JSONObject().put("ms", ms).put("t", t.optLong(k)))
        }
        val o = JSONObject().put("app", "wire-sync").put("version", 1).put("device", device)
            .put("time", System.currentTimeMillis()).put("recentAt", root.optLong("recentAt"))
            .put("subs", JSONArray(subs().map { JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar) }))
            .put("podcasts", JSONArray(podcasts().map(::podJson)))
            .put("likes", JSONArray(likes().map(::trackJson)))
            .put("recentTracks", JSONArray(recentTracks().map(::trackJson)))
            .put("playlists", JSONArray(playlists().map { pl ->
                JSONObject().put("id", pl.id).put("name", pl.name).put("tracks", JSONArray(pl.tracks.map(::trackJson)))
            }))
            .put("savedAlbums", JSONArray(savedAlbums().map(::albumJson)))
            .put("savedArtists", JSONArray(savedArtists().map(::artistJson)))
            .put("watched", JSONArray(watched().filter { syncable(it.url) }.map(::vidJson)))
            .put("recentEpisodes", JSONArray(recentEpisodes().map(::epJson)))
            .put("positions", positions)
        lastPlayed()?.let { o.put("last", it) }
        return o
    }

    /**
     * Fusionne les données du téléphone : listes réunies (sans doublon), historiques mêlés
     * (le plus récent d'abord), positions : la plus récente gagne. Rend le nombre d'éléments nouveaux.
     */
    @Synchronized fun mergeSync(o: JSONObject): Int {
        var n = 0
        fun list(k: String): List<JSONObject> =
            o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

        list("subs").forEach { c ->
            val url = c.optString("url")
            if (url.isNotEmpty() && !isFollowing(url)) { follow(Chan(url, c.optString("name").ifEmpty { url }, c.s("avatar"))); n++ }
        }
        list("podcasts").forEach { p ->
            val feed = p.optString("feedUrl").ifEmpty { p.optString("feed") }
            if (feed.isNotEmpty() && !isSubscribed(feed)) {
                subscribe(Podcast(feed, p.optString("title").ifEmpty { feed }, p.s("author"), p.s("artwork") ?: p.s("art"))); n++
            }
        }
        val lk = likes()
        val haveLikes = lk.map { it.url }.toHashSet()
        val newLikes = list("likes").map(::trackOf).filter { it.url.isNotEmpty() && haveLikes.add(it.url) }
        if (newLikes.isNotEmpty()) { root.put("likes", JSONArray((lk + newLikes).map(::trackJson))); n += newLikes.size }

        val al = savedAlbums()
        val haveAl = al.map { it.url }.toHashSet()
        val newAl = list("savedAlbums").map { Album(it.optString("url"), it.optString("title"), it.s("artist"), it.s("thumb")) }
            .filter { it.url.isNotEmpty() && haveAl.add(it.url) }
        if (newAl.isNotEmpty()) { root.put("albums", JSONArray((al + newAl).map(::albumJson))); n += newAl.size }

        val ar = savedArtists()
        val haveAr = ar.map { it.url }.toHashSet()
        val newAr = list("savedArtists").map { Artist(it.optString("url"), it.optString("name"), it.s("thumb")) }
            .filter { it.url.isNotEmpty() && haveAr.add(it.url) }
        if (newAr.isNotEmpty()) { root.put("artists", JSONArray((ar + newAr).map(::artistJson))); n += newAr.size }

        val pls = playlists().toMutableList()
        var plChanged = false
        list("playlists").forEach { po ->
            val id = po.optString("id")
            if (id.isEmpty()) return@forEach
            val a = po.optJSONArray("tracks") ?: JSONArray()
            val tr = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::trackOf).filter { it.url.isNotEmpty() }
            val i = pls.indexOfFirst { it.id == id }
            if (i < 0) {
                pls += Playlist(id, po.optString("name").ifEmpty { "Playlist" }, tr.distinctBy { it.url }); n++; plChanged = true
            } else {
                val cur = pls[i]
                val have = cur.tracks.map { it.url }.toHashSet()
                val add = tr.filter { have.add(it.url) }
                if (add.isNotEmpty()) { pls[i] = cur.copy(tracks = cur.tracks + add); n += add.size; plChanged = true }
            }
        }
        if (plChanged) savePlaylists(pls)

        // Historiques : celui de l'appareil le plus récemment utilisé passe devant
        val remoteAt = o.optLong("recentAt")
        val remoteFirst = remoteAt > root.optLong("recentAt")
        fun <T> merge(local: List<T>, remote: List<T>, key: (T) -> String, max: Int): List<T>? {
            val have = local.map(key).toHashSet()
            val fresh = remote.filter { key(it).isNotEmpty() && key(it) !in have }
            if (fresh.isEmpty()) return null
            n += fresh.size
            val mine = local.associateBy(key)
            return (if (remoteFirst) remote + local else local + remote).filter { key(it).isNotEmpty() }
                .distinctBy(key).map { mine[key(it)] ?: it }.take(max)
        }
        merge(watched(), list("watched").map(::vidOf), { it.url }, 300)?.let { l -> root.put("watched", JSONArray(l.map(::vidJson))) }
        merge(recentTracks(), list("recentTracks").map(::trackOf), { it.url }, 200)?.let { l -> root.put("recentTracks", JSONArray(l.map(::trackJson))) }
        merge(recentEpisodes(), list("recentEpisodes").map(::episodeOf), { it.audioUrl }, 60)?.let { l ->
            root.put("recentEps", JSONArray(l.map(::epJson)))
        }
        if (remoteFirst) root.put("recentAt", remoteAt)

        // Positions de lecture : la plus récente gagne
        o.optJSONObject("positions")?.let { remote ->
            val p = pos()
            val t = posTime()
            for (id in remote.keys().asSequence().toList()) {
                val e = remote.optJSONObject(id) ?: continue
                val ms = e.optLong("ms")
                val at = e.optLong("t")
                if (ms == 0L || !syncable(id)) continue
                val cur = p.optLong(id, 0)
                val ct = t.optLong(id, 0)
                if (cur == ms) {
                    if (at > ct) t.put(id, at)
                } else if (cur == 0L || at > ct) {
                    p.put(id, ms)
                    if (at > 0) t.put(id, at) else t.remove(id)
                    n++
                }
            }
            tails = null
        }
        save()
        return n
    }
}
