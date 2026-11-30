package fr.wire

import org.json.JSONArray

/** Passages sponsorisés à sauter (sponsor.ajay.app), en mode confidentiel. */
object SponsorBlock {
    class Segment(val start: Long, val end: Long, val category: String)

    val labels = mapOf(
        "sponsor" to "Sponsor", "selfpromo" to "Autopromo", "interaction" to "Rappel d'abonnement",
        "intro" to "Intro", "outro" to "Générique de fin"
    )

    @Volatile var segments: List<Segment> = emptyList(); private set
    @Volatile private var forUrl: String? = null

    fun load(url: String) {
        segments = emptyList()
        forUrl = url
        if (!Store.flag("sponsorBlock", true)) return
        val id = Relay.videoId(url) ?: return
        val list = try {
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
            val cats = JSONArray(listOf("sponsor", "selfpromo", "interaction")).toString()
            val arr = JSONArray(Net.get("https://sponsor.ajay.app/api/skipSegments/${hash.take(4)}?categories=${Net.enc(cats)}"))
            val mine = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("videoID") == id }
            val segs = mine?.optJSONArray("segments") ?: JSONArray()
            (0 until segs.length()).mapNotNull { i ->
                val o = segs.optJSONObject(i) ?: return@mapNotNull null
                val s = o.optJSONArray("segment") ?: return@mapNotNull null
                Segment((s.optDouble(0) * 1000).toLong(), (s.optDouble(1) * 1000).toLong(), o.optString("category"))
            }.filter { it.end > it.start + 1000 }
        } catch (_: Exception) {
            emptyList()
        }
        if (forUrl == url) segments = list
    }

    /** Passage à sauter à cette position, ou null. */
    fun at(url: String, pos: Long): Segment? {
        if (forUrl != url) return null
        return segments.firstOrNull { pos >= it.start && pos < it.end - 700 }
    }
}
