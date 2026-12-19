package fr.lecteur

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Locale

object Yt {
    class ChannelData(val chan: Chan, val subs: String?, val videos: List<Vid>, val more: More? = null)

    /** Suite de l'onglet Vidéos d'une chaîne (page suivante). */
    class More(val tab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler, val page: org.schabi.newpipe.extractor.Page)

    /** filter : "all" (vidéos + chaînes) ou "videos". */
    /** Suggestions de recherche (comme sous la barre de YouTube), pendant la frappe. */
    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        try { ServiceList.YouTube.suggestionExtractor.suggestionList(query).orEmpty() } catch (_: Exception) { emptyList() }
    }

    /** Page suivante de chaque recherche (« filtre|requête »), pour « Plus de résultats ». */
    private val nexts = java.util.concurrent.ConcurrentHashMap<String, org.schabi.newpipe.extractor.Page>()
    private val ended = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun keep(key: String, next: org.schabi.newpipe.extractor.Page?) {
        if (next != null && org.schabi.newpipe.extractor.Page.isValid(next)) { nexts[key] = next; ended.remove(key) }
        else { nexts.remove(key); ended.add(key) }
    }

    /** Reste-t-il des résultats à charger pour cette recherche ? */
    fun hasMore(query: String, filter: String = "all") = "$filter|$query" !in ended

    /** Résultats suivants d'une recherche déjà faite (vide s'il n'y en a plus). */
    suspend fun searchMore(query: String, filter: String = "all"): List<InfoItem> = withContext(Dispatchers.IO) {
        val key = "$filter|$query"
        var first: List<InfoItem> = emptyList()
        if (nexts[key] == null) {
            // Recherche faite autrement (pendant la frappe, serveur relais…) : on repart de la première page
            val ex = ServiceList.YouTube.getSearchExtractor(query, listOf(filter), "")
            ex.fetchPage()
            keep(key, ex.initialPage.nextPage)
            first = ex.initialPage.items
        }
        val page = nexts[key] ?: return@withContext first
        val r = org.schabi.newpipe.extractor.search.SearchInfo.getMoreItems(
            ServiceList.YouTube, ServiceList.YouTube.searchQHFactory.fromQuery(query, listOf(filter), ""), page
        )
        keep(key, r.nextPage)
        first + r.items
    }

    suspend fun search(query: String, filter: String = "all"): List<InfoItem> = withContext(Dispatchers.IO) {
        try {
            val ex = ServiceList.YouTube.getSearchExtractor(query, listOf(filter), "")
            ex.fetchPage()
            keep("$filter|$query", ex.initialPage.nextPage)
            ex.initialPage.items
        } catch (e: Exception) {
            // YouTube refuse : recherche via un serveur relais
            if (!Settings.fallback) throw e
            try {
                Fallback.search(query)
            } catch (_: Exception) {
                throw e
            }
        }
    }

    suspend fun info(url: String): StreamInfo = withContext(Dispatchers.IO) { StreamInfo.getInfo(url) }

    suspend fun channel(url: String): ChannelData = withContext(Dispatchers.IO) {
        val info = ChannelInfo.getInfo(url)
        val chan = Chan(info.url, info.name, Sources.bestThumb(info.avatars, 88))
        val (vids, more) = channelPage(info)
        if (vids.isEmpty()) ChannelData(chan, subs(info.subscriberCount), feed(url))
        else ChannelData(chan, subs(info.subscriberCount), vids, more)
    }

    /** Vidéos plus anciennes d'une chaîne, et de quoi charger la page d'après (null : c'était la dernière). */
    suspend fun channelMore(m: More): Pair<List<Vid>, More?> = withContext(Dispatchers.IO) {
        val r = ChannelTabInfo.getMoreItems(ServiceList.YouTube, m.tab, m.page)
        val next = r.nextPage?.takeIf { org.schabi.newpipe.extractor.Page.isValid(it) }
        r.items.filterIsInstance<StreamInfoItem>().map(::vid) to next?.let { More(m.tab, it) }
    }

    /** Dernières vidéos d'une chaîne (flux RSS léger, sinon l'onglet Vidéos). */
    suspend fun latest(url: String): List<Vid> = withContext(Dispatchers.IO) {
        feed(url).ifEmpty { channelVideos(ChannelInfo.getInfo(url)) }
    }

    private fun feed(url: String): List<Vid> = try {
        val ex = ServiceList.YouTube.getFeedExtractor(url)
        if (ex == null) emptyList() else {
            ex.fetchPage()
            ex.initialPage.items.map(::vid)
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun channelVideos(info: ChannelInfo): List<Vid> = channelPage(info).first

    private fun channelPage(info: ChannelInfo): Pair<List<Vid>, More?> = try {
        val tab = info.tabs.firstOrNull { it.contentFilters.contains(ChannelTabs.VIDEOS) }
        if (tab == null) emptyList<Vid>() to null
        else {
            val t = ChannelTabInfo.getInfo(ServiceList.YouTube, tab)
            val next = t.nextPage?.takeIf { org.schabi.newpipe.extractor.Page.isValid(it) }
            t.relatedItems.filterIsInstance<StreamInfoItem>().map(::vid) to next?.let { More(tab, it) }
        }
    } catch (_: Exception) {
        emptyList<Vid>() to null
    }

    fun vid(it: StreamInfoItem): Vid {
        val when_ = runCatching { it.uploadDate?.offsetDateTime() }.getOrNull()
        val date = when_?.let(::ago) ?: it.textualUploadDate?.takeIf { s -> !s.contains('T') }
        val meta = listOfNotNull(it.uploaderName?.ifEmpty { null }, views(it.viewCount), date?.ifEmpty { null })
            .joinToString(" · ")
        return Vid(
            it.url, it.name, it.uploaderName, it.uploaderUrl,
            Sources.bestThumb(it.thumbnails, 300), it.duration, meta,
            when_?.toInstant()?.toEpochMilli() ?: 0, it.viewCount
        )
    }

    /** « il y a 3 j » à partir d'une date en millisecondes (null si inconnue). */
    fun agoMs(ms: Long): String? = if (ms <= 0) null
        else ago(java.time.Instant.ofEpochMilli(ms).atOffset(java.time.ZoneOffset.UTC))

    /** « Chaîne · 12 k vues · il y a 3 j » */
    fun meta(uploader: String?, views: Long, dateMs: Long): String =
        listOfNotNull(uploader?.ifEmpty { null }, views(views), agoMs(dateMs)).joinToString(" · ")

    /** « 3 décembre 2026 » */
    fun fullDate(ms: Long): String =
        java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRANCE)
            .format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))

    fun looksLikeUrl(s: String) = s.startsWith("http://") || s.startsWith("https://") ||
        s.contains("youtu.be/") || s.contains("youtube.com/")

    fun formatDuration(sec: Long): String {
        if (sec <= 0) return ""
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private fun short(d: Double): String {
        val s = if (d >= 100) String.format(Locale.FRANCE, "%.0f", d) else String.format(Locale.FRANCE, "%.1f", d)
        return s.removeSuffix(",0")
    }

    fun count(n: Long): String? = when {
        n < 0 -> null
        n >= 1_000_000_000 -> short(n / 1e9) + " Md"
        n >= 1_000_000 -> short(n / 1e6) + " M"
        n >= 1_000 -> short(n / 1e3) + " k"
        else -> n.toString()
    }

    fun views(n: Long) = count(n)?.let { "$it vues" }

    fun subs(n: Long) = count(n)?.let { "$it abonnés" }

    fun ago(t: OffsetDateTime): String {
        val s = Duration.between(t, OffsetDateTime.now()).seconds.coerceAtLeast(0)
        return when {
            s < 3600 -> "il y a ${(s / 60).coerceAtLeast(1)} min"
            s < 86_400 -> "il y a ${s / 3600} h"
            s < 7 * 86_400 -> "il y a ${s / 86_400} j"
            s < 30 * 86_400 -> "il y a ${s / 604_800} sem."
            s < 365 * 86_400 -> "il y a ${s / 2_592_000} mois"
            else -> (s / 31_536_000).let { "il y a $it an" + if (it > 1) "s" else "" }
        }
    }
}
