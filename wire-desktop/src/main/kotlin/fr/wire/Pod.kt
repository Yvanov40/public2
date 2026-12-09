package fr.wire

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Podcasts : recherche (Apple Podcasts, fyyd) et lecture des flux RSS. */
object Pod {
    private fun norm(u: String) = u.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    suspend fun search(term: String): List<Podcast> = coroutineScope {
        val a = async(Dispatchers.IO) { runCatching { searchApple(term) }.getOrDefault(emptyList()) }
        val f = async(Dispatchers.IO) { runCatching { searchFyyd(term) }.getOrDefault(emptyList()) }
        val la = a.await(); val lf = f.await()
        val seen = HashSet<String>()
        val out = mutableListOf<Podcast>()
        for (i in 0 until maxOf(la.size, lf.size)) for (p in listOfNotNull(la.getOrNull(i), lf.getOrNull(i))) {
            if (seen.add(norm(p.feedUrl)) && seen.add((p.title + "|" + p.author.orEmpty()).lowercase())) out += p
        }
        out
    }

    private fun searchApple(term: String): List<Podcast> {
        val url = "https://itunes.apple.com/search?media=podcast&entity=podcast&country=FR&limit=25&term=" + Net.enc(term)
        val arr = JSONObject(Net.get(url)).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("feedUrl").ifEmpty { return@mapNotNull null }
            Podcast(feed, o.optString("collectionName"), o.optString("artistName").ifEmpty { null },
                o.optString("artworkUrl600").ifEmpty { o.optString("artworkUrl100") }.ifEmpty { null })
        }
    }

    private fun searchFyyd(term: String): List<Podcast> {
        val url = "https://api.fyyd.de/0.2/search/podcast?count=20&title=" + Net.enc(term)
        val arr = JSONObject(Net.get(url)).optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("xmlURL").ifEmpty { return@mapNotNull null }
            Podcast(feed, clean(o.optString("title")).ifEmpty { feed }, o.optString("author").ifEmpty { null }?.let { clean(it) },
                o.optString("imgURL").ifEmpty { null })
        }
    }

    /** Flux derrière un lien : flux direct, page Apple Podcasts, ou page qui annonce son flux. */
    suspend fun discover(input: String): List<String> = withContext(Dispatchers.IO) {
        val url = if (input.startsWith("http")) input else "https://$input"
        if (Net.host(url).contains("apple.com")) {
            Regex("id(\\d{5,})").find(url)?.groupValues?.get(1)?.let { id ->
                val arr = JSONObject(Net.get("https://itunes.apple.com/lookup?id=$id&entity=podcast")).optJSONArray("results")
                val feed = arr?.optJSONObject(0)?.optString("feedUrl").orEmpty()
                if (feed.isNotEmpty()) return@withContext listOf(feed)
            }
        }
        val body = Net.get(url)
        val head = body.take(2000).lowercase()
        if (head.contains("<rss") || head.contains("<feed")) return@withContext listOf(url)
        Regex("<link[^>]+>", RegexOption.IGNORE_CASE).findAll(body).map { it.value }
            .filter { t -> t.lowercase().let { it.contains("alternate") && (it.contains("rss+xml") || it.contains("atom+xml")) } }
            .mapNotNull { t -> Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1) }
            .map { java.net.URI(url).resolve(it.replace("&amp;", "&")).toString() }
            .distinct().toList()
    }

    suspend fun feed(url: String): Pair<Podcast, List<Episode>> = withContext(Dispatchers.IO) {
        val xml = if (url.startsWith("http://")) {
            try { Net.get("https://" + url.removePrefix("http://")) } catch (_: Exception) { Net.get(url) }
        } else Net.get(url)
        parse(url, xml)
    }

    private val entity = Regex("&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")

    /** Décode les entités HTML des titres (certains flux les codent deux fois : « &amp;#x27; »). */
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

    private fun parse(feedUrl: String, xml: String): Pair<Podcast, List<Episode>> {
        val p = KXmlParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Tolérant : entités HTML (&nbsp;…) et petites erreurs fréquentes dans les flux
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        p.setInput(xml.reader())
        var title = ""; var author: String? = null; var art: String? = null
        val eps = mutableListOf<MutableMap<String, String>>()
        var item: MutableMap<String, String>? = null
        var inImage = false
        val text = StringBuilder()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    text.setLength(0)
                    when (p.name) {
                        "item", "entry" -> item = mutableMapOf()
                        "image" -> if (item == null) inImage = true
                        "itunes:image" -> p.getAttributeValue(null, "href")?.let { h ->
                            val m = item
                            if (m != null) m["image"] = h else if (art == null) art = h
                        }
                        "enclosure" -> p.getAttributeValue(null, "url")?.let { u -> item?.set("url", u) }
                        "media:content" -> p.getAttributeValue(null, "url")?.let { u -> item?.let { if (it["url"] == null) it["url"] = u } }
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = text.toString().trim()
                    val m = item
                    when {
                        p.name == "item" || p.name == "entry" -> { if (m != null) eps += m; item = null }
                        p.name == "image" -> inImage = false
                        m != null -> when (p.name) {
                            "title" -> if (t.isNotEmpty()) m["title"] = t
                            "pubDate", "published" -> m["date"] = t
                            "itunes:duration" -> m["duration"] = t
                            "description", "itunes:summary", "summary", "content:encoded" ->
                                if (t.isNotEmpty() && m["desc"] == null) m["desc"] = t
                        }
                        inImage && p.name == "url" -> { if (t.isNotEmpty() && art == null) art = t }
                        p.name == "title" && title.isEmpty() -> title = t
                        p.name == "itunes:author" && author == null -> author = t.ifEmpty { null }
                    }
                    text.setLength(0)
                }
            }
            ev = p.next()
        }
        val podcast = Podcast(feedUrl, clean(title).ifEmpty { feedUrl }, author?.let { clean(it) }, art)
        val episodes = eps.mapNotNull { m ->
            val audio = m["url"] ?: return@mapNotNull null
            Episode(m["title"]?.let { clean(it) } ?: "Épisode", audio, parseDate(m["date"]), parseDuration(m["duration"]),
                m["image"], podcast.title, art, feedUrl, m["desc"])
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
        for (f in dateFormats) try { return ZonedDateTime.parse(v, f).toInstant().toEpochMilli() } catch (_: Exception) {}
        return 0
    }

    private fun parseDuration(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        val parts = s.trim().split(":").map { it.trim().toDoubleOrNull() ?: return 0 }
        return parts.fold(0.0) { acc, x -> acc * 60 + x }.toLong()
    }
}
