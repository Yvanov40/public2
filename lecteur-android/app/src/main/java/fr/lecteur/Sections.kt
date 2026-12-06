package fr.lecteur

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors

/**
 * Découpe visuelle d'une page : chaque section (un titre et son contenu) est posée sur un fond
 * fait uniquement de nuances de la couleur de l'appli, mêlée au blanc (thème clair) ou au noir (thème sombre),
 * jamais loin du fond de l'écran. Un fin cadre de la même couleur, un peu plus marqué, en dessine le bord.
 * « Teinté » : fond uni ; « Dégradé » : la teinte s'efface de gauche à droite ; « Filets » : un trait fin entre les sections.
 * Deux blocs voisins n'ont pas tout à fait la même nuance : l'œil distingue les sections sans effort.
 */
class Sections(private val ad: RowAdapter) : RecyclerView.ItemDecoration() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val tops = HashMap<Int, Float>()
    private val bottoms = HashMap<Int, Float>()
    private val firsts = HashSet<Int>()
    private val lasts = HashSet<Int>()
    private val shaderMatrix = Matrix()
    private val shaderKeys = arrayOfNulls<String>(2)
    private val shaders = arrayOfNulls<LinearGradient>(2)

    private fun grid(rv: RecyclerView) = rv.layoutManager as? GridLayoutManager
    private fun line(rv: RecyclerView, pos: Int): Int =
        grid(rv)?.let { it.spanSizeLookup.getSpanGroupIndex(pos, it.spanCount) } ?: pos

    private fun margin(rv: RecyclerView) = if (Settings.boxed) 10 * rv.resources.displayMetrics.density else 0f
    private fun innerTop(rv: RecyclerView, start: Int) =
        if (ad.rowAt(start) is Row.Header || !Settings.boxed) 0f else 8 * rv.resources.displayMetrics.density
    private fun innerBottom(rv: RecyclerView) = (if (Settings.boxed) 10 else 4) * rv.resources.displayMetrics.density
    private fun gap(rv: RecyclerView) = 14 * rv.resources.displayMetrics.density
    override fun getItemOffsets(out: Rect, view: View, rv: RecyclerView, state: RecyclerView.State) {
        if (Settings.blocks == "none") return
        val pos = rv.getChildAdapterPosition(view)
        if (pos < 0) return
        val s = ad.secStart(pos)
        if (s < 0) return
        val e = ad.secEnd(pos)
        val m = margin(rv)
        val g = grid(rv)
        val n = g?.spanCount ?: 1
        val size = g?.spanSizeLookup?.getSpanSize(pos) ?: n
        if (g == null || size >= n) {
            out.left = m.toInt(); out.right = m.toInt()
        } else {
            // Tuiles en grille : bords extérieurs rentrés, largeurs identiques d'une colonne à l'autre
            val i = g.spanSizeLookup.getSpanIndex(pos, n)
            val r = 2f * m / n
            val left = m - i * r
            out.left = left.toInt()
            out.right = ((i + size) * r - m).toInt()
        }
        val l = line(rv, pos)
        if (l == line(rv, s)) out.top += (gap(rv) / 2 + innerTop(rv, s)).toInt()
        if (l == line(rv, e)) out.bottom += (gap(rv) / 2 + innerBottom(rv)).toInt()
    }

    override fun onDraw(c: Canvas, rv: RecyclerView, state: RecyclerView.State) {
        val mode = Settings.blocks
        if (mode == "none") return
        tops.clear(); bottoms.clear(); firsts.clear(); lasts.clear()
        for (k in 0 until rv.childCount) {
            val ch = rv.getChildAt(k)
            val pos = rv.getChildAdapterPosition(ch)
            if (pos < 0) continue
            val s = ad.secStart(pos)
            if (s < 0) continue
            val t = ch.top + ch.translationY
            val b = ch.bottom + ch.translationY
            tops[s] = minOf(tops[s] ?: t, t)
            bottoms[s] = maxOf(bottoms[s] ?: b, b)
            val l = line(rv, pos)
            if (l == line(rv, s)) firsts += s
            if (l == line(rv, ad.secEnd(pos))) lasts += s
        }
        if (tops.isEmpty()) return
        val d = rv.resources.displayMetrics.density
        val surface = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorSurface)
        val primary = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorPrimary)
        val dark = Color.luminance(surface) < 0.5f
        val sharp = Settings.style == "sharp"
        val radius = when (Settings.style) { "soft" -> 30f; "sharp", "magazine" -> 0f; else -> 22f } * d
        // Deux nuances proches, alternées d'un bloc à l'autre
        val base = when { Settings.black -> 0.13f; dark -> 0.11f; else -> 0.075f }
        val tints = floatArrayOf(base, base * 1.45f)
        stroke.strokeWidth = d.coerceAtLeast(1f)
        stroke.color = if (mode == "lines") Ui.blend(surface, primary, if (dark) 0.34f else 0.30f)
        else Ui.blend(surface, primary, if (dark) (if (sharp) 0.42f else 0.30f) else (if (sharp) 0.40f else 0.26f))
        val m = margin(rv)
        val left = rv.paddingLeft + m
        val right = rv.width - rv.paddingRight - m
        for ((s, t0) in tops) {
            var t = t0 - innerTop(rv, s)
            var b = (bottoms[s] ?: continue) + innerBottom(rv)
            // Section qui dépasse de l'écran : le cadre continue au-delà du bord
            if (s !in firsts) t = minOf(t, -radius - 2)
            if (s !in lasts) b = maxOf(b, rv.height + radius + 2)
            if (mode == "lines") {
                if (s in firsts) {
                    val y = t - gap(rv) / 2
                    c.drawLine(left + 16 * d, y, right - 16 * d, y, stroke)
                }
                continue
            }
            rect.set(left, t, right, b)
            val k = tints[ad.secRank(s) % 2]
            if (mode == "gradient") {
                fill.color = Color.BLACK
                fill.shader = gradient(surface, primary, k, ad.secRank(s) % 2)
                shaderMatrix.setScale(right - left, 1f)
                shaderMatrix.postTranslate(left, 0f)
                fill.shader.setLocalMatrix(shaderMatrix)
            } else {
                fill.shader = null
                fill.color = Ui.blend(surface, primary, k)
            }
            val inset = stroke.strokeWidth / 2
            c.drawRoundRect(rect, radius, radius, fill)
            rect.inset(inset, inset)
            c.drawRoundRect(rect, (radius - inset).coerceAtLeast(0f), (radius - inset).coerceAtLeast(0f), stroke)
        }
    }

    /** Dégradé horizontal (stable au défilement) : teinte plus franche à gauche, qui s'adoucit vers la droite. */
    private fun gradient(surface: Int, primary: Int, k: Float, i: Int): LinearGradient {
        val key = "$surface/$primary/$k"
        shaders[i]?.takeIf { shaderKeys[i] == key }?.let { return it }
        return LinearGradient(
            0f, 0f, 1f, 0f,
            intArrayOf(Ui.blend(surface, primary, k * 1.7f), Ui.blend(surface, primary, k * 0.9f), Ui.blend(surface, primary, k * 0.35f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        ).also { shaders[i] = it; shaderKeys[i] = key }
    }
}
