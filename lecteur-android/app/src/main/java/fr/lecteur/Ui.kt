package fr.lecteur

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.google.android.material.color.DynamicColors

/** Thème (couleur, noir pur) et police choisis dans les réglages. */
object Ui {
    fun applyTheme(a: Activity) {
        val opt = Settings.colors.firstOrNull { it.key == Settings.color } ?: Settings.colors[0]
        if (opt.key == "auto") {
            DynamicColors.applyToActivityIfAvailable(a)
        } else {
            // Palette fixe de l'appli : les couleurs dynamiques calculées ne s'appliquent pas
            // sur tous les téléphones (HyperOS notamment)
            a.theme.applyStyle(opt.overlay, true)
        }
        Settings.styles.firstOrNull { it.first == Settings.style }?.third?.takeIf { it != 0 }?.let {
            a.theme.applyStyle(it, true)
        }
        val night = (a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (night && Settings.black) a.theme.applyStyle(R.style.ThemeOverlay_Lecteur_Black, true)
    }

    private var cachedKey: String? = null
    private var cachedFace: Typeface? = null

    private fun family(): Typeface? {
        val key = Settings.font
        if (key != cachedKey) {
            cachedKey = key
            cachedFace = Settings.fonts.firstOrNull { it.first == key }?.third?.let { Typeface.create(it, Typeface.NORMAL) }
        }
        return cachedFace
    }

    /** Applique la police choisie à tous les textes d'une vue. */
    fun applyFont(v: View) {
        val face = family() ?: return
        when (v) {
            is TextView -> v.setTypeface(Typeface.create(face, v.typeface?.style ?: Typeface.NORMAL))
            is ViewGroup -> for (i in 0 until v.childCount) applyFont(v.getChildAt(i))
        }
    }

    /**
     * Barre de navigation du téléphone (◀ ● ■) : même fond que l'appli, sans le voile gris
     * qu'Android ajoute par-dessus, et des icônes claires ou sombres selon le thème.
     */
    @Suppress("DEPRECATION")
    fun styleSystemBars(a: Activity, color: Int, darkBackground: Boolean) {
        val w = a.window
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            w.isNavigationBarContrastEnforced = false
            w.isStatusBarContrastEnforced = false
        }
        w.navigationBarColor = color
        w.statusBarColor = color
        androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply {
            isAppearanceLightNavigationBars = !darkBackground
            isAppearanceLightStatusBars = !darkBackground
        }
    }

    /** Arrondi du style choisi : base ≤ 8 → petit, ≤ 12 → moyen, sinon grand (en pixels). */
    fun corner(ctx: android.content.Context, baseDp: Float): Float {
        val attr = when {
            baseDp <= 8f -> R.attr.lecteurCornerS
            baseDp <= 12f -> R.attr.lecteurCornerM
            else -> R.attr.lecteurCornerL
        }
        val tv = android.util.TypedValue()
        return if (ctx.theme.resolveAttribute(attr, tv, true))
            tv.getDimension(ctx.resources.displayMetrics)
        else baseDp * ctx.resources.displayMetrics.density
    }

    /** Styles à angles droits : boutons, bulles et cartes carrés. */
    val square get() = Settings.style == "sharp" || Settings.style == "magazine"

    /**
     * Les boutons Material sont toujours en pilule (aucun attribut de thème ne le change) :
     * en « Net » et « Magazine », on les remet carrés dans toute la vue.
     */
    fun squareButtons(v: View) {
        if (!square) return
        when (v) {
            is com.google.android.material.button.MaterialButton -> v.cornerRadius = 0
            is ViewGroup -> for (i in 0 until v.childCount) squareButtons(v.getChildAt(i))
        }
    }

    /** Arrondi des bulles : pilule en « Doux », carré en « Net » / « Magazine ». */
    fun chipCorner(ctx: android.content.Context): Float {
        val d = ctx.resources.displayMetrics.density
        return when (Settings.style) {
            "soft" -> 100 * d
            "sharp" -> 0f
            "magazine" -> 0f
            else -> 20 * d
        }
    }

    // ——— Police des titres (Outfit) ———

    private val displayFaces = HashMap<Int, Typeface>()

