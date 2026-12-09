package fr.wire

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

data class Chan(val url: String, val name: String, val avatar: String?, val subs: String? = null)

object Yt {
    fun init() {
        NewPipe.init(NpDownloader, Localization("fr", "FR"), ContentCountry("FR"))
    }

    fun bestThumb(images: List<Image>, minHeight: Int = 180): String? {
        val sorted = images.sortedBy { it.height }
        return (sorted.firstOrNull { it.height >= minHeight } ?: sorted.lastOrNull())?.url
    }

    fun vid(it: StreamInfoItem): Vid {
        val whenMs = runCatching { it.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() }.getOrNull() ?: 0
        val date = Fmt.ago(whenMs) ?: it.textualUploadDate?.takeIf { s -> !s.contains('T') }
        val meta = listOfNotNull(it.uploaderName?.ifEmpty { null }, Fmt.count(it.viewCount)?.let { v -> "$v vues" }, date)
            .joinToString(" · ")
        return Vid(it.url, it.name, it.uploaderName, it.uploaderUrl, bestThumb(it.thumbnails, 300), it.duration, meta, whenMs)
    }

    class Results(val videos: List<Vid>, val channels: List<Chan>)

    suspend fun search(q: String): Results = withContext(Dispatchers.IO) {
        val items: List<InfoItem> = try {
            val ex = ServiceList.YouTube.getSearchExtractor(q, listOf("all"), "")
            ex.fetchPage()
            ex.initialPage.items
        } catch (e: Exception) {
            // YouTube refuse : recherche via un serveur relais
            if (!Store.flag("relays", true)) throw e
            return@withContext Results(runCatching { Relay.search(q) }.getOrElse { throw e }, emptyList())
        }
        Results(
            items.filterIsInstance<StreamInfoItem>().map(::vid),
            items.filterIsInstance<ChannelInfoItem>().map {
                Chan(it.url, it.name, bestThumb(it.thumbnails, 88), Fmt.count(it.subscriberCount)?.let { s -> "$s abonnés" })
            }
        )
    }

    private fun fix(u: String) = u.replace("music.youtube.com", "www.youtube.com")
    private fun clean(a: String?) = a?.removeSuffix(" - Topic")?.trim()?.ifEmpty { null }

    fun track(it: StreamInfoItem) = Track(fix(it.url), it.name, clean(it.uploaderName), bestThumb(it.thumbnails, 200), it.duration)

    /** Titres YouTube Music. */
    suspend fun songs(q: String): List<Track> = withContext(Dispatchers.IO) {
        val ex = ServiceList.YouTube.getSearchExtractor(q, listOf("music_songs"), "")
        ex.fetchPage()
        ex.initialPage.items.filterIsInstance<StreamInfoItem>().map(::track)
    }

    class ChannelData(val chan: Chan, val videos: List<Vid>)

    suspend fun channel(url: String): ChannelData = withContext(Dispatchers.IO) {
        val info = ChannelInfo.getInfo(url)
        val chan = Chan(info.url, info.name, bestThumb(info.avatars, 88), Fmt.count(info.subscriberCount)?.let { "$it abonnés" })
        val videos = try {
            val tab = info.tabs.firstOrNull { it.contentFilters.contains(ChannelTabs.VIDEOS) }
            if (tab == null) emptyList() else ChannelTabInfo.getInfo(ServiceList.YouTube, tab).relatedItems
                .filterIsInstance<StreamInfoItem>().map(::vid)
        } catch (_: Exception) {
            emptyList()
        }
        ChannelData(chan, videos)
    }

    /** Dernières vidéos d'une chaîne (flux léger). */
    suspend fun latest(url: String): List<Vid> = withContext(Dispatchers.IO) {
        try {
            val ex = ServiceList.YouTube.getFeedExtractor(url) ?: return@withContext emptyList()
            ex.fetchPage()
            ex.initialPage.items.map(::vid)
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun info(url: String): StreamInfo = withContext(Dispatchers.IO) { StreamInfo.getInfo(url) }

    // ——— Choix des flux ———

    fun length(s: Stream): Long = s.itagItem?.contentLength?.takeIf { it > 0 }
        ?: Net.param(s.content, "clen")?.toLongOrNull() ?: -1L

    fun pickAudio(list: List<AudioStream>): AudioStream? {
        val ok = list.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val original = ok.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { ok }
        return original.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
            ?: original.maxByOrNull { it.averageBitrate }
    }

    fun pickVideo(list: List<VideoStream>, maxHeight: Int): VideoStream? {
        val ok = list.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.height in 1..maxHeight }
        val best = ok.maxOfOrNull { it.height } ?: return null
        val top = ok.filter { it.height == best }
        return top.firstOrNull { it.codec?.startsWith("avc") == true } ?: top.maxByOrNull { it.fps }
    }

    fun heights(info: StreamInfo): List<Int> =
        info.videoOnlyStreams.filter { it.isUrl && it.height > 0 }.map { it.height }.distinct().sortedDescending()
}
