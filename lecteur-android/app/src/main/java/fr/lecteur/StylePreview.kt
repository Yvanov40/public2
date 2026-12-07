package fr.lecteur

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import com.google.android.material.color.MaterialColors
import com.google.android.material.R as M

/**
 * Aperçu en miniature de l'accueil avec les réglages d'apparence en cours :
 * style (arrondis, titres), disposition (cartes ou liste) et séparation des sections.
 * Il se redessine dès qu'on change un de ces réglages.
 */
class StylePreview(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (232 * d).toInt())
    }

    private fun c(attr: Int) = MaterialColors.getColor(this, attr)

    override fun onDraw(cv: Canvas) {
        val style = Settings.style
        val sharp = style == "sharp"; val mag = style == "magazine"; val soft = style == "soft"
        val surface = c(M.attr.colorSurface)
        val on = c(M.attr.colorOnSurface)
        val onVar = c(M.attr.colorOnSurfaceVariant)
        val primary = c(M.attr.colorPrimary)
        val high = c(M.attr.colorSurfaceContainerHigh)
        val W = width.toFloat()
        val pad = 16 * d
        val big = when { soft -> 26 * d; sharp || mag -> 0f; else -> 14 * d }
        val small = when { soft -> 14 * d; sharp || mag -> 0f; else -> 8 * d }

        // Cadre « écran »
        r.set(pad, 6 * d, W - pad, height - 6 * d)
        p.style = Paint.Style.FILL; p.shader = null; p.color = surface
        cv.drawRoundRect(r, 20 * d, 20 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = (on and 0xFFFFFF) or (0x30 shl 24)
        cv.drawRoundRect(r, 20 * d, 20 * d, p)
        val x0 = r.left + 14 * d; val x1 = r.right - 14 * d

        // Titre de l'onglet
        t.color = on; t.shader = null
        t.typeface = Ui.display(context, 800) ?: Typeface.DEFAULT_BOLD
        t.textSize = (if (mag) 24 else 20) * d
        t.isFakeBoldText = false
        cv.drawText(if (sharp) "MUSIQUE" else "Musique", x0, r.top + 32 * d, t)

        // Section
        val top = r.top + 46 * d; val bottom = r.bottom - 50 * d
        r.set(x0 - 6 * d, top, x1 + 6 * d, bottom)
        val k = 0.12f
        when (Settings.blocks) {
            "cards" -> { p.style = Paint.Style.FILL; p.color = Ui.blend(surface, primary, k); cv.drawRoundRect(r, big, big, p) }
            "gradient" -> {
                p.style = Paint.Style.FILL
                p.shader = LinearGradient(r.left, 0f, r.right, 0f,
                    intArrayOf(Ui.blend(surface, primary, k * 1.7f), Ui.blend(surface, primary, k * 0.9f), Ui.blend(surface, primary, k * 0.35f)),
                    null, Shader.TileMode.CLAMP)
                cv.drawRoundRect(r, big, big, p); p.shader = null
            }
            "lines" -> { p.style = Paint.Style.FILL; p.color = Ui.blend(surface, primary, 0.32f); cv.drawRect(r.left, r.top, r.right, r.top + d, p) }
        }
        if (sharp && Settings.blocks != "none") {
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = (on and 0xFFFFFF) or (0x55 shl 24); cv.drawRect(r, p)
        }
        if (mag) { p.style = Paint.Style.FILL; p.color = on; cv.drawRect(x0, top + 8 * d, x1, top + 10.5f * d, p) }

        // Titre de section
        t.color = if (soft) primary else on
        when {
            sharp -> { t.typeface = Typeface.DEFAULT_BOLD; t.textSize = 10 * d; t.letterSpacing = 0.18f }
            mag -> { t.typeface = Ui.display(context) ?: Typeface.SERIF; t.textSize = 19 * d; t.letterSpacing = 0f }
            else -> { t.typeface = Ui.display(context, if (soft) 600 else 700) ?: Typeface.DEFAULT_BOLD; t.textSize = 15 * d; t.letterSpacing = 0f }
        }
        cv.drawText(if (sharp) "MES ALBUMS" else "Mes albums", x0 + 4 * d, top + 30 * d, t)
        t.letterSpacing = 0f

        // Contenu : tuiles (Cartes) ou lignes (Liste)
        val cTop = top + 42 * d
        val cH = bottom - cTop - 10 * d
        val shades = intArrayOf(Ui.blend(primary, surface, 0.15f), Ui.blend(primary, on, 0.35f), Ui.blend(primary, surface, 0.5f))
        fun bar(x: Float, y: Float, w: Float, col: Int) {
            p.style = Paint.Style.FILL; p.color = col
            cv.drawRoundRect(x, y, x + w, y + 6 * d, 3 * d, 3 * d, p)
        }
        if (Settings.cards) {
            val gap = 10 * d
            val tw = (x1 - x0 - 8 * d - gap) / 2
            for (i in 0..1) {
                val tx = x0 + 4 * d + i * (tw + gap)
                r.set(tx, cTop, tx + tw, cTop + cH)
                p.style = Paint.Style.FILL; p.color = if (sharp || mag) 0 else high
                if (!sharp && !mag) cv.drawRoundRect(r, small, small, p)
                val img = cH - 6 * d
                r.set(tx + 3 * d, cTop + 3 * d, tx + 3 * d + img, cTop + 3 * d + img)
                p.color = shades[i]
                cv.drawRoundRect(r, small * 0.7f, small * 0.7f, p)
                bar(r.right + 8 * d, cTop + cH / 2 - 8 * d, tw - img - 18 * d, on)
                bar(r.right + 8 * d, cTop + cH / 2 + 4 * d, (tw - img - 18 * d) * 0.6f, onVar)
            }
        } else {
            val rh = cH / 2
            for (i in 0..1) {
                val y = cTop + i * rh
                r.set(x0 + 4 * d, y + 3 * d, x0 + 4 * d + (rh - 6 * d) * 1.6f, y + rh - 3 * d)
                p.style = Paint.Style.FILL; p.color = shades[i]
                cv.drawRoundRect(r, small * 0.7f, small * 0.7f, p)
                bar(r.right + 10 * d, y + rh / 2 - 8 * d, (x1 - r.right) * 0.6f, on)
                bar(r.right + 10 * d, y + rh / 2 + 4 * d, (x1 - r.right) * 0.35f, onVar)
            }
        }

        // Bulles du bas
        val by = height - 6 * d - 40 * d
        val chipR = Ui.chipCorner(context).coerceAtMost(15 * d)
        var bx = x0
        for (i in 0..2) {
            val w = if (i == 0) 64 * d else 38 * d
            r.set(bx, by, bx + w, by + 30 * d)
            p.style = Paint.Style.FILL
            p.color = when {
                i == 0 && (sharp || mag) -> on
                i == 0 && soft -> c(M.attr.colorPrimaryContainer)
                i == 0 -> primary
                sharp -> 0
                else -> high
            }
            if (p.color != 0) cv.drawRoundRect(r, chipR, chipR, p)
            if (sharp && i > 0) { p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = (on and 0xFFFFFF) or (0x55 shl 24); cv.drawRoundRect(r, chipR, chipR, p) }
            bx += w + 8 * d
        }
    }
}
