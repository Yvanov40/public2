package fr.wire

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Catalogue YouTube Music et paroles. */
object Music {
    class Results(val songs: List<Track>, val albums: List<Album>, val artists: List<Artist>, val playlists: List<Album>)

    private fun fix(u: String) = u.replace("music.youtube.com", "www.youtube.com")
    fun clean(a: String?) = a?.removeSuffix(" - Topic")?.trim()?.ifEmpty { null }

    /** « Album - La fête est finie » → « La fête est finie ». */
    fun albumName(t: String) = t.replace(Regex("^(Album|EP|Single)\\s*[-–−:]\\s*", RegexOption.IGNORE_CASE), "")

    private fun raw(q: String, filter: String) = try {
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf(filter), "")
        ex.fetchPage()
        ex.initialPage.items
    } catch (_: Exception) {
        emptyList()
    }

    fun album(it: PlaylistInfoItem) = Album(fix(it.url), albumName(it.name), clean(it.uploaderName), Yt.bestThumb(it.thumbnails, 200))

    suspend fun search(q: String): Results = coroutineScope {
        val songs = async(Dispatchers.IO) { raw(q, "music_songs") }
        val albums = async(Dispatchers.IO) { raw(q, "music_albums") }
        val artists = async(Dispatchers.IO) { raw(q, "music_artists") }
        val pls = async(Dispatchers.IO) { raw(q, "music_playlists") }
        Results(
            songs.await().filterIsInstance<StreamInfoItem>().map(Yt::track),
            albums.await().filterIsInstance<PlaylistInfoItem>().map(::album),
            artists.await().filterIsInstance<ChannelInfoItem>().map { Artist(fix(it.url), clean(it.name) ?: it.name, Yt.bestThumb(it.thumbnails, 200)) },
            pls.await().filterIsInstance<PlaylistInfoItem>().map(::album)
        )
    }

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
        val list = items.map(Yt::track)
        val album = Album(url, albumName(info.name), clean(info.uploaderName) ?: a.artist,
            Yt.bestThumb(info.thumbnails, 300) ?: a.thumb ?: list.firstOrNull { it.thumb != null }?.thumb)
        album to list
    }

    suspend fun artist(a: Artist): Triple<Artist, List<Track>, List<Album>> = coroutineScope {
        val info = async(Dispatchers.IO) { runCatching { ChannelInfo.getInfo(a.url) }.getOrNull() }
        val songs = async(Dispatchers.IO) {
            raw(a.name, "music_songs").filterIsInstance<StreamInfoItem>().map(Yt::track)
                .filter { it.artist?.contains(a.name, true) == true }.take(20)
        }
        val ci = info.await()
        val albums = withContext(Dispatchers.IO) {
            val fromTab = try {
                val tab = ci?.tabs?.firstOrNull { it.contentFilters.contains(ChannelTabs.ALBUMS) }
                if (tab == null) emptyList() else ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
                    .filterIsInstance<PlaylistInfoItem>().map(::album)
            } catch (_: Exception) {
                emptyList()
            }
            fromTab.ifEmpty {
                raw(a.name, "music_albums").filterIsInstance<PlaylistInfoItem>().map(::album).filter { it.artist?.contains(a.name, true) == true }
            }
        }
        Triple(a.copy(thumb = ci?.avatars?.let { Yt.bestThumb(it, 200) } ?: a.thumb), songs.await(), albums)
    }

    // ——— Paroles (LRCLIB) ———
    class Lyrics(val synced: List<Pair<Long, String>>?, val plain: String?)

    suspend fun lyrics(title: String, artist: String?, durationSec: Long): Lyrics? = withContext(Dispatchers.IO) {
        val t = title.replace(Regex("\\s*[(\\[][^)\\]]*(official|clip|lyric|audio|video|paroles|visuali[sz]er|remaster)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "")
            .substringAfter(" - ").trim()
        val a = clean(artist) ?: title.substringBefore(" - ", "").trim().ifEmpty { null }
        fun get(url: String): String? = runCatching { Net.get(url) }.getOrNull()
        try {
            var o: JSONObject? = null
            if (a != null) {
                var u = "https://lrclib.net/api/get?track_name=${Net.enc(t)}&artist_name=${Net.enc(a)}"
                if (durationSec > 0) u += "&duration=$durationSec"
                o = get(u)?.let { JSONObject(it) }
            }
            if (o == null) {
                var u = "https://lrclib.net/api/search?track_name=${Net.enc(t)}"
                if (a != null) u += "&artist_name=${Net.enc(a)}"
                o = get(u)?.let { JSONArray(it).optJSONObject(0) }
            }
            if (o == null) return@withContext null
            val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }?.lines()?.mapNotNull { line ->
                val m = Regex("^\\[(\\d+):(\\d+)(?:[.:](\\d+))?]\\s?(.*)$").find(line.trim()) ?: return@mapNotNull null
                val (mm, ss, frac, text) = m.destructured
                (mm.toLong() * 60_000 + ss.toLong() * 1000 + (frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0)) to text
            }?.takeIf { it.isNotEmpty() }
            val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
            if (synced == null && plain == null) null else Lyrics(synced, plain)
        } catch (_: Exception) {
            null
        }
    }
}
