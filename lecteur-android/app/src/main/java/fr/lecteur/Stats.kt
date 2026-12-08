package fr.lecteur

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.Calendar

/**
 * Statistiques d'écoute par mois, pour le récap : temps passé, artistes, titres, podcasts et chaînes les plus écoutés.
 * Tout reste sur le téléphone.
 */
object Stats {
    private lateinit var p: SharedPreferences

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences(Profiles.file("stats"), Context.MODE_PRIVATE)
    }

    private val ready get() = ::p.isInitialized

    fun monthKey(cal: Calendar = Calendar.getInstance()) = "%04d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)

    /** Mois qui ont des données, du plus récent au plus ancien. */
    fun months(): List<String> = if (!ready) emptyList() else p.all.keys.filter { it.startsWith("m_") }.map { it.removePrefix("m_") }.sortedDescending()

    @Synchronized private fun edit(block: (JSONObject) -> Unit) {
        if (!ready) return
        val k = "m_" + monthKey()
        val o = try { JSONObject(p.getString(k, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        block(o)
        p.edit().putString(k, o.toString()).apply()
    }

    @Synchronized fun month(key: String): JSONObject =
        if (!ready) JSONObject() else try { JSONObject(p.getString("m_$key", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }

    private fun JSONObject.bump(group: String, id: String, info: (JSONObject) -> Unit = {}) {
        val g = optJSONObject(group) ?: JSONObject().also { put(group, it) }
        val e = g.optJSONObject(id) ?: JSONObject().also { g.put(id, it) }
        e.put("n", e.optInt("n") + 1)
        info(e)
        // On limite la taille : les éléments écoutés une seule fois partent en premier
        if (g.length() > 400) {
            val weakest = g.keys().asSequence().minByOrNull { g.optJSONObject(it)?.optInt("n") ?: 0 }
            if (weakest != null && weakest != id) g.remove(weakest)
        }
    }

    fun played(t: Track) = edit { o ->
        o.bump("tracks", t.url) { it.put("title", t.title).put("artist", t.artist).put("thumb", t.thumb).put("artistUrl", t.artistUrl).put("duration", t.duration) }
        t.artist?.let { a -> o.bump("artists", a) { it.put("url", t.artistUrl) } }
    }

    fun video(v: Vid) = edit { o ->
        v.uploader?.let { u -> o.bump("channels", u) { it.put("url", v.uploaderUrl) } }
        o.put("videos", o.optInt("videos") + 1)
    }

    fun episode(e: Episode) = edit { o ->
        o.bump("podcasts", e.podcastTitle) { it.put("art", e.podcastArt ?: e.image).put("feed", e.feedUrl) }
        o.put("episodes", o.optInt("episodes") + 1)
    }

    /** Temps d'écoute réellement passé, par type (music, video, audio). */
    fun listened(kind: String, ms: Long) = edit { o ->
        o.put("ms_$kind", o.optLong("ms_$kind") + ms)
        // Quand : par heure, par jour de la semaine, et les jours où on a écouté
        val c = Calendar.getInstance()
        val h = "h_" + c.get(Calendar.HOUR_OF_DAY)
        val w = "w_" + c.get(Calendar.DAY_OF_WEEK)
        o.put(h, o.optLong(h) + ms)
        o.put(w, o.optLong(w) + ms)
        o.put("dd_" + c.get(Calendar.DAY_OF_MONTH), 1)
    }

    /** Part d'écoute par moment de la journée, pour un mois : (libellé, pourcentage). */
    fun moments(month: JSONObject): List<Pair<String, Int>> {
        fun sum(r: IntRange) = r.sumOf { month.optLong("h_$it") }
        val parts = listOf(
            "Le matin (6 h – 12 h)" to sum(6..11),
            "L'après-midi (12 h – 18 h)" to sum(12..17),
            "Le soir (18 h – minuit)" to sum(18..23),
            "La nuit (minuit – 6 h)" to sum(0..5)
        )
        val total = parts.sumOf { it.second }
        if (total <= 0) return emptyList()
        return parts.map { it.first to ((it.second * 100 + total / 2) / total).toInt() }
    }

    private val dayNames = mapOf(Calendar.MONDAY to "lundi", Calendar.TUESDAY to "mardi", Calendar.WEDNESDAY to "mercredi",
        Calendar.THURSDAY to "jeudi", Calendar.FRIDAY to "vendredi", Calendar.SATURDAY to "samedi", Calendar.SUNDAY to "dimanche")

    /** Jour de la semaine où l'on écoute le plus. */
    fun busiestDay(month: JSONObject): String? =
        dayNames.keys.maxByOrNull { month.optLong("w_$it") }?.takeIf { month.optLong("w_$it") > 0 }?.let { dayNames[it] }

    /** Heure la plus écoutée (0–23). */
    fun busiestHour(month: JSONObject): Int? = (0..23).maxByOrNull { month.optLong("h_$it") }?.takeIf { month.optLong("h_$it") > 0 }

    fun daysListened(month: JSONObject): Int = (1..31).count { month.has("dd_$it") }

    class Item(val id: String, val n: Int, val data: JSONObject)

    fun top(month: JSONObject, group: String, max: Int = 5): List<Item> {
        val g = month.optJSONObject(group) ?: return emptyList()
        return g.keys().asSequence().map { Item(it, g.optJSONObject(it)?.optInt("n") ?: 0, g.optJSONObject(it) ?: JSONObject()) }
            .sortedByDescending { it.n }.take(max).toList()
    }

    fun minutes(month: JSONObject, kind: String? = null): Long =
        (if (kind != null) month.optLong("ms_$kind") else listOf("music", "video", "audio").sumOf { month.optLong("ms_$it") }) / 60_000

    private val names = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")

    /** « décembre 2026 » */
    fun label(key: String): String {
        val (y, m) = key.split("-").map { it.toIntOrNull() ?: 0 }
        return "${names.getOrElse(m - 1) { "?" }} $y"
    }

    fun monthName(key: String) = names.getOrElse((key.substringAfter("-").toIntOrNull() ?: 1) - 1) { "" }
}
