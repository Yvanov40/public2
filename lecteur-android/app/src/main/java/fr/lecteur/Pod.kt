package fr.lecteur

import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Podcast(val feedUrl: String, val title: String, val author: String?, val artwork: String?)

data class Episode(
    val title: String,
    val audioUrl: String,
    val date: Long,
    val duration: Long,
    val image: String?,
    val podcastTitle: String,
    val podcastArt: String?,
    val feedUrl: String,
    val description: String? = null,
    val chapters: List<Pair<Long, String>> = emptyList()
)

/** Podcasts : recherche dans l'annuaire Apple et lecture des flux RSS (Acast, etc.). */
object Pod {
    private val entity = Regex("&(#[xX][0-9a-fA-F]+|#[0-9]+|amp|quot|apos|lt|gt|nbsp|rsquo|lsquo|rdquo|ldquo|hellip|ndash|mdash|eacute|egrave|agrave|ccedil);")

    /**
     * Certains flux codent deux fois les caractères (« &amp;#x27; » au lieu de « ' ») :
     * on décode les entités HTML, jusqu'à deux passes, sans toucher au reste du texte.
     */
    fun clean(s: String): String {
        if ('&' !in s) return s
        var out = s
        repeat(2) {
            out = entity.replace(out) { m ->
                val k = m.groupValues[1]
                when {
                    k.startsWith("#x") || k.startsWith("#X") -> k.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                    k.startsWith("#") -> k.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
                    else -> when (k) {
                        "amp" -> "&"; "quot" -> "\""; "apos" -> "'"; "lt" -> "<"; "gt" -> ">"; "nbsp" -> "\u00A0"
                        "rsquo" -> "’"; "lsquo" -> "‘"; "rdquo" -> "”"; "ldquo" -> "“"; "hellip" -> "…"
                        "ndash" -> "–"; "mdash" -> "—"; "eacute" -> "é"; "egrave" -> "è"; "agrave" -> "à"; "ccedil" -> "ç"
                        else -> m.value
                    }
                }
            }
        }
        return out
    }

    private val client get() = DownloaderImpl.instance.client

