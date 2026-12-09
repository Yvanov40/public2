package fr.wire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Propositions d'après ce qui est écouté : vidéos liées et titres proches. */
object Suggest {
    var videos by mutableStateOf<List<Vid>>(emptyList()); private set
    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    private var at = 0L

    fun reset() { videos = emptyList(); tracks = emptyList(); at = 0L }

    private fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = mutableListOf<T>()
        val n = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until n) lists.forEach { l -> l.getOrNull(i)?.let { out += it } }
        return out
    }

    private suspend fun related(url: String) = withContext(Dispatchers.IO) {
        runCatching { StreamInfo.getInfo(url).relatedItems.filterIsInstance<StreamInfoItem>() }.getOrDefault(emptyList())
    }

    suspend fun load(force: Boolean = false) = coroutineScope {
        if (!force && System.currentTimeMillis() - at < 3 * 3600_000L && (videos.isNotEmpty() || tracks.isNotEmpty())) return@coroutineScope
        at = System.currentTimeMillis()
        val watched = Store.watched()
        val seen = watched.map { it.url }.toSet()
        val vj = watched.take(4).map { v -> async { related(v.url).map(Yt::vid) } }
        val heard = (Store.recentTracks() + Store.likes()).distinctBy { it.url }
        val known = heard.map { it.url }.toSet()
        val tj = heard.take(4).map { t -> async { related(t.url).map(Yt::track) } }
        videos = interleave(vj.awaitAll()).filter { it.url !in seen && it.duration != 0L }.distinctBy { it.url }.take(24)
        tracks = interleave(tj.awaitAll()).filter { it.url !in known && it.duration in 60..720 }.distinctBy { it.url }.take(24)
    }
}
