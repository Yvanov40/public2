package fr.lecteur

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors

/**
 * Découpe visuelle d'une page : chaque section (un titre et son contenu) est posée dans un cadre
 * à peine teinté (« Blocs »), ou séparée de la suivante par un filet fin (« Filets »).
 * Le fond reste visible au travers : le halo de couleur en haut de l'écran n'est pas masqué.
 */
class Sections(private val ad: RowAdapter) : RecyclerView.ItemDecoration() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val tops = HashMap<Int, Float>()
    private val bottoms = HashMap<Int, Float>()
    private val firsts = HashSet<Int>()
    private val lasts = HashSet<Int>()

    private fun grid(rv: RecyclerView) = rv.layoutManager as? GridLayoutManager
    private fun line(rv: RecyclerView, pos: Int): Int =
        grid(rv)?.let { it.spanSizeLookup.getSpanGroupIndex(pos, it.spanCount) } ?: pos

    private fun margin(rv: RecyclerView) = if (Settings.blocks == "cards") 10 * rv.resources.displayMetrics.density else 0f
    private fun innerTop(rv: RecyclerView, start: Int) =
        if (ad.rowAt(start) is Row.Header || Settings.blocks != "cards") 0f else 8 * rv.resources.displayMetrics.density
    private fun innerBottom(rv: RecyclerView) = (if (Settings.blocks == "cards") 10 else 4) * rv.resources.displayMetrics.density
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
        val dark = Color.luminance(surface) < 0.5f
        val on = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorOnSurface)
        val sharp = Settings.style == "sharp"
        val radius = when (Settings.style) { "soft" -> 30f; "sharp", "magazine" -> 0f; else -> 22f } * d
        fill.color = (on and 0x00FFFFFF) or ((if (Settings.black) 0x17 else if (dark) 0x13 else 0x09) shl 24)
        stroke.color = (on and 0x00FFFFFF) or ((if (sharp) 0x38 else 0x1C) shl 24)
        stroke.strokeWidth = if (mode == "lines") d.coerceAtLeast(1f) else d.coerceAtLeast(1f)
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
            if (sharp) c.drawRect(rect, stroke)
            else c.drawRoundRect(rect, radius, radius, fill)
        }
    }
}
