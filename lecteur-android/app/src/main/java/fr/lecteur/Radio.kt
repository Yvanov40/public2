package fr.lecteur

/** Radios en direct : flux publics et gratuits de Radio France. */
object Radio {
    class Station(val key: String, val name: String, val group: String) {
        val url get() = "https://icecast.radiofrance.fr/$key-midfi.mp3"
        val mediaId get() = "radio:$key"
    }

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

    val all get() = main + fip

    fun byMediaId(id: String) = all.firstOrNull { it.mediaId == id }
}
