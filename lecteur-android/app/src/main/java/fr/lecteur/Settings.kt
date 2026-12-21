package fr.lecteur

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate

/** Réglages de l'utilisateur. */
object Settings {
    private lateinit var p: SharedPreferences

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences(Profiles.file("settings"), Context.MODE_PRIVATE)
    }

    class ColorOpt(val key: String, val label: String, val seed: Int, val overlay: Int)

    val colors = listOf(
        ColorOpt("auto", "Fond d'écran", 0, 0),
        ColorOpt("red", "Rouge", 0xFFB4231F.toInt(), R.style.ThemeOverlay_Lecteur_Red),
        ColorOpt("orange", "Orange", 0xFFC46A00.toInt(), R.style.ThemeOverlay_Lecteur_Orange),
        ColorOpt("pink", "Rose", 0xFFC2477F.toInt(), R.style.ThemeOverlay_Lecteur_Pink),
        ColorOpt("purple", "Violet", 0xFF6750A4.toInt(), R.style.ThemeOverlay_Lecteur_Purple),
        ColorOpt("blue", "Bleu", 0xFF0B57D0.toInt(), R.style.ThemeOverlay_Lecteur_Blue),
        ColorOpt("teal", "Turquoise", 0xFF008A8A.toInt(), R.style.ThemeOverlay_Lecteur_Teal),
        ColorOpt("green", "Vert", 0xFF1E8E3E.toInt(), R.style.ThemeOverlay_Lecteur_Green),
        ColorOpt("yellow", "Or", 0xFF8B6A00.toInt(), R.style.ThemeOverlay_Lecteur_Yellow),
        ColorOpt("indigo", "Indigo", 0xFF3F51B5.toInt(), R.style.ThemeOverlay_Lecteur_Indigo),
        ColorOpt("brown", "Terre", 0xFF8B5A2B.toInt(), R.style.ThemeOverlay_Lecteur_Brown),
        ColorOpt("grey", "Graphite", 0xFF4A5568.toInt(), R.style.ThemeOverlay_Lecteur_Grey)
    )

    /** clé → (libellé, famille de police Android, null = police du système) */
    val fonts = listOf(
        Triple("system", "Système", null),
        Triple("condensed", "Condensée", "sans-serif-condensed"),
        Triple("light", "Fine", "sans-serif-light"),
        Triple("medium", "Épaisse", "sans-serif-medium"),
        Triple("serif", "Serif", "serif"),
        Triple("mono", "Machine", "monospace"),
        Triple("casual", "Manuscrite", "casual")
    )

    private fun str(k: String, d: String) = p.getString(k, d) ?: d
    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()

    var layout: String
        get() = str("layout", "cards")
        set(v) = put("layout", v)

    var columns: Int
        get() = p.getInt("columns", 1)
        set(v) = p.edit().putInt("columns", v).apply()

    var tileScale: Float
        get() = p.getFloat("tileScale", 1f)
        set(v) = p.edit().putFloat("tileScale", v).apply()

    /** Affichage propre à une section (« Nouveautés »…) : niveau (0 = liste, 1 à 4 colonnes) et taille. Null : réglage général. */
    fun sectionLook(key: String): Pair<Int, Float>? {
        val v = p.getString("sec:$key", null) ?: return null
        val parts = v.split(",")
        val l = parts.getOrNull(0)?.toIntOrNull() ?: return null
        return l.coerceIn(0, 4) to (parts.getOrNull(1)?.toFloatOrNull() ?: tileScale)
    }

    fun setSectionLook(key: String, look: Pair<Int, Float>?) {
        if (look == null) p.edit().remove("sec:$key").apply()
        else p.edit().putString("sec:$key", "${look.first},${look.second}").apply()
    }

    var color: String
        get() = str("color", "auto")
        set(v) = put("color", v)

    var themeMode: String
        get() = str("theme", "system")
        set(v) = put("theme", v)

    var black: Boolean
        get() = p.getBoolean("black", false)
        set(v) = p.edit().putBoolean("black", v).apply()

    var font: String
        get() = str("font", "system")
        set(v) = put("font", v)

    /** Chromecast avec écran : HD (DASH) ou 360p (un seul fichier, plus sûr). */
    var castHd: Boolean
        get() = p.getBoolean("castHd", true)
        set(v) = p.edit().putBoolean("castHd", v).apply()

    /** Volume maximal de Wire, 100 à 200 %. */
    var eqBass: Int
        get() = p.getInt("eqBass", 0)
        set(v) = p.edit().putInt("eqBass", v).apply()
    var eqVoice: Int
        get() = p.getInt("eqVoice", 0)
        set(v) = p.edit().putInt("eqVoice", v).apply()
    var eqTreble: Int
        get() = p.getInt("eqTreble", 0)
        set(v) = p.edit().putInt("eqTreble", v).apply()
    var boost: Int
        get() = p.getInt("boost", 100)
        set(v) = p.edit().putInt("boost", v).apply()

    var maxHeight: Int
        get() = p.getInt("maxHeight", 1080)
        set(v) = p.edit().putInt("maxHeight", v).apply()

    private fun bool(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun setBool(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()

    var skipSilence: Boolean
        get() = bool("skipSilence", false)
        set(v) = setBool("skipSilence", v)

    /** Égaliseur de volume retiré (grésillements sur certains téléphones) : toujours désactivé. */
    var normalize: Boolean
        get() = false
        set(v) = setBool("normalize", false)

    var autoplay: Boolean
        get() = bool("autoplay", false)
        set(v) = setBool("autoplay", v)

    var pip: Boolean
        get() = bool("pip", false)
        set(v) = setBool("pip", v)

    var sponsorBlock: Boolean
        get() = bool("sponsorBlock", true)
        set(v) = setBool("sponsorBlock", v)

    /** clé SponsorBlock → libellé */
    val sbCategories = listOf(
        "sponsor" to "Sponsors",
        "selfpromo" to "Autopromotion",
        "interaction" to "Rappels « abonne-toi »",
        "intro" to "Intros / attentes",
        "outro" to "Génériques de fin",
        "music_offtopic" to "Hors-sujet (musique)"
    )

    fun sbEnabled(cat: String) = bool("sb_$cat", cat in setOf("sponsor", "selfpromo", "interaction"))
    fun setSb(cat: String, v: Boolean) = setBool("sb_$cat", v)


    var fallback: Boolean
        get() = bool("fallback", true)
        set(v) = setBool("fallback", v)

    var checkNew: Boolean
        get() = bool("checkNew", true)
        set(v) = setBool("checkNew", v)

    var autoDownload: Boolean
        get() = bool("autoDownload", false)
        set(v) = setBool("autoDownload", v)

    /** Podcasts : ordre des épisodes (new, old, long, short) et filtre (all, unplayed, started, played). */
    var podSort: String
        get() = p.getString("podSort", "new") ?: "new"
        set(v) = p.edit().putString("podSort", v).apply()

    var podFilter: String
        get() = p.getString("podFilter", "all") ?: "all"
        set(v) = p.edit().putString("podFilter", v).apply()

    /** Style : formes, contours et titres (moderne, doux, net, magazine). */
    val styles = listOf(
        Triple("modern", "Moderne", 0),
        Triple("soft", "Doux", R.style.ThemeOverlay_Lecteur_Style_Soft),
        Triple("sharp", "Net", R.style.ThemeOverlay_Lecteur_Style_Sharp),
        Triple("magazine", "Magazine", R.style.ThemeOverlay_Lecteur_Style_Magazine)
    )

    var style: String
        get() = p.getString("style", "modern") ?: "modern"
        set(v) = p.edit().putString("style", v).apply()

    var autoUpdate: Boolean
        get() = bool("autoUpdate", true)
        set(v) = setBool("autoUpdate", v)
    /** Bandeau « Reprendre » fermé pour cet élément (clé|date) : il revient si on réécoute autre chose. */
    /** Groupes de réglages repliés (titres séparés par des virgules). */
    var settingsFolded: Set<String>
        get() = (p.getString("settingsFolded", null) ?: "Personnalisation,Lecture,SponsorBlock,Nouveautés,Données,Application")
            .split(",").filter { it.isNotEmpty() }.toSet()
        set(v) = p.edit().putString("settingsFolded", v.joinToString(",")).apply()

    /** Astuces déjà montrées une fois. */
    var tipsSeen: Set<String>
        get() = (p.getString("tipsSeen", "") ?: "").split(",").filter { it.isNotEmpty() }.toSet()
        set(v) = p.edit().putString("tipsSeen", v.joinToString(",")).apply()

    var resumeHidden: String
        get() = p.getString("resumeHidden2", "") ?: ""
        set(v) = p.edit().putString("resumeHidden2", v).apply()
    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) = p.edit().putLong("lastUpdateCheck", v).apply()

    // ——— Personnalisation ———

    /** Onglets affichés en plus de « Tout » (musique, vidéos, podcasts). */
    var tabs: List<String>
        get() = str("tabs", "music,videos,podcasts").split(',').filter { it in listOf("music", "videos", "podcasts") }
        set(v) = put("tabs", v.joinToString(","))

    /** Navigation : « bubbles » (logos ronds), « tabs » (onglets avec leur nom), « single » (tout sur une page d'accueil). */
    var navMode: String
        get() = p.getString("navMode", "bubbles") ?: "bubbles"
        set(v) = p.edit().putString("navMode", v).apply()

    /** Disposition des pages d'accueil : « grid » (sections en grille) ou « rows » (une rangée qui défile par section). */
    var sectionLayout: String
        get() = p.getString("sectionLayout", "grid") ?: "grid"
        set(v) = p.edit().putString("sectionLayout", v).apply()

    /** « Accès rapide » en tête des pages : ce qu'on a ouvert dernièrement. */
    var quickAccess: Boolean
        get() = p.getBoolean("quickAccess", true)
        set(v) = p.edit().putBoolean("quickAccess", v).apply()

    /** Onglet ouvert au lancement. */
    var startTab: String
        get() = str("startTab", "all")
        set(v) = put("startTab", v)

    /** Sections de « Tout », dans l'ordre ; masquées à part. */
    val homeSections = listOf(
        "quick" to "Mes artistes et mes lectures",
        "favs" to "Mes favoris",
        "device" to "Sur le téléphone",
        "resume" to "Reprendre",
        "later" to "À écouter",
        "recap" to "Récap du mois",
        "suggest" to "Suggestions",
        "albums" to "Ta musique",
        "episodes" to "Nouveaux épisodes",
        "channels" to "Nouveautés de tes chaînes",
        "foryou" to "Pour toi"
    )
    var homeOrder: List<String>
        get() {
            val saved = str("homeOrder", "").split(',').filter { k -> homeSections.any { it.first == k } }
            return saved + homeSections.map { it.first }.filterNot { it in saved }
        }
        set(v) = put("homeOrder", v.joinToString(","))
    var homeHidden: Set<String>
        get() = str("homeHidden", "").split(',').filter { it.isNotEmpty() }.toSet()
        set(v) = put("homeHidden", v.joinToString(","))

    /** Écran « Lecture en cours » : pochette, vinyle ou épuré. */
    val npStyles = listOf("cover" to "Pochette", "vinyl" to "Vinyle", "minimal" to "Épuré")
    var npStyle: String
        get() = str("npStyle", "cover")
        set(v) = put("npStyle", v)

    /** Séparation des sections d'une page : cards (fond teinté), gradient (fond en dégradé), lines (filets), none (tout uni). */
    var blocks: String
        get() = p.getString("blocks", "cards") ?: "cards"
        set(v) = p.edit().putString("blocks", v).apply()

    /** Les sections sont posées dans un bloc (teinté ou en dégradé). */
    val boxed get() = blocks == "cards" || blocks == "gradient"

    /** Barre d'icônes au-dessus des bulles : une tuile par bloc de la page, pour l'afficher ou le masquer. */
    var blockBar: Boolean
        get() = bool("blockBar", true)
        set(v) = setBool("blockBar", v)

    /** Tuiles des blocs cachées (appui long sur un onglet), sans toucher aux blocs pliés. */
    var blockTilesHidden: Boolean
        get() = bool("blockTilesHidden", false)
        set(v) = setBool("blockTilesHidden", v)

    /** Ordre des blocs d'une page, choisi en glissant les tuiles. */
    fun blockOrder(page: String): List<String> =
        p.getString("blockOrder_$page", null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    fun setBlockOrder(page: String, keys: List<String>) =
        p.edit().putString("blockOrder_$page", keys.joinToString("\n")).apply()
    fun clearBlockOrder(page: String) = p.edit().remove("blockOrder_$page").apply()

    /** Blocs repliés par défaut sur une page. */
    fun blockFolded(page: String): Set<String> = p.getStringSet("blockFolded_$page", emptySet()) ?: emptySet()
    fun setBlockFolded(page: String, keys: Set<String>) =
        p.edit().putStringSet("blockFolded_$page", HashSet(keys)).apply()

    /** Qualité du son : best (la meilleure), normal (~128 kb/s), saver (économie de données). */
    val audioQualities = listOf("best" to "Meilleure", "normal" to "Normale", "saver" to "Économie de données")
    var audioQuality: String
        get() = str("audioQuality", "best")
        set(v) = put("audioQuality", v)

    /** Animations et effets : fond vivant, pochette qui respire, entrées en cascade… */
    var motion: Boolean
        get() = bool("motion", true)
        set(v) = setBool("motion", v)

    /** Les animations sont voulues ici et pas coupées dans les réglages du téléphone. */
    val moving: Boolean
        get() = motion && android.animation.ValueAnimator.areAnimatorsEnabled()

    /** Couleurs de la pochette en cours sur l'accueil (halo en haut de l'écran). */
    var artTint: Boolean
        get() = bool("artTint", true)
        set(v) = setBool("artTint", v)

    /** Fond de « Lecture en cours » : pochette floutée ou couleur unie de la pochette. */
    var npBlur: Boolean
        get() = bool("npBlur", true)
        set(v) = setBool("npBlur", v)

    /** Volume régulier d'un titre à l'autre (traitement fait par Wire). */
    var level: Boolean
        get() = bool("levelVolume", false)
        set(v) = setBool("levelVolume", v)

    /** Fondu en fin et en début de titre (musique), en secondes ; 0 = aucun. */
    var fadeSec: Int
        get() = p.getInt("fadeSec", 0)
        set(v) = p.edit().putInt("fadeSec", v).apply()

    /** Efface du téléphone les épisodes téléchargés une fois écoutés. */
    var autoClean: Boolean
        get() = bool("autoClean", false)
        set(v) = setBool("autoClean", v)

    /** Double appui sur la vidéo : nombre de secondes sautées. */
    var seekStep: Int
        get() = p.getInt("seekStep", 10)
        set(v) = p.edit().putInt("seekStep", v).apply()

    /** Réveil en musique. */
    var alarmOn: Boolean
        get() = bool("alarmOn", false)
        set(v) = setBool("alarmOn", v)
    var alarmHour: Int
        get() = p.getInt("alarmHour", 7)
        set(v) = p.edit().putInt("alarmHour", v).apply()
    var alarmMinute: Int
        get() = p.getInt("alarmMinute", 0)
        set(v) = p.edit().putInt("alarmMinute", v).apply()
    /** true = du lundi au vendredi seulement. */
    var alarmWeekdays: Boolean
        get() = bool("alarmWeekdays", true)
        set(v) = setBool("alarmWeekdays", v)
    /** liked, mix ou resume. */
    var alarmSource: String
        get() = p.getString("alarmSource", "liked") ?: "liked"
        set(v) = p.edit().putString("alarmSource", v).apply()

    /** Luminosité / volume en glissant, aussi hors plein écran. */
    var gesturesAlways: Boolean
        get() = bool("gesturesAlways", false)
        set(v) = setBool("gesturesAlways", v)

    var haptics: Boolean
        get() = bool("haptics", true)
        set(v) = setBool("haptics", v)

    /** Bulles du bas : avec ou sans nom sous les logos. */
    var bubbleLabels: Boolean
        get() = bool("bubbleLabels", false)
        set(v) = setBool("bubbleLabels", v)

    val cards get() = layout == "cards"

    fun applyNightMode() = AppCompatDelegate.setDefaultNightMode(
        when (themeMode) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    )
}
