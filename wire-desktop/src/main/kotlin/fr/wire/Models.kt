package fr.wire

/** Une vidéo YouTube. duration en secondes. */
data class Vid(
    val url: String,
    val title: String,
    val uploader: String?,
    val uploaderUrl: String?,
    val thumb: String?,
    val duration: Long,
    val meta: String? = null,
    /** Date de mise en ligne (ms), 0 si inconnue. */
    val date: Long = 0
)

/** Un titre de musique (YouTube Music). */
data class Track(val url: String, val title: String, val artist: String?, val thumb: String?, val duration: Long)

data class Album(val url: String, val title: String, val artist: String?, val thumb: String?)
data class Artist(val url: String, val name: String, val thumb: String?)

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
    val description: String? = null
) {
    val id get() = "pod:$audioUrl"
}

data class Station(val key: String, val name: String, val group: String) {
    val url get() = "https://icecast.radiofrance.fr/$key-midfi.mp3"
}

/** Ce que le lecteur sait lire. */
enum class Kind { VIDEO, MUSIC, EPISODE, RADIO, FILE }

data class PlayItem(
    val id: String,        // url YouTube, "pod:…", "radio:…"
    val kind: Kind,
    val title: String,
    val subtitle: String?,
    val thumb: String?,
    val url: String,       // adresse à résoudre / lire
    val duration: Long = 0 // secondes, 0 = inconnue
) {
    /** Pour les titres : la version « Track » (j'aime, playlists). */
    fun asTrack() = Track(url, title, subtitle, thumb, duration)

    companion object {
        fun of(v: Vid) = PlayItem(v.url, Kind.VIDEO, v.title, v.uploader, v.thumb, v.url, v.duration)
        fun of(t: Track) = PlayItem(t.url, Kind.MUSIC, t.title, t.artist, t.thumb, t.url, t.duration)
        fun of(e: Episode) = PlayItem(e.id, Kind.EPISODE, e.title, e.podcastTitle, e.image ?: e.podcastArt, e.audioUrl, e.duration)
        fun of(s: Station) = PlayItem("radio:${s.key}", Kind.RADIO, s.name, "En direct · ${s.group}", null, s.url)
        fun of(d: Store.Download) = PlayItem("file:" + d.path, Kind.FILE, d.title, d.sub, d.thumb, d.path)
    }
}

object Radio {
    val main = listOf(
        Station("franceinter", "France Inter", "Radio France"),
        Station("franceinfo", "franceinfo", "Radio France"),
        Station("franceculture", "France Culture", "Radio France"),
        Station("francemusique", "France Musique", "Radio France"),
        Station("fip", "FIP", "Radio France"),
        Station("mouv", "Mouv'", "Radio France")
    )
    val fip = listOf(
        Station("fiprock", "FIP Rock", "FIP"),
        Station("fipjazz", "FIP Jazz", "FIP"),
        Station("fipgroove", "FIP Groove", "FIP"),
        Station("fipworld", "FIP Monde", "FIP"),
        Station("fipnouveautes", "FIP Nouveautés", "FIP"),
        Station("fipreggae", "FIP Reggae", "FIP"),
        Station("fipelectro", "FIP Électro", "FIP"),
        Station("fipmetal", "FIP Metal", "FIP"),
        Station("fippop", "FIP Pop", "FIP"),
        Station("fiphiphop", "FIP Hip-Hop", "FIP")
    )
}

object Fmt {
    fun duration(sec: Long): String {
        if (sec <= 0) return ""
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun ago(ms: Long): String? {
        if (ms <= 0) return null
        val s = ((System.currentTimeMillis() - ms) / 1000).coerceAtLeast(0)
        return when {
            s < 3600 -> "il y a ${(s / 60).coerceAtLeast(1)} min"
            s < 86_400 -> "il y a ${s / 3600} h"
            s < 7 * 86_400 -> "il y a ${s / 86_400} j"
            s < 30 * 86_400 -> "il y a ${s / 604_800} sem."
            s < 365 * 86_400 -> "il y a ${s / 2_592_000} mois"
            else -> (s / 31_536_000).let { "il y a $it an" + if (it > 1) "s" else "" }
        }
    }

    private fun short(d: Double): String {
        val s = if (d >= 100) String.format(java.util.Locale.FRANCE, "%.0f", d) else String.format(java.util.Locale.FRANCE, "%.1f", d)
        return s.removeSuffix(",0")
    }

    fun count(n: Long): String? = when {
        n < 0 -> null
        n >= 1_000_000_000 -> short(n / 1e9) + " Md"
        n >= 1_000_000 -> short(n / 1e6) + " M"
        n >= 1_000 -> short(n / 1e3) + " k"
        else -> n.toString()
    }
}