    /**
     * Police des titres de Wire (Outfit), à la graisse voulue. Null si l'utilisateur a choisi sa propre police
     * dans les réglages (elle s'applique alors partout) ou en style Magazine (titres à empattements).
     */
    private var serifFace: Typeface? = null

    fun display(ctx: android.content.Context, weight: Int = 700): Typeface? {
        if (Settings.font != "system") return null
        // Magazine : grands titres à empattements (DM Serif Display)
        if (Settings.style == "magazine") return serifFace ?: try {
            Typeface.createFromAsset(ctx.assets, "dmserif.ttf")
        } catch (_: Exception) {
            Typeface.SERIF
        }.also { serifFace = it }
        return displayFaces.getOrPut(weight) {
            try {
                Typeface.Builder(ctx.assets, "outfit.ttf").setFontVariationSettings("'wght' $weight").build()
            } catch (_: Exception) {
                Typeface.DEFAULT_BOLD
            }
        }
    }

    /** Met un texte en police de titre. */
    fun title(tv: TextView, weight: Int = 700) {
        display(tv.context, weight)?.let { tv.typeface = it }
    }

    // ——— Bulles pleines ———

    /**
     * Bulle au style choisi :
     * Moderne = pleine, sélection en couleur ; Doux = pastel en pilule ; Net = contour fin, sélection noir/blanc ;
     * Magazine = texte seul, sélection inversée.
     */
    fun styleChip(chip: com.google.android.material.chip.Chip, checked: Boolean) {
        val ctx = chip.context
        val d = ctx.resources.displayMetrics.density
        fun c(attr: Int) = com.google.android.material.color.MaterialColors.getColor(chip, attr)
        val surface = c(com.google.android.material.R.attr.colorSurface)
        val onSurface = c(com.google.android.material.R.attr.colorOnSurface)
        val primary = c(com.google.android.material.R.attr.colorPrimary)
        var stroke = 0f
        val (bg, fg) = when (Settings.style) {
            "soft" -> if (checked) c(com.google.android.material.R.attr.colorPrimaryContainer) to c(com.google.android.material.R.attr.colorOnPrimaryContainer)
                else ((primary and 0x00FFFFFF) or (0x24 shl 24)) to onSurface
            "sharp" -> if (checked) onSurface to surface
                else { stroke = d; android.graphics.Color.TRANSPARENT to onSurface }
            "magazine" -> if (checked) onSurface to surface
                else android.graphics.Color.TRANSPARENT to c(com.google.android.material.R.attr.colorOnSurfaceVariant)
            else -> if (checked) primary to c(com.google.android.material.R.attr.colorOnPrimary)
                else c(com.google.android.material.R.attr.colorSurfaceContainerHigh) to onSurface
        }
        chip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(bg)
        chip.setTextColor(fg)
        chip.chipIconTint = android.content.res.ColorStateList.valueOf(fg)
        chip.chipStrokeWidth = stroke
        if (stroke > 0) chip.chipStrokeColor = android.content.res.ColorStateList.valueOf((onSurface and 0x00FFFFFF) or (0x55 shl 24))
        chip.chipCornerRadius = chipCorner(ctx)
        chip.isCheckedIconVisible = false
        // Magazine : bulles en police normale (les empattements sont pour les titres)
        if (Settings.style == "magazine") chip.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        else display(ctx, 500)?.let { chip.typeface = it }
        if (Settings.style == "sharp") {
            chip.isAllCaps = true
            chip.letterSpacing = 0.06f
            chip.textSize = 12.5f
        }
    }

    /** Couleur d'ambiance tirée d'une image (sombre, pour un fond). */
    fun ambientOf(bmp: android.graphics.Bitmap): Int {
        val p = androidx.palette.graphics.Palette.from(bmp).generate()
        return p.getVibrantColor(p.getDarkVibrantColor(p.getMutedColor(p.getDominantColor(0xFF404040.toInt()))))
    }

    fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Dégradé d'ambiance en haut de l'écran : fort en Doux, normal en Moderne, aucun en Net et Magazine. */
    fun ambientStrength(): Float = when (Settings.style) {
        "soft" -> 0.55f
        "sharp", "magazine" -> 0f
        else -> 0.42f
    }
}