    private fun get(url: String): String {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string() ?: throw IOException("réponse vide")
        }
    }

    /** Recherche dans deux annuaires (Apple Podcasts et fyyd), résultats fusionnés. */
    suspend fun search(term: String, more: Boolean = false): List<Podcast> = coroutineScope {
        val apple = async(Dispatchers.IO) { runCatching { searchApple(term, if (more) 100 else 20) }.getOrDefault(emptyList()) }
        val fyyd = async(Dispatchers.IO) { runCatching { searchFyyd(term, if (more) 50 else 20) }.getOrDefault(emptyList()) }
        val a = apple.await()
        val f = fyyd.await()
        if (a.isEmpty() && f.isEmpty()) {
            // Les deux ont échoué ou rien trouvé : on relance Apple pour remonter l'erreur éventuelle
            return@coroutineScope withContext(Dispatchers.IO) { searchApple(term) }
        }
        val seen = HashSet<String>()
        val out = mutableListOf<Podcast>()
        // Entremêle les deux sources, sans doublons (même flux ou même titre + auteur)
        for (i in 0 until maxOf(a.size, f.size)) {
            for (p in listOfNotNull(a.getOrNull(i), f.getOrNull(i))) {
                val k1 = norm(p.feedUrl)
                val k2 = (p.title + "|" + p.author.orEmpty()).lowercase().trim()
                if (seen.add(k1) && seen.add(k2)) out += p
            }
        }
        out
    }

    private fun norm(u: String) = u.lowercase().removePrefix("https://").removePrefix("http://")
        .removePrefix("www.").trimEnd('/')

    /** Genre Apple Podcasts d'un podcast (« Humour », « Actualités »…), d'après son titre. */
    private fun genreOf(p: Podcast): String? = runCatching {
        val url = Uri.parse("https://itunes.apple.com/search").buildUpon()
            .appendQueryParameter("media", "podcast").appendQueryParameter("entity", "podcast")
            .appendQueryParameter("country", "FR").appendQueryParameter("limit", "5")
            .appendQueryParameter("term", p.title).build().toString()
        val arr = JSONObject(get(url)).optJSONArray("results") ?: return@runCatching null
        val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        val same = all.firstOrNull { norm(it.optString("feedUrl")) == norm(p.feedUrl) } ?: all.firstOrNull()
        same?.optString("primaryGenreName")?.ifEmpty { null }?.takeIf { it != "Podcasts" }
    }.getOrNull()

    /** Podcasts à découvrir : même genre que les abonnements, pas encore suivis. */
    suspend fun similar(subs: List<Podcast>): List<Podcast> = withContext(Dispatchers.IO) {
        if (subs.isEmpty()) return@withContext emptyList()
        val genres = subs.shuffled().take(3).mapNotNull { genreOf(it) }.distinct()
        val known = subs.map { norm(it.feedUrl) }.toSet()
        val found = genres.map { g -> runCatching { searchApple(g) }.getOrDefault(emptyList()) }
        val out = LinkedHashMap<String, Podcast>()
        val n = found.maxOfOrNull { it.size } ?: 0
        for (i in 0 until n) for (l in found) l.getOrNull(i)?.let { p ->
            val k = norm(p.feedUrl)
            if (k !in known) out.putIfAbsent(k, p)
        }
        out.values.take(15).toList()
    }

    private fun searchApple(term: String, limit: Int = 20): List<Podcast> {
        val url = Uri.parse("https://itunes.apple.com/search").buildUpon()
            .appendQueryParameter("media", "podcast")
            .appendQueryParameter("entity", "podcast")
            .appendQueryParameter("country", "FR")
            .appendQueryParameter("limit", limit.toString())
            .appendQueryParameter("term", term)
            .build().toString()
        val arr = JSONObject(get(url)).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("feedUrl").ifEmpty { return@mapNotNull null }
            Podcast(
                feed, o.optString("collectionName"), o.optString("artistName").ifEmpty { null },
                o.optString("artworkUrl600").ifEmpty { o.optString("artworkUrl100") }.ifEmpty { null }
            )
        }
    }

    private fun searchFyyd(term: String, count: Int = 20): List<Podcast> {
        val url = Uri.parse("https://api.fyyd.de/0.2/search/podcast").buildUpon()
            .appendQueryParameter("title", term)
            .appendQueryParameter("count", count.toString())
            .build().toString()
        val arr = JSONObject(get(url)).optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("xmlURL").ifEmpty { return@mapNotNull null }
            Podcast(
                feed, o.optString("title").ifEmpty { feed }, o.optString("author").ifEmpty { null },
                o.optString("imgURL").ifEmpty { o.optString("layoutImageURL") }.ifEmpty { null }
            )
        }
    }

    /**
     * Trouve le(s) flux RSS derrière un lien : flux direct, page Apple Podcasts,
     * ou page web qui annonce son flux (balise <link rel="alternate">).
     */
    suspend fun discover(input: String): List<String> = withContext(Dispatchers.IO) {
        val url = if (input.startsWith("http")) input else "https://$input"
        val uri = Uri.parse(url)
        // Lien Apple Podcasts : …/id1234567890
        if (uri.host.orEmpty().contains("apple.com")) {
            Regex("id(\\d{5,})").find(url)?.groupValues?.get(1)?.let { id ->
                val arr = JSONObject(get("https://itunes.apple.com/lookup?id=$id&entity=podcast"))
                    .optJSONArray("results")
                val feed = arr?.optJSONObject(0)?.optString("feedUrl").orEmpty()
                if (feed.isNotEmpty()) return@withContext listOf(feed)
            }
        }
        val body = get(url)
        val head = body.take(2000).lowercase()
        if (head.contains("<rss") || head.contains("<feed") || head.contains("<rdf:rdf")) return@withContext listOf(url)
        val links = Regex("<link[^>]+>", RegexOption.IGNORE_CASE).findAll(body).map { it.value }
            .filter { tag ->
                val t = tag.lowercase()
                t.contains("alternate") && (t.contains("application/rss+xml") || t.contains("application/atom+xml"))
            }
            .mapNotNull { tag -> Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) }
            .map { href -> java.net.URI(url).resolve(href.replace("&amp;", "&")).toString() }
            .distinct()
            .toList()
        if (links.isNotEmpty()) return@withContext links
        // Pages sans balise <link> (Radio France et autres) : adresse de flux écrite dans la page
        Regex("https?:\\\\?/\\\\?/[^\"'\\s<>]+?\\.(?:xml|rss)(?:\\?[^\"'\\s<>]*)?", RegexOption.IGNORE_CASE)
            .findAll(body).map { it.value.replace("\\/", "/").replace("&amp;", "&") }
            .filter { u -> val l = u.lowercase(); l.contains("rss") || l.contains("podcast") || l.contains("feed") }
            .filterNot { it.contains("sitemap", ignoreCase = true) }
            .distinct().take(5).toList()
    }

    private fun simplify(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Titre d'une page (balise og:title, sinon <title>), sans le nom du site. */
    private fun pageTitle(body: String): String? {
        val og = Regex("<meta[^>]+(?:property|name)=[\"']og:title[\"'][^>]*>", RegexOption.IGNORE_CASE).find(body)?.value
            ?.let { Regex("content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
        val raw = og ?: Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1) ?: return null
        return android.text.Html.fromHtml(raw, 0).toString()
            .split(" | ", " - Podcast", " – Podcast", " | Podcast", " - Écouter", " | Écouter").first()
            .removeSuffix(" | Spotify").trim().ifEmpty { null }
    }

    /**
     * Lien d'une appli fermée (Spotify, Deezer…) ou page sans flux : on lit le titre de l'émission
     * et on cherche le même podcast dans les annuaires ouverts (Apple, fyyd), qui donnent son flux RSS.
     */
    suspend fun bridge(url: String, body: String? = null): List<Podcast> {
        val page = body ?: withContext(Dispatchers.IO) { get(url) }
        val title = pageTitle(page) ?: return emptyList()
        val want = simplify(title)
        val found = runCatching { search(title) }.getOrDefault(emptyList())
        val same = found.filter { p ->
            val t = simplify(p.title)
            t == want || t.contains(want) || want.contains(t)
        }
        return same.ifEmpty { found.take(5) }
    }

    /** Adresse sécurisée (https) d'un lien http, si le site la propose. */
    fun secure(url: String): String = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    suspend fun feed(url: String): Pair<Podcast, List<Episode>> = withContext(Dispatchers.IO) {
        // https d'abord ; http seulement si le site ne le propose pas
        val xml = if (url.startsWith("http://")) {
            try { get(secure(url)) } catch (_: Exception) { get(url) }
        } else get(url)
        val (p, eps) = parse(url, xml)
        p to eps.map { e -> e.copy(audioUrl = upgrade(e.audioUrl), image = e.image?.let(::secure)) }
    }

    /** Épisodes : on passe en https quand l'hébergeur le permet (vérifié une fois par site). */
    private val httpsOk = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun upgrade(url: String): String {
        if (!url.startsWith("http://")) return url
        val host = Uri.parse(url).host ?: return url
        val ok = httpsOk.getOrPut(host) {
            try {
                val req = okhttp3.Request.Builder().url("https://$host/").head().build()
                client.newCall(req).execute().use { true }
            } catch (_: Exception) {
                false
            }
        }
        return if (ok) secure(url) else url
    }

    private fun parse(feedUrl: String, xml: String): Pair<Podcast, List<Episode>> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(xml.reader())

        var title = ""; var author: String? = null; var art: String? = null
        val eps = mutableListOf<Triple<MutableMap<String, String>, List<Pair<Long, String>>, Unit>>()
        var chapters = mutableListOf<Pair<Long, String>>()
        var item: MutableMap<String, String>? = null
        var inImage = false
        val text = StringBuilder()

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    text.setLength(0)
                    when (p.name) {
                        "item", "entry" -> {
                            item = mutableMapOf()
                            chapters = mutableListOf()
                        }
                        "psc:chapter" -> if (item != null) {
                            val st = parseDuration(p.getAttributeValue(null, "start")?.substringBefore('.'))
                            val ti = p.getAttributeValue(null, "title")
                            if (ti != null) chapters.add(st * 1000 to ti)
                        }
                        "image" -> if (item == null) inImage = true
                        "itunes:image" -> {
                            val href = p.getAttributeValue(null, "href")
                            val m = item
                            if (href != null) {
                                if (m != null) m["image"] = href
                                else if (art == null) art = href
                            }
                        }
                        "enclosure" -> {
                            val m = item
                            val u = p.getAttributeValue(null, "url")
                            if (m != null && u != null) m["url"] = u
                        }
                        "media:content" -> {
                            val m = item
                            val u = p.getAttributeValue(null, "url")
                            if (m != null && u != null && m["url"] == null) m["url"] = u
                        }
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = text.toString().trim()
                    val m = item
                    when {
                        p.name == "item" || p.name == "entry" -> {
                            if (m != null) eps += Triple(m, chapters.toList(), Unit)
                            item = null
                        }
                        p.name == "image" -> inImage = false
                        m != null -> when (p.name) {
                            "title" -> if (t.isNotEmpty()) m["title"] = Pod.clean(t)
                            "pubDate", "published" -> m["date"] = t
                            "itunes:duration" -> m["duration"] = t
                            "content:encoded" -> if (t.isNotEmpty()) m["desc"] = t
                            "description", "itunes:summary", "summary" ->
                                if (t.isNotEmpty() && m["desc"] == null) m["desc"] = t
                        }
                        inImage && p.name == "url" -> { if (t.isNotEmpty() && art == null) art = t }
                        p.name == "title" && title.isEmpty() -> title = Pod.clean(t)
                        p.name == "itunes:author" && author == null -> author = Pod.clean(t).ifEmpty { null }
                    }
                    text.setLength(0)
                }
            }
            ev = p.next()
        }

        val podcast = Podcast(feedUrl, title.ifEmpty { feedUrl }, author, art)
        val episodes = eps.mapNotNull { (m, ch, _) ->
            val audio = m["url"] ?: return@mapNotNull null
            Episode(
                m["title"] ?: "Épisode", audio, parseDate(m["date"]), parseDuration(m["duration"]),
                m["image"], podcast.title, art, feedUrl, m["desc"], ch
            )
        }
        return podcast to episodes
    }

    private val dateFormats = listOf(
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm Z", Locale.ENGLISH),
        DateTimeFormatter.ISO_OFFSET_DATE_TIME
    )

    private fun parseDate(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val v = s.trim().replace(Regex("\\s+"), " ")
        for (f in dateFormats) {
            try {
                return ZonedDateTime.parse(v, f).toInstant().toEpochMilli()
            } catch (_: Exception) {
            }
        }
        return 0
    }

    private fun parseDuration(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val parts = s.trim().split(":").map { it.trim().toDoubleOrNull() ?: return 0 }
        return parts.fold(0.0) { acc, x -> acc * 60 + x }.toLong()
    }

    fun ago(ms: Long): String? =
        if (ms <= 0) null
        else Yt.ago(java.time.Instant.ofEpochMilli(ms).atOffset(java.time.ZoneOffset.UTC))

    fun mediaId(e: Episode) = "pod:" + e.audioUrl
}
