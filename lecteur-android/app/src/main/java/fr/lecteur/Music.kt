package fr.lecteur

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Un titre : YouTube Music (url https) ou fichier du téléphone (content://). */
data class Track(
    val url: String,
    val title: String,
    val artist: String?,
    val artistUrl: String?,
    val thumb: String?,
    val duration: Long,
    val album: String? = null
) {
    val local get() = url.startsWith("content://") || url.startsWith("file://")
    val mediaId get() = "music:$url"
}

/**
 * Musique façon Spotify : recherche YouTube Music, albums, artistes, paroles,
 * musique du téléphone, et lecture enchaînée avec aléatoire / répétition.
 */
@OptIn(UnstableApi::class)
object Music {
    private lateinit var app: Context

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    // ——— Catalogue YouTube Music ———
    data class Album(val url: String, val title: String, val artist: String?, val thumb: String?, val count: Long = -1)
    data class Artist(val url: String, val name: String, val thumb: String?)
    class SearchResult(var songs: List<Track>, var albums: List<Album>, val artists: List<Artist>, val playlists: List<Album>)

    fun clean(a: String?) = a?.removeSuffix(" - Topic")?.trim()?.ifEmpty { null }
    private fun fix(u: String) = u.replace("music.youtube.com", "www.youtube.com")

    fun track(it: StreamInfoItem) = Track(
        fix(it.url), it.name, clean(it.uploaderName), it.uploaderUrl?.let(::fix),
        Sources.bestThumb(it.thumbnails, 200), it.duration
    )

    fun album(it: PlaylistInfoItem) = Album(
        fix(it.url), it.name, clean(it.uploaderName), Sources.bestThumb(it.thumbnails, 200), it.streamCount
    )

    private val nexts = java.util.concurrent.ConcurrentHashMap<String, Page>()

    private fun searchRaw(q: String, filter: String) = try {
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(filter), "")
        ex.fetchPage()
        val next = ex.initialPage.nextPage
        if (next != null && Page.isValid(next)) nexts["$filter|$q"] = next else nexts.remove("$filter|$q")
        ex.initialPage.items
    } catch (_: Exception) {
        emptyList()
    }

    fun hasMore(q: String, filter: String) = nexts.containsKey("$filter|$q")

    /** Titres (« music_songs ») ou albums (« music_albums ») suivants d'une recherche. */
    suspend fun searchMore(q: String, filter: String): List<org.schabi.newpipe.extractor.InfoItem> = withContext(Dispatchers.IO) {
        val key = "$filter|$q"
        val page = nexts[key] ?: return@withContext emptyList()
        val r = org.schabi.newpipe.extractor.search.SearchInfo.getMoreItems(
            ServiceList.YouTube, ServiceList.YouTube.searchQHFactory.fromQuery(q, listOf(filter), ""), page
        )
        val next = r.nextPage
        if (next != null && Page.isValid(next)) nexts[key] = next else nexts.remove(key)
        r.items
    }

    suspend fun search(q: String): SearchResult = coroutineScope {
        val songs = async(Dispatchers.IO) { searchRaw(q, "music_songs") }
        val albums = async(Dispatchers.IO) { searchRaw(q, "music_albums") }
        val artists = async(Dispatchers.IO) { searchRaw(q, "music_artists") }
        val pls = async(Dispatchers.IO) { searchRaw(q, "music_playlists") }
        SearchResult(
            songs.await().filterIsInstance<StreamInfoItem>().map(::track),
            albums.await().filterIsInstance<PlaylistInfoItem>().map(::album),
            artists.await().filterIsInstance<ChannelInfoItem>().map {
                Artist(fix(it.url), clean(it.name) ?: it.name, Sources.bestThumb(it.thumbnails, 200))
            },
            pls.await().filterIsInstance<PlaylistInfoItem>().map(::album)
        )
    }

    // ——— Genres et playlists d'autres auditeurs ———
    data class Genre(val key: String, val name: String, val queries: List<String>, val c1: Int, val c2: Int) {
        val art get() = "wire-genre:$key"
    }

    val genres = listOf(
        Genre("pop", "Pop", listOf("pop hits", "pop playlist"), 0xFFFF4081.toInt(), 0xFF7B1FA2.toInt()),
        Genre("rock", "Rock", listOf("rock classics", "rock playlist"), 0xFFE53935.toInt(), 0xFF3E2723.toInt()),
        Genre("indie", "Indie", listOf("indie rock", "indie pop playlist"), 0xFF26A69A.toInt(), 0xFF283593.toInt()),
        Genre("rapfr", "Rap français", listOf("rap français", "rap fr playlist"), 0xFF424242.toInt(), 0xFFFF6F00.toInt()),
        Genre("hiphop", "Hip-hop", listOf("hip hop", "rap us playlist"), 0xFFFFB300.toInt(), 0xFF4E342E.toInt()),
        Genre("electro", "Électro", listOf("electro", "electronic playlist"), 0xFF00E5FF.toInt(), 0xFF311B92.toInt()),
        Genre("house", "House & techno", listOf("house music", "techno playlist"), 0xFF7C4DFF.toInt(), 0xFF00897B.toInt()),
        Genre("chill", "Chill", listOf("chill", "lofi chill playlist"), 0xFF80DEEA.toInt(), 0xFF5E35B1.toInt()),
        Genre("jazz", "Jazz", listOf("jazz", "jazz classics playlist"), 0xFF1565C0.toInt(), 0xFF0D1B2A.toInt()),
        Genre("soul", "Soul & R&B", listOf("soul", "rnb playlist"), 0xFFD81B60.toInt(), 0xFF4A148C.toInt()),
        Genre("funk", "Funk & disco", listOf("funk", "disco playlist"), 0xFFFFD600.toInt(), 0xFFD84315.toInt()),
        Genre("variete", "Chanson française", listOf("chanson française", "variété française playlist"), 0xFF1E88E5.toInt(), 0xFFE53935.toInt()),
        Genre("reggae", "Reggae", listOf("reggae", "reggae roots playlist"), 0xFF43A047.toInt(), 0xFFFDD835.toInt()),
        Genre("afro", "Afro", listOf("afrobeats", "afro playlist"), 0xFFFF7043.toInt(), 0xFF6D4C41.toInt()),
        Genre("latino", "Latino", listOf("latino", "reggaeton playlist"), 0xFFFF5252.toInt(), 0xFFFFAB00.toInt()),
        Genre("metal", "Métal", listOf("metal", "heavy metal playlist"), 0xFF212121.toInt(), 0xFF757575.toInt()),
        Genre("folk", "Folk", listOf("folk", "acoustic folk playlist"), 0xFF8D6E63.toInt(), 0xFF33691E.toInt()),
        Genre("classique", "Classique", listOf("musique classique", "classical playlist"), 0xFFBCAAA4.toInt(), 0xFF3E2723.toInt()),
        Genre("annees80", "Années 80", listOf("80s hits", "années 80 playlist"), 0xFFE040FB.toInt(), 0xFF00B8D4.toInt()),
        Genre("annees90", "Années 90", listOf("90s hits", "années 90 playlist"), 0xFF00C853.toInt(), 0xFF6200EA.toInt()),
        Genre("focus", "Concentration", listOf("focus music", "musique pour travailler"), 0xFF546E7A.toInt(), 0xFF1A237E.toInt()),
        Genre("sport", "Sport", listOf("workout music", "running playlist"), 0xFFFF1744.toInt(), 0xFFFF9100.toInt()),
        Genre("soiree", "Soirée", listOf("party hits", "playlist soirée"), 0xFFF50057.toInt(), 0xFF2962FF.toInt()),
        Genre("sommeil", "Sommeil", listOf("sleep music", "musique calme dormir"), 0xFF283593.toInt(), 0xFF000000.toInt()),
    )

    fun genre(key: String) = genres.firstOrNull { it.key == key }

    /** Playlist faite par un auditeur (et pas une sélection officielle de YouTube Music) ? */
    fun byListener(a: Album) = a.artist != null && !a.artist.equals("YouTube Music", true) && !a.artist.equals("YouTube", true)

    /** Playlists trouvées pour plusieurs recherches, celles des auditeurs d'abord. */
    suspend fun playlists(queries: List<String>, max: Int = 40): List<Album> = coroutineScope {
        val found = queries.map { q -> async(Dispatchers.IO) { searchRaw(q, "music_playlists").filterIsInstance<PlaylistInfoItem>().map(::album) } }
            .map { it.await() }
        // On alterne les recherches pour varier
        val mixed = mutableListOf<Album>()
        val its = found.map { it.iterator() }
        while (its.any { it.hasNext() }) its.forEach { if (it.hasNext()) mixed += it.next() }
        val uniq = mixed.distinctBy { it.url }.filter { it.count != 0L }
        (uniq.filter(::byListener) + uniq.filterNot(::byListener)).take(max)
    }

    suspend fun genrePlaylists(g: Genre) = playlists(g.queries)

    suspend fun songs(q: String): List<Track> = withContext(Dispatchers.IO) {
        searchRaw(q, "music_songs").filterIsInstance<StreamInfoItem>().map(::track)
    }

    /** Titres d'un album ou d'une playlist (jusqu'à 300). */
    suspend fun albumTracks(a: Album): Pair<Album, List<Track>> = withContext(Dispatchers.IO) {
        val url = fix(a.url)
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val items = info.relatedItems.toMutableList()
        var next: Page? = info.nextPage
        while (next != null && Page.isValid(next) && items.size < 300) {
            val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next)
            items += more.items
            next = more.nextPage
        }
        val album = Album(
            url, info.name, clean(info.uploaderName) ?: a.artist,
            Sources.bestThumb(info.thumbnails, 300) ?: a.thumb, info.streamCount
        )
        val list = items.map(::track).map { it.copy(album = album.title) }
        val withThumb = if (album.thumb == null) album.copy(thumb = list.firstOrNull { it.thumb != null }?.thumb) else album
        withThumb to list
    }

    /** Page d'artiste : titres populaires et albums. */
    suspend fun artist(a: Artist): Triple<Artist, List<Track>, List<Album>> = coroutineScope {
        val info = async(Dispatchers.IO) { runCatching { ChannelInfo.getInfo(a.url) }.getOrNull() }
        val songs = async(Dispatchers.IO) {
            searchRaw(a.name, "music_songs").filterIsInstance<StreamInfoItem>().map(::track)
                .filter { it.artist?.contains(a.name, true) == true }.take(20)
        }
        val ci = info.await()
        val albums = withContext(Dispatchers.IO) {
            val fromTab = try {
                val tab = ci?.tabs?.firstOrNull { it.contentFilters.contains(ChannelTabs.ALBUMS) }
                if (tab == null) emptyList()
                else ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
                    .filterIsInstance<PlaylistInfoItem>().map(::album)
            } catch (_: Exception) {
                emptyList()
            }
            fromTab.ifEmpty {
                searchRaw(a.name, "music_albums").filterIsInstance<PlaylistInfoItem>().map(::album)
                    .filter { it.artist?.contains(a.name, true) == true }
            }
        }
        val avatar = ci?.avatars?.let { Sources.bestThumb(it, 200) } ?: a.thumb
        Triple(a.copy(thumb = avatar), songs.await(), albums)
    }

    // ——— Paroles (LRCLIB, gratuit) ———
    class Lyrics(val synced: List<Pair<Long, String>>?, val plain: String?)

    suspend fun lyrics(title: String, artist: String?, durationSec: Long): Lyrics? = withContext(Dispatchers.IO) {
        val t = title.replace(
            Regex("\\s*[(\\[][^)\\]]*(official|clip|lyric|audio|video|paroles|visuali[sz]er|remaster)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), ""
        ).substringAfter(" - ").trim()
        val a = clean(artist) ?: title.substringBefore(" - ", "").trim().ifEmpty { null }
        fun get(url: String): String? {
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Wire (appli personnelle)").build()
            return DownloaderImpl.instance.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }
        try {
            var o: JSONObject? = null
            if (a != null) {
                val b = Uri.parse("https://lrclib.net/api/get").buildUpon()
                    .appendQueryParameter("track_name", t).appendQueryParameter("artist_name", a)
                if (durationSec > 0) b.appendQueryParameter("duration", durationSec.toString())
                o = get(b.build().toString())?.let { JSONObject(it) }
            }
            if (o == null) {
                val b = Uri.parse("https://lrclib.net/api/search").buildUpon().appendQueryParameter("track_name", t)
                if (a != null) b.appendQueryParameter("artist_name", a)
                o = get(b.build().toString())?.let { JSONArray(it).optJSONObject(0) }
            }
            if (o == null) return@withContext null
            val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }?.lines()?.mapNotNull { line ->
                val m = Regex("^\\[(\\d+):(\\d+)(?:[.:](\\d+))?]\\s?(.*)$").find(line.trim()) ?: return@mapNotNull null
                val (mm, ss, frac, text) = m.destructured
                val ms = mm.toLong() * 60_000 + ss.toLong() * 1000 +
                    (frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0)
                ms to text
            }
            val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
            if (synced.isNullOrEmpty() && plain == null) null else Lyrics(synced?.ifEmpty { null }, plain)
        } catch (_: Exception) {
            null
        }
    }

    // ——— Musique du téléphone ———
    data class LocalAlbum(val id: Long, val title: String, val artist: String?, val thumb: String?, val tracks: List<Track>)

    fun localTracks(ctx: Context): List<Track> {
        // Les épisodes de podcast téléchargés ne sont pas de la musique
        val podIds = Store.downloads().filter { !it.video && !it.source.contains("youtu") }
            .mapNotNull { Uri.parse(it.uri).lastPathSegment?.toLongOrNull() }.toSet()
        val out = mutableListOf<Track>()
        val proj = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION
        )
        try {
            ctx.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
                "${MediaStore.Audio.Media.ALBUM} COLLATE NOCASE, ${MediaStore.Audio.Media.TRACK}"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id in podIds) continue
                    val albumId = c.getLong(4)
                    val art = if (Build.VERSION.SDK_INT >= 29)
                        ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, albumId).toString()
                    else null
                    out += Track(
                        ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString(),
                        c.getString(1) ?: "Titre", c.getString(2)?.takeIf { it != "<unknown>" }, null,
                        art, c.getLong(5) / 1000, c.getString(3)?.takeIf { it != "<unknown>" }
                    )
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun localAlbums(tracks: List<Track>): List<LocalAlbum> =
        tracks.groupBy { (it.album ?: "Sans album") + "|" + it.thumb }.map { (_, list) ->
            LocalAlbum(
                list.first().thumb?.let { Uri.parse(it).lastPathSegment?.toLongOrNull() } ?: 0,
                list.first().album ?: "Sans album",
                list.mapNotNull { it.artist }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
                list.first().thumb, list
            )
        }.sortedBy { it.title.lowercase() }

    // ——— Lecture enchaînée ———
    enum class Repeat { OFF, ALL, ONE }

    var active = false
        private set
    var tracks: List<Track> = emptyList()
        private set
    private var original: List<Track> = emptyList()
    var index = 0
        private set
    var shuffle = false
        private set
    var repeat = Repeat.OFF
        private set

    /** Pour chaque élément du lecteur : sa position dans [tracks] (-1 si inconnue). */
    private val inPlayer = mutableListOf<Int>()
    private val resolving = HashSet<Int>()
    private var generation = 0
    /** Heure où le titre en cours a été préparé : les liens YouTube expirent au bout de quelques heures. */
    private var loadedAt = 0L

    /**
     * Reprise (bouton des écouteurs, notification, appli) : si le lien du titre a pu expirer pendant la pause
     * ou si la lecture s'est arrêtée sur une erreur, on prépare à nouveau le titre là où il en était.
     */
    fun refreshIfStale(p: Player): Boolean {
        if (!active) return false
        val t = tracks.getOrNull(index) ?: return false
        val broken = p.playerError != null || p.playbackState == Player.STATE_IDLE
        val old = !t.local && loadedAt > 0 && System.currentTimeMillis() - loadedAt > 3 * 3600_000L
        if (!broken && !old) return false
        val pos = p.currentPosition.coerceAtLeast(0)
        generation++
        resolving.clear()
        load(index, now = true, startAt = pos)
        return true
    }

    val current: Track? get() = if (active) tracks.getOrNull(index) else null

    /** Album et lien d'artiste trouvés en lisant le titre (description « Provided to YouTube by… »). */
    val albumOf = java.util.concurrent.ConcurrentHashMap<String, String>()
    val artistUrlOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun learn(t: Track, info: StreamInfo) {
        runCatching {
            info.uploaderUrl?.takeIf { it.isNotBlank() }?.let { artistUrlOf[t.url] = fix(it) }
            val d = info.description?.content.orEmpty().replace("\r", "").replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "")
            if (t.album == null && d.contains("Provided to YouTube by")) {
                val parts = d.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
                // 0 : Provided to YouTube by… ; 1 : Titre · Artiste ; 2 : Album
                parts.getOrNull(2)?.takeIf { !it.startsWith("℗") && !it.startsWith("Released on") && it.length < 120 && !it.contains('\n') }
                    ?.let { albumOf[t.url] = it }
            }
        }
    }

    private val player get() = PlayerHolder.get(app)

    fun stop() {
        if (!active) return
        active = false
        radio = false
        generation++
        resolving.clear()
        inPlayer.clear()
        player.repeatMode = Player.REPEAT_MODE_OFF
    }

    /** Lance une liste de titres à partir de [start] (éventuellement en aléatoire). */
    fun play(list: List<Track>, start: Int, shuffled: Boolean = false, startAt: Long = 0) {
        if (list.isEmpty()) return
        val first = list.getOrElse(start) { list[0] }
        Playback.startedLocal()
        radio = false
        radioJob?.cancel()
        active = true
        generation++
        resolving.clear()
        original = list
        shuffle = shuffled
        tracks = if (shuffled) listOf(first) + (list - first).shuffled() else list
        index = if (shuffled) 0 else start.coerceIn(0, list.size - 1)
        PlayerHolder.videoMode = false
        PlayerHolder.setVideoEnabled(player, false)
        player.repeatMode = if (repeat == Repeat.ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        load(index, now = true, startAt = startAt)
        Playback.notifyChanged()
    }

    private suspend fun source(t: Track, viaFallback: Boolean = false): MediaSource {
        if (t.local) return direct(t, viaFallback)
        // Deuxième essai : une autre version du morceau d'abord (les relais sont souvent en panne)
        if (viaFallback) alternative(t)?.let { return it }
        return try {
            direct(t, viaFallback)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Cette vidéo est bloquée : on cherche une autre version du même morceau
            (if (viaFallback) null else alternative(t)) ?: throw e
        }
    }

    private fun words(s: String) = s.lowercase()
        .replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()

    /** Une autre mise en ligne du même titre (audio officiel, clip, version paroles), jouable. */
    private suspend fun alternative(t: Track): MediaSource? = withContext(Dispatchers.IO) {
        val want = words(t.title)
        if (want.isEmpty()) return@withContext null
        val q = listOfNotNull(t.title, t.artist).joinToString(" ")
        val found = (searchRaw(q, "music_songs") + searchRaw(q, "music_videos")).filterIsInstance<StreamInfoItem>().map(::track)
        val bad = Fallback.videoId(t.url)
        val candidates = found.filter { c ->
            Fallback.videoId(c.url) != bad &&
                want.all { it in words(c.title) } &&
                (t.duration <= 0 || c.duration <= 0 || kotlin.math.abs(c.duration - t.duration) <= 25)
        }.distinctBy { it.url }.take(4)
        for (c in candidates) {
            try {
                val info = StreamInfo.getInfo(c.url)
                val src = Sources.build(info, t.mediaId, audioOnly = true, title = t.title, artist = t.artist, artwork = Thumbs.hiRes(t.thumb))
                withContext(Dispatchers.Main) {
                    Toast.makeText(app, "« ${t.title} » bloqué : autre version utilisée", Toast.LENGTH_SHORT).show()
                }
                return@withContext src
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        null
    }

    private suspend fun direct(t: Track, viaFallback: Boolean): MediaSource {
        if (t.local) {
            val item = MediaItem.Builder()
                .setUri(t.url)
                .setMediaId(t.mediaId)
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
                        .setArtworkUri(t.thumb?.let(Uri::parse)).build()
                )
                .build()
            return DefaultMediaSourceFactory(app).createMediaSource(item)
        }
        if (!viaFallback) {
            try {
                val info = withContext(Dispatchers.IO) { StreamInfo.getInfo(t.url) }
                learn(t, info)
                return withContext(Dispatchers.IO) {
                    Sources.build(info, t.mediaId, audioOnly = true, title = t.title, artist = t.artist, artwork = Thumbs.hiRes(t.thumb))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Limite d'âge : inutile d'essayer les relais
                if (Playback.isAgeRestricted(e)) throw java.io.IOException("titre avec limite d'âge (YouTube exige un compte connecté)")
                if (!Settings.fallback) throw e
            }
        }
        // YouTube refuse : serveur relais
        val id = Fallback.videoId(t.url) ?: throw java.io.IOException("lien non reconnu")
        return withContext(Dispatchers.IO) {
            Fallback.build(id, t.mediaId, audioOnly = true, title = t.title, artist = t.artist, artwork = Thumbs.hiRes(t.thumb)).source
        }
    }

    /**
     * Le titre qui a échoué : celui en cours, ou le suivant s'il était en préparation
     * pendant que le précédent finissait.
     */
    private fun failingIndex(): Int {
        val p = player
        val ci = p.currentMediaItemIndex
        val d = p.duration
        val nearEnd = d > 0 && p.currentPosition >= d - 3000
        val next = inPlayer.getOrNull(ci + 1)
        return if (nearEnd && next != null && next >= 0) next else inPlayer.getOrNull(ci)?.takeIf { it >= 0 } ?: index
    }

    fun failingKey(): String? = tracks.getOrNull(failingIndex())?.mediaId
    fun failingTrack(): Track? = tracks.getOrNull(failingIndex())

    /** Relance le titre en échec avec un lien neuf (ou via un serveur relais), au bon endroit. */
    fun recover(viaFallback: Boolean) {
        if (!active) return
        val i = failingIndex()
        // On ne reprend à la position actuelle que si c'est bien ce titre qui jouait
        val p = player
        val playingThis = p.currentMediaItem?.mediaId == tracks.getOrNull(i)?.mediaId
        val pos = if (playingThis && p.duration > 0 && p.currentPosition < p.duration - 3000) p.currentPosition else 0L
        tracks.getOrNull(i)?.let { Playback.lastFailed = it.url to it.title }
        // Les liens préparés à l'avance pour les titres suivants sont oubliés : ils seront redemandés
        load(i, now = true, viaFallback = viaFallback, startAt = pos)
    }

    fun retryWithFallback() = recover(viaFallback = true)

    /** Abandonne le titre en échec et lance celui d'après. */
    fun skipFailing() {
        if (!active) return
        val i = failingIndex()
        val n = when {
            i + 1 < tracks.size -> i + 1
            repeat == Repeat.ALL && tracks.isNotEmpty() -> 0
            else -> return
        }
        load(n, now = true)
    }

    /** Prépare le titre [i] : tout de suite (now) ou à la suite de la liste du lecteur. */
    private fun load(i: Int, now: Boolean, viaFallback: Boolean = false, startAt: Long = 0) {
        if (i !in tracks.indices || i in resolving) return
        resolving += i
        val gen = generation
        val t = tracks[i]
        Playback.scope.launch {
            try {
                val src = source(t, viaFallback)
                if (gen != generation) return@launch
                if (now) {
                    inPlayer.clear()
                    inPlayer += i
                    index = i
                    player.setMediaSource(src, startAt)
                    player.prepare()
                    player.play()
                    loadedAt = System.currentTimeMillis()
                } else {
                    player.addMediaSource(src)
                    inPlayer += i
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    Playback.lastFailed = t.url to t.title
                    Toast.makeText(app, "« ${t.title} » sauté : ${e.message?.take(90) ?: "indisponible"}", Toast.LENGTH_LONG).show()
                    // Titre suivant à la place
                    val n = i + 1
                    if (n in tracks.indices) {
                        resolving -= i
                        load(n, now)
                        return@launch
                    }
                }
            } finally {
                resolving -= i
            }
        }
    }

    private fun nextIndex(): Int? = when {
        index + 1 < tracks.size -> index + 1
        repeat == Repeat.ALL && tracks.isNotEmpty() -> 0
        else -> null
    }

    /** Le titre qui suivra (pour la pastille « À suivre »). */
    fun upNext(): Track? = if (!active) null else nextIndex()?.let { tracks.getOrNull(it) }

    private fun prefetchNext() {
        val n = nextIndex() ?: return
        val after = inPlayer.drop(player.currentMediaItemIndex + 1)
        if (n !in after) load(n, now = false)
    }

    /** Appelé à chaque changement d'élément dans le lecteur. */
    fun onTransition() {
        if (!active) return
        val p = player
        val ti = inPlayer.getOrNull(p.currentMediaItemIndex) ?: return
        if (ti < 0) return
        index = ti
        val t = tracks.getOrNull(ti) ?: return
        Store.addRecentTrack(t)
        Store.saveMusicSession(tracks, index)
        Stats.played(t)
        extendRadio()
        PlayerHolder.current = if (t.local) null else Vid(t.url, t.title, t.artist, t.artistUrl, t.thumb, t.duration)
        prefetchNext()
        // On ne garde pas indéfiniment les titres déjà joués dans le lecteur
        if (p.currentMediaItemIndex > 25) {
            p.removeMediaItems(0, 15)
            for (k in 0 until 15) inPlayer.removeAt(0)
        }
        Playback.notifyChanged()
    }

    /** Fin de la liste du lecteur. Renvoie true si on continue. */
    fun onEnded(): Boolean {
        if (!active) return false
        val n = nextIndex() ?: return false
        load(n, now = true)
        return true
    }

    fun next() {
        val p = player
        if (p.hasNextMediaItem()) p.seekToNextMediaItem()
        else nextIndex()?.let { load(it, now = true) }
    }

    fun previous() {
        val p = player
        when {
            p.currentPosition > 3000 || index == 0 -> p.seekTo(0)
            p.hasPreviousMediaItem() && inPlayer.getOrNull(p.currentMediaItemIndex - 1) == index - 1 -> p.seekToPreviousMediaItem()
            else -> load(index - 1, now = true)
        }
    }

    fun jumpTo(i: Int) = load(i, now = true)

    /** Après un changement d'ordre : on retire du lecteur ce qui était préparé après le titre en cours. */
    private fun resyncAfterCurrent() {
        val p = player
        val ci = p.currentMediaItemIndex
        if (p.mediaItemCount > ci + 1) p.removeMediaItems(ci + 1, p.mediaItemCount)
        val keep = ci + 1
        for (k in inPlayer.indices) if (k < keep - 1) inPlayer[k] = -1
        while (inPlayer.size > keep) inPlayer.removeAt(inPlayer.size - 1)
        if (inPlayer.isNotEmpty()) inPlayer[inPlayer.size - 1] = index
        generation++
        resolving.clear()
        prefetchNext()
        Playback.notifyChanged()
    }

    fun toggleShuffle() {
        if (!active) return
        val cur = current ?: return
        shuffle = !shuffle
        if (shuffle) {
            tracks = listOf(cur) + (original - cur).shuffled()
            index = 0
        } else {
            tracks = original
            index = original.indexOf(cur).coerceAtLeast(0)
        }
        resyncAfterCurrent()
    }

    fun cycleRepeat() {
        repeat = when (repeat) {
            Repeat.OFF -> Repeat.ALL
            Repeat.ALL -> Repeat.ONE
            Repeat.ONE -> Repeat.OFF
        }
        player.repeatMode = if (repeat == Repeat.ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (active) prefetchNext()
        Playback.notifyChanged()
    }

    fun insertNext(t: Track) {
        if (!active) return play(listOf(t), 0)
        tracks = tracks.toMutableList().apply { add(index + 1, t) }
        original = original + t
        resyncAfterCurrent()
    }

    fun addLast(t: Track) {
        if (!active) return play(listOf(t), 0)
        tracks = tracks + t
        original = original + t
        prefetchNext()
        Playback.notifyChanged()
    }

    // ——— Radio d'un titre : une écoute sans fin de morceaux proches ———
    var radio = false
        private set
    private var radioJob: kotlinx.coroutines.Job? = null

    private fun videoId(url: String) = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
        ?: Regex("youtu\\.be/([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    /** Mix YouTube Music du titre (comme la « radio » du titre), sinon titres de l'artiste. */
    suspend fun mixFor(t: Track): List<Track> = withContext(Dispatchers.IO) {
        val id = videoId(t.url)
        val mix = if (id == null) emptyList() else try {
            val info = PlaylistInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id&list=RDAMVM$id")
            info.relatedItems.map(::track)
        } catch (_: Exception) {
            try {
                StreamInfo.getInfo(ServiceList.YouTube, fix(t.url)).relatedItems.filterIsInstance<StreamInfoItem>()
                    .filter { it.duration in 60..900 }.map(::track)
            } catch (_: Exception) { emptyList() }
        }
        mix.ifEmpty { t.artist?.let { a -> searchRaw("$a", "music_songs").filterIsInstance<StreamInfoItem>().map(::track) }.orEmpty() }
            .filter { it.url != t.url && !Store.isDisliked(it) }
    }

    /** Radio en cours : on retire les titres à venir qui ont été écartés (« Je n'aime pas »). */
    fun purgeDisliked() {
        if (!active || !radio) return
        val keep = tracks.filterIndexed { i, t -> i <= index || !Store.isDisliked(t) }
        if (keep.size == tracks.size) return
        tracks = keep
        original = original.filter { !Store.isDisliked(it) || it == current }
        resyncAfterCurrent()
        prefetchNext()
    }

    /** Lance la radio de [t] : le titre, puis des morceaux proches, rallongée au fur et à mesure. */
    fun startRadio(t: Track, onReady: () -> Unit = {}) {
        radioJob?.cancel()
        radioJob = Playback.scope.launch {
            val mix = mixFor(t)
            play(listOf(t) + mix.distinctBy { it.url }, 0)
            radio = true
            onReady()
        }
    }

    /** Il reste peu de titres : on rallonge avec le mix du titre en cours. */
    private fun extendRadio() {
        if (!radio || radioJob?.isActive == true || tracks.size - index > 4) return
        val cur = current ?: return
        radioJob = Playback.scope.launch {
            val known = tracks.map { it.url }.toSet()
            val more = mixFor(cur).filter { it.url !in known }.distinctBy { it.url }.take(25)
            if (more.isEmpty() || !radio) return@launch
            tracks = tracks + more
            original = original + more
            prefetchNext()
            Playback.notifyChanged()
        }
    }

    /** Retire un titre à venir de la liste en cours. */
    fun removeUpcoming(t: Track) {
        val i = tracks.indexOf(t)
        if (i <= index) return
        tracks = tracks.toMutableList().apply { removeAt(i) }
        original = original.toMutableList().apply { remove(t) }
        resyncAfterCurrent()
        prefetchNext()
        Playback.notifyChanged()
    }

    /** Fait passer un titre à venir juste après celui en cours. */
    fun moveNext(t: Track) {
        val i = tracks.indexOf(t)
        if (i <= index + 1) return
        tracks = tracks.toMutableList().apply { removeAt(i); add(index + 1, t) }
        resyncAfterCurrent()
        prefetchNext()
        Playback.notifyChanged()
    }

    fun indexOfTrack(t: Track) = tracks.indexOf(t)

    fun upcoming(): List<Pair<Int, Track>> = tracks.withIndex().drop(index + 1).map { it.index to it.value }
}
