package fr.lecteur

/** Radios en direct : flux publics et gratuits de Radio France. */
object Radio {
    class Station(val key: String, val name: String, val group: String) {
        val url get() = "https://icecast.radiofrance.fr/$key-midfi.mp3"
        val mediaId get() = "radio:$key"
        /** Vignette dessinée par l'appli (couleurs de la station + nom court). */
        val art get() = "wire-station:$key"
    }

    /** Couleurs (dégradé) et nom court affichés sur la vignette de chaque station. */
    fun look(key: String): Triple<Int, Int, String> = when (key) {
        "franceinter" -> Triple(0xFFE2001A.toInt(), 0xFF7A0010.toInt(), "inter")
        "franceinfo" -> Triple(0xFFFFC400.toInt(), 0xFFE65100.toInt(), "info")
        "franceculture" -> Triple(0xFF8E24AA.toInt(), 0xFF3E1A78.toInt(), "culture")
        "francemusique" -> Triple(0xFFD81B60.toInt(), 0xFF6A1B9A.toInt(), "musique")
        "fip" -> Triple(0xFFEC407A.toInt(), 0xFFAD1457.toInt(), "fip")
        "mouv" -> Triple(0xFF00BFA5.toInt(), 0xFF00695C.toInt(), "mouv'")
        else -> Triple(0xFFEC407A.toInt(), 0xFF4A148C.toInt(), key.removePrefix("fip").ifEmpty { "fip" })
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
