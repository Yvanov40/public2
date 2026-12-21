package fr.lecteur

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/** Historique (recherches, vidéos lues), téléchargements et dossiers, en local. */
object Store {
    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())

    /** Appelé (sur le fil principal) quand la liste des téléchargements change. */
    var onChange: (() -> Unit)? = null

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(Profiles.file("store"), Context.MODE_PRIVATE)
        positions = null
        played = null
        times = null
        tails = null; dislikeCache = null
    }

    class Download(
        val uri: String, val title: String, val uploader: String?,
        val thumb: String?, val video: Boolean, val source: String, val path: String? = null
    )

    private fun arr(key: String) = try {
        JSONArray(prefs.getString(key, "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun put(key: String, a: JSONArray) = prefs.edit().putString(key, a.toString()).apply()

    private fun strings(key: String): List<String> = arr(key).let { a -> List(a.length()) { a.optString(it) } }

    private fun objects(key: String): List<JSONObject> =
        arr(key).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    private fun JSONObject.str(k: String) = optString(k).ifEmpty { null }

    // ——— Recherches ———
    @Synchronized fun searches(): List<String> = strings("searches")

    @Synchronized fun addSearch(q: String) {
        put("searches", JSONArray(listOf(q) + searches().filterNot { it.equals(q, true) }.take(29)))
    }

    @Synchronized fun removeSearch(q: String) = put("searches", JSONArray(searches().filterNot { it == q }))

    // ——— Vidéos lues ———
    @Synchronized fun watched(): List<Vid> = objects("watched").map {
        Vid(
            it.optString("url"), it.optString("title"), it.str("uploader"), it.str("uploaderUrl"),
            it.str("thumb"), it.optLong("duration"),
            Yt.meta(it.str("uploader"), it.optLong("views", -1), it.optLong("date")).ifEmpty { null },
            it.optLong("date"), it.optLong("views", -1)
        )
    }

    @Synchronized fun addWatched(v: Vid) {
        if (watched().firstOrNull()?.url != v.url) Stats.video(v)
        val list = listOf(v) + watched().filterNot { it.url == v.url }.take(49)
        put("watched", JSONArray(list.map {
            JSONObject().put("url", it.url).put("title", it.title).put("uploader", it.uploader)
                .put("uploaderUrl", it.uploaderUrl).put("thumb", it.thumb).put("duration", it.duration)
                .put("date", it.date).put("views", it.views)
        }))
        touch()
    }

    @Synchronized fun clearSearches() = put("searches", JSONArray())

    @Synchronized fun clearWatched() = put("watched", JSONArray())

    // ——— Abonnements ———
    @Synchronized fun subs(): List<Chan> = objects("subs").map {
        Chan(it.optString("url"), it.optString("name"), it.str("avatar"))
    }.sortedBy { it.name.lowercase() }

    @Synchronized fun isSubscribed(url: String) = subs().any { it.url == url }

    @Synchronized fun subscribe(c: Chan) {
        val list = subs().filterNot { it.url == c.url } + c
        put("subs", JSONArray(list.map {
            JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar)
        }))
    }

    @Synchronized fun unsubscribe(url: String) {
        put("subs", JSONArray(subs().filterNot { it.url == url }.map {
            JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar)
        }))
    }

    // ——— Podcasts ———
    @Synchronized fun podcasts(): List<Podcast> = objects("podcasts").map {
        Podcast(it.optString("feed"), it.optString("title"), it.str("author"), it.str("art"))
    }.sortedBy { it.title.lowercase() }

    @Synchronized fun isPodSubscribed(feed: String) = podcasts().any { it.feedUrl == feed }

    private fun savePodcasts(list: List<Podcast>) = put("podcasts", JSONArray(list.map {
        JSONObject().put("feed", it.feedUrl).put("title", it.title).put("author", it.author).put("art", it.artwork)
    }))

    @Synchronized fun subscribePodcast(p: Podcast) = savePodcasts(podcasts().filterNot { it.feedUrl == p.feedUrl } + p)

    @Synchronized fun unsubscribePodcast(feed: String) = savePodcasts(podcasts().filterNot { it.feedUrl == feed })

    private var positions: LinkedHashMap<String, Long>? = null
    private var played: LinkedHashSet<String>? = null
    /** Moment (ms) de la dernière mise à jour de chaque position : la plus récente gagne à la synchronisation. */
    private var times: LinkedHashMap<String, Long>? = null

    private fun timesMap(): LinkedHashMap<String, Long> = times ?: LinkedHashMap<String, Long>().also { m ->
        try {
            val o = JSONObject(prefs.getString("posTime", "{}")!!)
            o.keys().forEach { k -> m[k] = o.optLong(k) }
        } catch (_: Exception) {
        }
        times = m
    }

    private fun saveTimes(m: LinkedHashMap<String, Long>) {
        while (m.size > 9000) m.remove(m.keys.first())
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString("posTime", o.toString()).apply()
    }

    private fun positionsMap(): LinkedHashMap<String, Long> = positions ?: LinkedHashMap<String, Long>().also { m ->
        try {
            val o = JSONObject(prefs.getString("positions", "{}")!!)
            o.keys().forEach { k -> m[k] = o.optLong(k) }
        } catch (_: Exception) {
        }
        positions = m
    }

    /** Écoutés / vus jusqu'au bout : liste séparée, bien plus longue que les positions. */
    private fun playedSet(): LinkedHashSet<String> = played ?: LinkedHashSet<String>().also { set ->
        try {
            val a = JSONArray(prefs.getString("played", "[]")!!)
            for (i in 0 until a.length()) set += a.getString(i)
        } catch (_: Exception) {
        }
        // Reprise des anciens « -1 » rangés avec les positions
        val m = positionsMap()
        val old = m.filterValues { it < 0 }.keys
        if (old.isNotEmpty()) {
            set += old
            old.forEach { m.remove(it) }
            savePositions(m)
            played = set
            savePlayed(set)
        }
        played = set
    }

    private fun savePositions(m: LinkedHashMap<String, Long>) {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v) }
        prefs.edit().putString("positions", o.toString()).apply()
    }

    private fun savePlayed(set: LinkedHashSet<String>) {
        while (set.size > 8000) set.remove(set.first())
        prefs.edit().putString("played", JSONArray(set.toList()).toString()).apply()
    }

    /**
     * Fin d'adresse d'un épisode (« dossier/fichier.mp3 », sans paramètres) : certains podcasts changent
     * l'adresse de leurs épisodes (mesure d'audience ajoutée, paramètres de suivi…). On retrouve ainsi
     * la position et le « déjà écouté » enregistrés sous l'ancienne adresse.
     */
    private fun podTail(id: String): String? {
        if (!id.startsWith("pod:")) return null
        val segs = id.removePrefix("pod:").substringBefore('#').substringBefore('?').split('/').filter { it.isNotEmpty() }
        if (segs.size < 3) return null
        return segs.takeLast(2).joinToString("/").lowercase().takeIf { it.length >= 16 }
    }

    private var tails: HashMap<String, String>? = null

    private fun tailIndex(): HashMap<String, String> = tails ?: HashMap<String, String>().also { h ->
        positionsMap().keys.forEach { k -> podTail(k)?.let { h[it] = k } }
        playedSet().forEach { k -> podTail(k)?.let { h[it] = k } }
        tails = h
    }

    /** L'identifiant sous lequel la position de [id] est enregistrée (lui-même, ou son ancienne adresse). */
    private fun stored(id: String): String {
        if (id in playedSet() || positionsMap().containsKey(id)) return id
        return podTail(id)?.let { tailIndex()[it] } ?: id
    }

    /** Où en était la lecture (ms) ; 0 = jamais commencé ; -1 = vu / écouté jusqu'au bout. */
    @Synchronized fun position(id: String): Long {
        val k = stored(id)
        return if (k in playedSet()) -1 else positionsMap()[k] ?: 0
    }

    @Synchronized fun setPosition(id: String, ms: Long) = setPositions(listOf(id), ms)

    /** Même chose pour plusieurs à la fois (tout marquer comme écouté…). */
    @Synchronized fun setPositions(ids: Collection<String>, ms: Long) {
        val set = playedSet()
        val m = positionsMap()
        val tm = timesMap()
        val now = System.currentTimeMillis()
        val before = set.size
        ids.forEach { id ->
            // Ancienne adresse du même épisode : remplacée par la nouvelle
            stored(id).takeIf { it != id }?.let { m.remove(it); set.remove(it); tm.remove(it) }
            m.remove(id)
            set.remove(id)
            tm.remove(id)
            if (ms < 0) set += id else if (ms != 0L) m[id] = ms // les plus récents à la fin
            if (ms != 0L) tm[id] = now
        }
        // Limite la taille : on garde les 2000 dernières positions
        while (m.size > 2000) m.remove(m.keys.first())
        tails = null; dislikeCache = null
        savePositions(m)
        // La liste des écoutés est longue : réécrite seulement si elle a changé
        if (ms < 0 || set.size != before) savePlayed(set)
        saveTimes(tm)
    }

    /** Date (ms) de la dernière nouveauté vue pour un flux ou une chaîne. */
    @Synchronized fun lastSeen(key: String): Long = prefs.getLong("seen_$key", 0)

    @Synchronized fun setLastSeen(key: String, ms: Long) = prefs.edit().putLong("seen_$key", ms).apply()

    /** Dernière ouverture d'un podcast dans l'appli (pastille « nouvel épisode »). */
    @Synchronized fun podOpened(feed: String): Long = prefs.getLong("podOpened_$feed", 0)
    @Synchronized fun setPodOpened(feed: String) = prefs.edit().putLong("podOpened_$feed", System.currentTimeMillis()).apply()

    /** Dernière ouverture d'une chaîne (pastille « nouvelle vidéo »). */
    @Synchronized fun chanOpened(url: String): Long = prefs.getLong("chanOpened_$url", 0)
    @Synchronized fun setChanOpened(url: String) = prefs.edit().putLong("chanOpened_$url", System.currentTimeMillis()).apply()

    /** Sorties d'un artiste déjà vues (albums, singles) et pastille « nouvelle sortie ». */
    @Synchronized fun artistSeen(url: String): Set<String> = prefs.getStringSet("artistSeen_$url", null) ?: emptySet()
    @Synchronized fun setArtistSeen(url: String, ids: Set<String>) =
        prefs.edit().putStringSet("artistSeen_$url", HashSet(ids)).putBoolean("artistNew_$url", false).apply()
    @Synchronized fun artistNew(url: String): Boolean = prefs.getBoolean("artistNew_$url", false)
    @Synchronized fun setArtistNew(url: String) = prefs.edit().putBoolean("artistNew_$url", true).apply()
    @Synchronized fun artistsChecked(): Long = prefs.getLong("artistsChecked", 0)
    @Synchronized fun setArtistsChecked() = prefs.edit().putLong("artistsChecked", System.currentTimeMillis()).apply()

    // ——— Musique : likes, playlists, écoutés récemment ———
    private fun trackJson(t: Track) = JSONObject().put("url", t.url).put("title", t.title).put("artist", t.artist)
        .put("artistUrl", t.artistUrl).put("thumb", t.thumb).put("duration", t.duration).put("album", t.album)

    private fun trackOf(o: JSONObject) = Track(
        o.optString("url"), o.optString("title"), o.str("artist"), o.str("artistUrl"),
        o.str("thumb"), o.optLong("duration"), o.str("album")
    )

    private fun tracks(key: String): List<Track> = objects(key).map(::trackOf)
    private fun saveTracks(key: String, list: List<Track>) = put(key, JSONArray(list.map(::trackJson)))

    // ——— Épisodes écoutés récemment (pour « Reprendre ») ———
    @Synchronized fun recentEpisodes(): List<Episode> = objects("recentEps").map { o ->
        Episode(
            Pod.clean(o.optString("title")), o.optString("audioUrl"), o.optLong("date"), o.optLong("duration"),
            o.str("image"), Pod.clean(o.optString("podcastTitle")), o.str("podcastArt"), o.optString("feedUrl")
        )
    }

    @Synchronized fun addRecentEpisode(e: Episode) {
        if (recentEpisodes().firstOrNull()?.audioUrl != e.audioUrl) Stats.episode(e)
        val list = listOf(e) + recentEpisodes().filterNot { it.audioUrl == e.audioUrl }
        put("recentEps", JSONArray(list.take(40).map { x ->
            JSONObject().put("title", x.title).put("audioUrl", x.audioUrl).put("date", x.date)
                .put("duration", x.duration).put("image", x.image).put("podcastTitle", x.podcastTitle)
                .put("podcastArt", x.podcastArt).put("feedUrl", x.feedUrl)
        }))
        touch()
    }

    // ——— « À écouter » : épisodes mis de côté ———
    @Synchronized fun later(): List<Episode> = objects("laterEps").map(::episodeOf)
    @Synchronized fun isLater(audioUrl: String) = later().any { it.audioUrl == audioUrl }
    @Synchronized fun addLater(es: List<Episode>) {
        val list = later().filterNot { o -> es.any { it.audioUrl == o.audioUrl } } + es
        put("laterEps", JSONArray(list.distinctBy { it.audioUrl }.take(200).map(::epJson)))
        touch()
    }
    @Synchronized fun removeLater(audioUrl: String) {
        put("laterEps", JSONArray(later().filterNot { it.audioUrl == audioUrl }.map(::epJson)))
        touch()
    }

    // ——— Vitesse retenue par podcast ou par chaîne ———
    @Synchronized fun speedFor(key: String): Float? = prefs.getFloat("speed_$key", 0f).takeIf { it > 0f }
    @Synchronized fun setSpeedFor(key: String, v: Float) = prefs.edit().putFloat("speed_$key", v).apply()

    /** Identifiants des lectures commencées, la plus récente d'abord. */
    @Synchronized fun startedIds(): List<String> = positionsMap().filterValues { it > 0 }.keys.reversed()

    @Synchronized fun likes(): List<Track> = tracks("likes")
    @Synchronized fun isLiked(url: String) = likes().any { it.url == url }
    @Synchronized fun toggleLike(t: Track): Boolean {
        val l = likes()
        return if (l.any { it.url == t.url }) {
            saveTracks("likes", l.filterNot { it.url == t.url }); false
        } else {
            saveTracks("likes", listOf(t) + l); true
        }
    }

    @Synchronized fun recentTracks(): List<Track> = tracks("recentTracks")
    // ——— Dernière écoute de musique (liste, titre, position), pour le bandeau « Reprendre » ———
    class MusicSession(val tracks: List<Track>, val index: Int, val pos: Long, val at: Long)

    @Synchronized fun saveMusicSession(list: List<Track>, index: Int) {
        // On garde une fenêtre autour du titre en cours (les listes peuvent être très longues)
        val from = (index - 20).coerceAtLeast(0)
        val part = list.subList(from, minOf(list.size, index + 100)).filterNot { it.local }
        val i = part.indexOf(list.getOrNull(index)).takeIf { it >= 0 } ?: return
        prefs.edit().putString("musicSession", JSONArray(part.map(::trackJson)).toString())
            .putInt("musicIndex", i).putLong("musicPos", 0).putLong("musicAt", System.currentTimeMillis()).apply()
    }

    @Synchronized fun setMusicPos(ms: Long) {
        prefs.edit().putLong("musicPos", ms).putLong("musicAt", System.currentTimeMillis()).apply()
    }

    @Synchronized fun musicSession(): MusicSession? {
        val list = tracks("musicSession").ifEmpty { return null }
        val i = prefs.getInt("musicIndex", 0).coerceIn(0, list.size - 1)
        return MusicSession(list, i, prefs.getLong("musicPos", 0), prefs.getLong("musicAt", 0))
    }

    /** Heure d'écoute de chaque titre récent (pour les ranger avec les vidéos et épisodes). */
    @Synchronized fun trackAt(url: String): Long = try {
        JSONObject(prefs.getString("trackAt", "{}") ?: "{}").optLong(url)
    } catch (_: Exception) { 0L }

    @Synchronized fun addRecentTrack(t: Track) {
        val at = try { JSONObject(prefs.getString("trackAt", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        at.put(t.url, System.currentTimeMillis())
        if (at.length() > 80) {
            val keep = (listOf(t) + recentTracks()).take(60).map { it.url }.toSet()
            at.keys().asSequence().toList().filter { it !in keep }.forEach { at.remove(it) }
        }
        prefs.edit().putString("trackAt", at.toString()).apply()
        saveTracks("recentTracks", (listOf(t) + recentTracks().filterNot { it.url == t.url }).take(60))
        touch()
    }

    // Albums et artistes : enregistrés (« Mes albums », « Mes artistes ») et récents
    private fun albumJson(a: Music.Album) = JSONObject().put("url", a.url).put("title", a.title)
        .put("artist", a.artist).put("thumb", a.thumb).put("count", a.count)

    private fun albums(key: String): List<Music.Album> = objects(key).map {
        Music.Album(it.optString("url"), it.optString("title"), it.str("artist"), it.str("thumb"), it.optLong("count", -1))
    }

    private fun saveAlbums(key: String, l: List<Music.Album>) = put(key, JSONArray(l.map(::albumJson)))

    private fun artistJson(a: Music.Artist) = JSONObject().put("url", a.url).put("name", a.name).put("thumb", a.thumb)

    private fun artists(key: String): List<Music.Artist> = objects(key).map {
        Music.Artist(it.optString("url"), it.optString("name"), it.str("thumb"))
    }

    private fun saveArtists(key: String, l: List<Music.Artist>) = put(key, JSONArray(l.map(::artistJson)))

    @Synchronized fun savedAlbums() = albums("savedAlbums")
    @Synchronized fun isAlbumSaved(url: String) = savedAlbums().any { it.url == url }
    @Synchronized fun toggleAlbum(a: Music.Album): Boolean {
        val l = savedAlbums()
        return if (l.any { it.url == a.url }) { saveAlbums("savedAlbums", l.filterNot { it.url == a.url }); false }
        else { saveAlbums("savedAlbums", listOf(a) + l); true }
    }

    @Synchronized fun recentAlbums() = albums("recentAlbums")
    // ——— « Je n'aime pas » (musique) : titres et artistes écartés des suggestions, radios et mix ———
    private fun artistKey(a: String?) = Music.clean(a)?.lowercase()

    @Synchronized fun dislikedTracks(): List<JSONObject> = objects("dislikedTracks")
    @Synchronized fun dislikedArtists(): List<String> = strings("dislikedArtists")

    @Synchronized fun dislikeTrack(t: Track) {
        val o = JSONObject().put("u", t.url).put("t", t.title)
        t.artist?.let { o.put("a", it) }
        put("dislikedTracks", JSONArray(listOf(o) + objects("dislikedTracks").filterNot { it.optString("u") == t.url }.take(499)))
        dislikeCache = null
    }

    @Synchronized fun dislikeArtist(name: String) {
        val k = artistKey(name) ?: return
        put("dislikedArtists", JSONArray((listOf(k) + strings("dislikedArtists").filterNot { it == k }).take(300)))
        dislikeCache = null
    }

    @Synchronized fun undislikeTrack(url: String) {
        put("dislikedTracks", JSONArray(objects("dislikedTracks").filterNot { it.optString("u") == url }))
        dislikeCache = null
    }

    @Synchronized fun undislikeArtist(key: String) {
        put("dislikedArtists", JSONArray(strings("dislikedArtists").filterNot { it == key }))
        dislikeCache = null
    }

    @Volatile private var dislikeCache: Pair<Set<String>, Set<String>>? = null

    /** Titre écarté, ou de un artiste écarté. */
    fun isDisliked(t: Track): Boolean {
        val c = dislikeCache ?: synchronized(this) {
            (objects("dislikedTracks").map { it.optString("u") }.toSet() to strings("dislikedArtists").toSet()).also { dislikeCache = it }
        }
        return t.url in c.first || (artistKey(t.artist)?.let { it in c.second } == true)
    }


    // ——— Accès rapide : ce qu'on a ouvert dernièrement (albums, artistes, playlists, podcasts, chaînes) ———
    class Opened(val kind: String, val url: String, val title: String, val sub: String?, val thumb: String?)

    @Synchronized fun opened(): List<Opened> = objects("opened").mapNotNull { o ->
        val k = o.str("k") ?: return@mapNotNull null
        val u = o.str("u") ?: return@mapNotNull null
        Opened(k, u, o.optString("t"), o.str("s"), o.str("i"))
    }

    @Synchronized fun addOpened(kind: String, url: String, title: String, sub: String?, thumb: String?) {
        if (title.isBlank()) return
        val old = opened().firstOrNull { it.kind == kind && it.url == url }
        val o = JSONObject().put("k", kind).put("u", url).put("t", title)
        sub?.let { o.put("s", it) }
        (thumb ?: old?.thumb)?.let { o.put("i", it) }
        val rest = objects("opened").filterNot { it.optString("k") == kind && it.optString("u") == url }
        put("opened", JSONArray(listOf(o) + rest.take(39)))
        if ("$kind|$url" in openedHidden()) put("openedHidden", JSONArray(strings("openedHidden").filterNot { it == "$kind|$url" }))
    }

    @Synchronized fun removeOpened(kind: String, url: String) {
        put("opened", JSONArray(objects("opened").filterNot { it.optString("k") == kind && it.optString("u") == url }))
        // Retiré à la main : ne revient pas par l'historique (jusqu'à la prochaine ouverture)
        put("openedHidden", JSONArray((listOf("$kind|$url") + strings("openedHidden")).distinct().take(200)))
    }

    @Synchronized fun openedHidden(): Set<String> = strings("openedHidden").toSet()

    @Synchronized fun addRecentAlbum(a: Music.Album) =
        saveAlbums("recentAlbums", (listOf(a) + recentAlbums().filterNot { it.url == a.url }).take(20))
    @Synchronized fun removeRecentAlbum(url: String) = saveAlbums("recentAlbums", recentAlbums().filterNot { it.url == url })

    /** Pochette rafraîchie (les liens d'image de YouTube expirent parfois). */
    @Synchronized fun updateAlbumThumb(url: String, thumb: String) {
        for (k in listOf("savedAlbums", "recentAlbums")) {
            val l = albums(k)
            if (l.any { it.url == url }) saveAlbums(k, l.map { if (it.url == url) it.copy(thumb = thumb) else it })
        }
    }

    @Synchronized fun updateArtistThumb(url: String, thumb: String) {
        for (k in listOf("savedArtists", "recentArtists")) {
            val l = artists(k)
            if (l.any { it.url == url }) saveArtists(k, l.map { if (it.url == url) it.copy(thumb = thumb) else it })
        }
    }

    @Synchronized fun savedArtists() = artists("savedArtists")
    @Synchronized fun isArtistSaved(url: String) = savedArtists().any { it.url == url }
    @Synchronized fun toggleArtist(a: Music.Artist): Boolean {
        val l = savedArtists()
        return if (l.any { it.url == a.url }) { saveArtists("savedArtists", l.filterNot { it.url == a.url }); false }
        else { saveArtists("savedArtists", listOf(a) + l); true }
    }

    @Synchronized fun recentArtists() = artists("recentArtists")
    @Synchronized fun addRecentArtist(a: Music.Artist) =
        saveArtists("recentArtists", (listOf(a) + recentArtists().filterNot { it.url == a.url }).take(20))
    @Synchronized fun removeRecentArtist(url: String) = saveArtists("recentArtists", recentArtists().filterNot { it.url == url })

    class Playlist(val id: String, val name: String, val tracks: List<Track>)

    @Synchronized fun playlists(): List<Playlist> = objects("playlists").map { o ->
        val arr = o.optJSONArray("tracks") ?: JSONArray()
        Playlist(o.optString("id"), o.optString("name"), (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::trackOf) })
    }

    private fun savePlaylists(list: List<Playlist>) = put("playlists", JSONArray(list.map { p ->
        JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray(p.tracks.map(::trackJson)))
    }))

    @Synchronized fun createPlaylist(name: String): String {
        val id = System.currentTimeMillis().toString(36)
        savePlaylists(playlists() + Playlist(id, name, emptyList()))
        return id
    }

    @Synchronized fun renamePlaylist(id: String, name: String) =
        savePlaylists(playlists().map { if (it.id == id) Playlist(id, name, it.tracks) else it })

    @Synchronized fun deletePlaylist(id: String) = savePlaylists(playlists().filterNot { it.id == id })

    @Synchronized fun addToPlaylist(id: String, t: Track) =
        savePlaylists(playlists().map { if (it.id == id) Playlist(id, it.name, it.tracks.filterNot { x -> x.url == t.url } + t) else it })

    @Synchronized fun removeFromPlaylist(id: String, index: Int) =
        savePlaylists(playlists().map { if (it.id == id) Playlist(id, it.name, it.tracks.filterIndexed { i, _ -> i != index }) else it })

    // ——— Téléchargements ———
    @Synchronized fun downloads(): List<Download> = objects("downloads").map {
        Download(
            it.optString("uri"), it.optString("title"), it.str("uploader"),
            it.str("thumb"), it.optBoolean("video"), it.optString("source"), it.str("path")
        )
    }

    private fun saveDownloads(list: List<Download>) {
        put("downloads", JSONArray(list.map {
            JSONObject().put("uri", it.uri).put("title", it.title).put("uploader", it.uploader)
                .put("thumb", it.thumb).put("video", it.video).put("source", it.source)
                .put("path", it.path)
        }))
        main.post { onChange?.invoke() }
    }

    @Synchronized fun addDownload(d: Download) = saveDownloads(listOf(d) + downloads())

    @Synchronized fun removeDownload(uri: String) = saveDownloads(downloads().filterNot { it.uri == uri })

    // ——— Dossiers du téléphone ———
    @Synchronized fun folders(): List<String> = strings("folders")

    @Synchronized fun addFolder(uri: String) {
        if (uri !in folders()) put("folders", JSONArray(folders() + uri))
    }

    @Synchronized fun removeFolder(uri: String) = put("folders", JSONArray(folders().filterNot { it == uri }))

    // ——— Synchronisation avec l'ordinateur (voir Sync.kt) ———
    /** Moment de la dernière activité (vidéo vue, titre ou épisode écouté) : départage les historiques. */
    private fun touch() = prefs.edit().putLong("recentAt", System.currentTimeMillis()).apply()

    /** Seuls les liens YouTube et les épisodes se partagent (pas les fichiers du téléphone). */
    /** Quand la position de [id] a été enregistrée (0 = inconnu). */
    @Synchronized fun positionAt(id: String): Long = timesMap()[stored(id)] ?: 0L

    private fun syncable(id: String) = id.startsWith("http") || id.startsWith("pod:")

    private fun vidJson(v: Vid) = JSONObject().put("url", v.url).put("title", v.title).put("uploader", v.uploader)
        .put("uploaderUrl", v.uploaderUrl).put("thumb", v.thumb).put("duration", v.duration)

    private fun vidOf(o: JSONObject) = Vid(
        o.optString("url"), o.optString("title"), o.str("uploader"), o.str("uploaderUrl"), o.str("thumb"), o.optLong("duration")
    )

    private fun epJson(x: Episode) = JSONObject().put("title", x.title).put("audioUrl", x.audioUrl).put("date", x.date)
        .put("duration", x.duration).put("image", x.image).put("podcastTitle", x.podcastTitle)
        .put("podcastArt", x.podcastArt).put("feedUrl", x.feedUrl)

    fun episodeOf(o: JSONObject) = Episode(
        Pod.clean(o.optString("title")), o.optString("audioUrl"), o.optLong("date"), o.optLong("duration"),
        o.str("image"), Pod.clean(o.optString("podcastTitle")), o.str("podcastArt"), o.optString("feedUrl")
    )

    /** Dernière vidéo ou dernier épisode commencé, pour « Reprendre » sur l'autre appareil. */
    @Synchronized fun lastPlayed(kind: String? = null): JSONObject? {
        playedSet()
        val m = positionsMap()
        val tm = timesMap()
        val ids = m.filter { (k, v) -> v > 0 && syncable(k) }.keys.reversed().sortedByDescending { tm[it] ?: 0L }
        if (ids.isEmpty()) return null
        val vids = watched().associateBy { it.url }
        val eps = recentEpisodes().associateBy { "pod:" + it.audioUrl }
        for (id in ids.take(30)) {
            val pos = m[id] ?: continue
            val base = JSONObject().put("id", id).put("position", pos).put("updatedAt", tm[id] ?: 0L)
            val v = vids[id]
            if (v != null && (kind == null || kind == "video")) {
                return base.put("kind", "video").put("url", v.url).put("title", v.title).put("sub", v.uploader).put("thumb", v.thumb)
            }
            val e = eps[id]
            if (e != null && (kind == null || kind == "episode")) {
                return base.put("kind", "episode").put("url", e.audioUrl).put("title", e.title).put("sub", e.podcastTitle)
                    .put("thumb", e.image ?: e.podcastArt).put("episode", epJson(e))
            }
        }
        return null
    }

    /** Tout ce qui se synchronise, au format partagé avec Wire pour ordinateur (version 1). */
    @Synchronized fun exportSync(device: String): JSONObject {
        val set = playedSet()
        val m = positionsMap()
        val tm = timesMap()
        val pos = JSONObject()
        m.forEach { (k, v) -> if (v > 0 && syncable(k)) pos.put(k, JSONObject().put("ms", v).put("t", tm[k] ?: 0L)) }
        set.forEach { k -> if (syncable(k)) pos.put(k, JSONObject().put("ms", -1L).put("t", tm[k] ?: 0L)) }
        val o = JSONObject().put("app", "wire-sync").put("version", 1).put("device", device)
            .put("time", System.currentTimeMillis()).put("recentAt", prefs.getLong("recentAt", 0))
            .put("subs", JSONArray(subs().map { JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar) }))
            .put("podcasts", JSONArray(podcasts().map {
                JSONObject().put("feedUrl", it.feedUrl).put("title", it.title).put("author", it.author).put("artwork", it.artwork)
            }))
            .put("likes", JSONArray(likes().filterNot { it.local }.map(::trackJson)))
            .put("recentTracks", JSONArray(recentTracks().filterNot { it.local }.map(::trackJson)))
            .put("playlists", JSONArray(playlists().map { p ->
                JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray(p.tracks.filterNot { it.local }.map(::trackJson)))
            }))
            .put("savedAlbums", JSONArray(savedAlbums().map(::albumJson)))
            .put("savedArtists", JSONArray(savedArtists().map(::artistJson)))
            .put("watched", JSONArray(watched().filter { syncable(it.url) }.map(::vidJson)))
            .put("recentEpisodes", JSONArray(recentEpisodes().map(::epJson)))
            .put("positions", pos)
        lastPlayed()?.let { o.put("last", it) }
        return o
    }

    /**
     * Fusionne les données venues de l'ordinateur : listes réunies (sans doublon), historiques
     * mêlés (le plus récent d'abord), positions : la plus récente gagne. Rend le nombre d'éléments nouveaux.
     */
    @Synchronized fun importSync(o: JSONObject): Int {
        var n = 0
        fun list(k: String): List<JSONObject> =
            o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

        list("subs").forEach { c ->
            val url = c.optString("url")
            if (url.isNotEmpty() && !isSubscribed(url)) {
                subscribe(Chan(url, c.optString("name").ifEmpty { url }, c.str("avatar"))); n++
            }
        }
        list("podcasts").forEach { p ->
            val feed = p.optString("feedUrl").ifEmpty { p.optString("feed") }
            if (feed.isNotEmpty() && !isPodSubscribed(feed)) {
                subscribePodcast(Podcast(feed, p.optString("title").ifEmpty { feed }, p.str("author"), p.str("artwork") ?: p.str("art"))); n++
            }
        }
        val lk = likes()
        val haveLikes = lk.map { it.url }.toHashSet()
        val newLikes = list("likes").map(::trackOf).filter { it.url.isNotEmpty() && haveLikes.add(it.url) }
        if (newLikes.isNotEmpty()) { saveTracks("likes", lk + newLikes); n += newLikes.size }

        val al = savedAlbums()
        val haveAl = al.map { it.url }.toHashSet()
        val newAl = list("savedAlbums").map {
            Music.Album(it.optString("url"), it.optString("title"), it.str("artist"), it.str("thumb"), it.optLong("count", -1))
        }.filter { it.url.isNotEmpty() && haveAl.add(it.url) }
        if (newAl.isNotEmpty()) { saveAlbums("savedAlbums", al + newAl); n += newAl.size }

        val ar = savedArtists()
        val haveAr = ar.map { it.url }.toHashSet()
        val newAr = list("savedArtists").map { Music.Artist(it.optString("url"), it.optString("name"), it.str("thumb")) }
            .filter { it.url.isNotEmpty() && haveAr.add(it.url) }
        if (newAr.isNotEmpty()) { saveArtists("savedArtists", ar + newAr); n += newAr.size }

        val pls = playlists().toMutableList()
        var plChanged = false
        list("playlists").forEach { po ->
            val id = po.optString("id")
            if (id.isEmpty()) return@forEach
            val a = po.optJSONArray("tracks") ?: JSONArray()
            val tr = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::trackOf) }.filter { it.url.isNotEmpty() }
            val i = pls.indexOfFirst { it.id == id }
            if (i < 0) {
                pls += Playlist(id, po.optString("name").ifEmpty { "Playlist" }, tr.distinctBy { it.url }); n++; plChanged = true
            } else {
                val cur = pls[i]
                val have = cur.tracks.map { it.url }.toHashSet()
                val add = tr.filter { have.add(it.url) }
                if (add.isNotEmpty()) { pls[i] = Playlist(id, cur.name, cur.tracks + add); n += add.size; plChanged = true }
            }
        }
        if (plChanged) savePlaylists(pls)

        // Historiques : celui de l'appareil le plus récemment utilisé passe devant
        val localAt = prefs.getLong("recentAt", 0)
        val remoteAt = o.optLong("recentAt")
        val remoteFirst = remoteAt > localAt
        fun <T> merge(local: List<T>, remote: List<T>, key: (T) -> String, max: Int): List<T>? {
            val have = local.map(key).toHashSet()
            val fresh = remote.filter { key(it).isNotEmpty() && key(it) !in have }
            if (fresh.isEmpty()) return null
            n += fresh.size
            val mine = local.associateBy(key)
            return (if (remoteFirst) remote + local else local + remote).filter { key(it).isNotEmpty() }
                .distinctBy(key).map { mine[key(it)] ?: it }.take(max)
        }
        merge(watched(), list("watched").map(::vidOf), { it.url }, 50)?.let { l -> put("watched", JSONArray(l.map(::vidJson))) }
        merge(recentTracks(), list("recentTracks").map(::trackOf), { it.url }, 60)?.let { l -> saveTracks("recentTracks", l) }
        merge(recentEpisodes(), list("recentEpisodes").map(::episodeOf), { it.audioUrl }, 40)?.let { l ->
            put("recentEps", JSONArray(l.map(::epJson)))
        }
        if (remoteFirst) prefs.edit().putLong("recentAt", remoteAt).apply()

        // Positions de lecture : la plus récente gagne
        val pos = o.optJSONObject("positions")
        if (pos != null) {
            val set = playedSet()
            val m = positionsMap()
            val tm = timesMap()
            var changed = 0
            for (id in pos.keys()) {
                val e = pos.optJSONObject(id) ?: continue
                val ms = e.optLong("ms")
                val t = e.optLong("t")
                if (ms == 0L || !syncable(id)) continue
                val cur = if (id in set) -1L else m[id] ?: 0L
                val ct = tm[id] ?: 0L
                if (cur == ms) {
                    if (t > ct) tm[id] = t
                } else if (cur == 0L || t > ct) {
                    m.remove(id); set.remove(id); tm.remove(id)
                    if (ms < 0) set += id else m[id] = ms
                    if (t > 0) tm[id] = t
                    changed++
                }
            }
            if (changed > 0) {
                while (m.size > 2000) m.remove(m.keys.first())
                tails = null; dislikeCache = null
                savePositions(m)
                savePlayed(set)
                n += changed
            }
            saveTimes(tm)
        }
        return n
    }
}
