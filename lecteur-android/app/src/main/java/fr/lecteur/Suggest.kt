package fr.lecteur

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Propositions d'après ce qui est écouté :
 * vidéos liées aux dernières vues, titres proches des derniers écoutés / likés,
 * podcasts du même genre que les abonnements.
 */
object Suggest {
    class Result(val videos: List<Vid>, val tracks: List<Track>, val podcasts: List<Podcast>)

    @Volatile var cache: Result? = null
        private set
    @Volatile private var at = 0L

    /** Banc d'essai des écrans : propositions fournies directement. */
    internal fun preview(r: Result) { cache = r; at = System.currentTimeMillis() }

    /** À recalculer au bout de 3 h, ou quand on tire vers le bas pour actualiser. */
    fun stale() = cache == null || System.currentTimeMillis() - at > 3 * 3600_000L

    private fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = mutableListOf<T>()
        val n = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until n) lists.forEach { l -> l.getOrNull(i)?.let { out += it } }
        return out
    }

    private suspend fun related(url: String): List<StreamInfoItem> = withContext(Dispatchers.IO) {
        runCatching { StreamInfo.getInfo(url).relatedItems.filterIsInstance<StreamInfoItem>() }.getOrDefault(emptyList())
    }

    suspend fun load(): Result = coroutineScope {
        val watched = Store.watched()
        val seenVideos = watched.map { it.url }.toSet()
        val videoJobs = watched.take(4).map { v -> async { related(v.url).map(Yt::vid) } }

        val heard = (Store.recentTracks() + Store.likes()).filter { !it.local }.distinctBy { it.url }
        val knownTracks = heard.map { it.url }.toSet()
        val trackJobs = heard.take(4).map { t -> async { related(t.url).map(Music::track) } }

        val pods = Store.podcasts()
        val podJob = async { runCatching { Pod.similar(pods) }.getOrDefault(emptyList()) }

        val videos = interleave(videoJobs.awaitAll())
            .filter { it.url !in seenVideos && it.duration != 0L }
            .distinctBy { it.url }.take(24)

        var tracks = interleave(trackJobs.awaitAll())
            .filter { it.url !in knownTracks && it.duration in 60..720 && !Store.isDisliked(it) }
            .distinctBy { it.url }.take(24)
        // Pas assez de titres liés : d'autres titres des artistes écoutés
        if (tracks.size < 8) {
            val artists = heard.filter { !Store.isDisliked(it) }.mapNotNull { it.artist }.distinct().take(3)
            val more = artists.map { a -> async { runCatching { Music.songs(a).take(8) }.getOrDefault(emptyList()) } }.awaitAll()
            tracks = (tracks + interleave(more).filter { it.url !in knownTracks && !Store.isDisliked(it) }).distinctBy { it.url }.take(24)
        }

        val r = Result(videos, tracks, podJob.await())
        cache = r
        at = System.currentTimeMillis()
        r
    }
}
